/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.artifact;

import ai.evacortex.nyravio.llm.FinishReason;
import ai.evacortex.nyravio.llm.StreamEvent;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.FluxSink;

/**
 * Transforms a {@code Flux<StreamEvent>} by detecting {@code <antArtifact>}
 * XML tags embedded in {@link StreamEvent.ContentDelta} text and converting
 * them into structured {@link StreamEvent.ArtifactEvent} records.
 *
 * <p>The operator is a Spring singleton. Per-stream state is created fresh for
 * every call to {@link #apply(Flux)} via {@code Flux.create()}, so concurrent
 * streams never share state.
 *
 * <h3>Output contract</h3>
 * <ul>
 *   <li>Text before and after artifact tags is emitted as
 *       {@link StreamEvent.ContentDelta}.</li>
 *   <li>When the opening {@code <antArtifact ...>} tag is fully parsed, one
 *       {@link StreamEvent.ArtifactEvent} is emitted carrying the parsed
 *       metadata ({@code artifactId}, {@code type}, {@code title},
 *       {@code language}) and {@code null} content — the artifact-start
 *       signal.</li>
 *   <li>Text inside the tag is emitted as {@link StreamEvent.ArtifactEvent}
 *       with only {@code content} set — progressive content deltas.</li>
 *   <li>When {@code </antArtifact>} is detected, one final
 *       {@link StreamEvent.ArtifactEvent} is emitted with {@code null} content
 *       and {@code versionId="complete"} — the artifact-end signal.</li>
 *   <li>Non-{@link StreamEvent.ContentDelta} events pass through unchanged.</li>
 * </ul>
 *
 * <h3>Edge-case handling</h3>
 * <ul>
 *   <li>Tags split across chunk boundaries are reassembled via state buffers
 *       that carry over between chunks.</li>
 *   <li>Multiple artifacts in one stream are handled sequentially.</li>
 *   <li>A partial prefix is ordinary text. A recognized but incomplete
 *       opening or body at STOP fails the response.</li>
 *   <li>Content inside an artifact that contains literal {@code <} characters
 *       (e.g. HTML/code) is handled: only the exact {@code </antArtifact>}
 *       sequence terminates the artifact.</li>
 * </ul>
 */
@Component
public class ArtifactDetectionOperator {

    /** Prefix that triggers open-tag buffering. */
    private static final String OPEN_TAG_PREFIX = "<antArtifact";

    /** The exact close tag sequence. */
    private static final String CLOSE_TAG = "</antArtifact>";

    private static final int MAX_OPEN_TAG = 2048;
    private static final String LITERAL_OPEN = "<\\antArtifact";
    private static final String LITERAL_CLOSE = "<\\/antArtifact>";
    private static final Pattern ATTRIBUTE = Pattern.compile("\\s+([a-zA-Z]+)\\s*=\\s*\"([^\"\\x00]*)\"");
    private static final java.util.Set<String> TYPES = java.util.Set.of(
            "code", "document", "formatted_document", "rich_document", "data_table", "chart",
            "diagram", "vector_graphic", "interactive_component", "image", "spreadsheet", "text", "text/html");

    public static final class InvalidMarkup extends IllegalArgumentException {
        InvalidMarkup() { super("Invalid Canvas markup"); }
    }

    // -------------------------------------------------------------------------
    // Public API
    // -------------------------------------------------------------------------

    /**
     * Applies artifact detection to the supplied stream.
     *
     * @param input raw stream from the LLM pipeline
     * @return transformed stream with artifact events interleaved
     */
    public Flux<StreamEvent> apply(Flux<StreamEvent> input) {
        return Flux.create(sink -> {
            StreamState state = new StreamState();
            Disposable subscription = input.doOnNext(event -> processEvent(state, event, sink)).subscribe(
                    ignored -> {},
                    sink::error,
                    () -> {
                        flushOnComplete(state, sink);
                        sink.complete();
                    });
            sink.onDispose(subscription::dispose);
        });
    }

    // -------------------------------------------------------------------------
    // Per-event dispatch
    // -------------------------------------------------------------------------

    private void processEvent(StreamState st,
                              StreamEvent event,
                              FluxSink<StreamEvent> sink) {
        if (!(event instanceof StreamEvent.ContentDelta cd)) {
            if (event instanceof StreamEvent.FinishEvent finish) {
                boolean incomplete = st.state == State.IN_ARTIFACT || st.state == State.CLOSE_TAG_BUFFER
                        || st.state == State.TAG_BUFFER && st.tagBuffer.length() >= OPEN_TAG_PREFIX.length();
                if (st.state == State.TAG_BUFFER && !incomplete) st.fence.text(st.tagBuffer.toString(), sink);
                st.fence.finish(sink);
                st.state = State.PASSTHROUGH;
                st.tagBuffer.setLength(0);
                st.closeBuffer.setLength(0);
                if (finish.reason() == FinishReason.STOP && incomplete) {
                    sink.next(StreamEvent.FinishEvent.failed(StreamEvent.Failure.INCOMPLETE_ARTIFACT));
                    return;
                }
            }
            sink.next(event);
            return;
        }
        processText(st, cd.text(), sink);
    }

    // -------------------------------------------------------------------------
    // Core text processing — state machine
    // -------------------------------------------------------------------------

    private void processText(StreamState st,
                             String text,
                             FluxSink<StreamEvent> sink) {
        if (text == null || text.isEmpty()) {
            return;
        }

        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);

            switch (st.state) {

                case PASSTHROUGH -> {
                    // Fast-scan for '<'; anything before it goes out directly.
                    int ltPos = text.indexOf('<', i);
                    if (ltPos < 0) {
                        // No '<' anywhere — whole remaining text is passthrough.
                        st.fence.text(text.substring(i), sink);
                        return;
                    }
                    if (ltPos > i) {
                        st.fence.text(text.substring(i, ltPos), sink);
                    }
                    // Start buffering from '<'
                    st.tagBuffer.setLength(0);
                    st.quoted = false;
                    st.tagBuffer.append('<');
                    st.state = State.TAG_BUFFER;
                    i = ltPos + 1;
                }

                case TAG_BUFFER -> {
                    st.tagBuffer.append(c);
                    i++;

                    int size = st.tagBuffer.length();
                    if (size > MAX_OPEN_TAG) throw new InvalidMarkup();
                    if (size <= LITERAL_CLOSE.length()) {
                        String prefix = st.tagBuffer.toString();
                        if (LITERAL_OPEN.equals(prefix) || LITERAL_CLOSE.equals(prefix)) {
                            st.fence.text(prefix.substring(0, 1) + prefix.substring(2), sink);
                            st.state = State.PASSTHROUGH;
                            continue;
                        }
                        if (LITERAL_OPEN.startsWith(prefix) || LITERAL_CLOSE.startsWith(prefix)
                                || OPEN_TAG_PREFIX.startsWith(prefix)) continue;
                        if (!prefix.startsWith(OPEN_TAG_PREFIX)
                                || !(Character.isWhitespace(prefix.charAt(OPEN_TAG_PREFIX.length()))
                                || prefix.charAt(OPEN_TAG_PREFIX.length()) == '>')) {
                            st.fence.text(prefix, sink);
                            st.state = State.PASSTHROUGH;
                            continue;
                        }
                    }
                    if (c == '"') st.quoted = !st.quoted;
                    if (c == '>' && !st.quoted) {
                        st.fence.artifact(sink);
                        parseAndEmitOpenTag(st, st.tagBuffer.toString(), sink);
                        st.state = State.IN_ARTIFACT;
                    }
                }

                case IN_ARTIFACT -> {
                    // Scan for '<' which may start the close tag.
                    int ltPos = text.indexOf('<', i);
                    if (ltPos < 0) {
                        // No '<' — all remaining text is artifact content.
                        emitArtifactContent(st, text.substring(i), sink);
                        return;
                    }
                    if (ltPos > i) {
                        emitArtifactContent(st, text.substring(i, ltPos), sink);
                    }
                    st.closeBuffer.setLength(0);
                    st.closeBuffer.append('<');
                    st.state = State.CLOSE_TAG_BUFFER;
                    i = ltPos + 1;
                }

                case CLOSE_TAG_BUFFER -> {
                    st.closeBuffer.append(c);
                    i++;

                    String buf = st.closeBuffer.toString();

                    if (buf.equals(CLOSE_TAG)) {
                        emitArtifactEnd(st, sink);
                        st.state = State.PASSTHROUGH;
                    } else if (buf.equals(LITERAL_CLOSE) || buf.equals(LITERAL_OPEN)) {
                        emitArtifactContent(st, "<" + buf.substring(2), sink);
                        st.state = State.IN_ARTIFACT;
                    } else if (!CLOSE_TAG.startsWith(buf) && !LITERAL_CLOSE.startsWith(buf)
                            && !LITERAL_OPEN.startsWith(buf)) {
                        if (c == '<') {
                            emitArtifactContent(st, buf.substring(0, buf.length() - 1), sink);
                            st.closeBuffer.setLength(1);
                        } else {
                            emitArtifactContent(st, buf, sink);
                            st.state = State.IN_ARTIFACT;
                        }
                    }
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Flush on stream completion
    // -------------------------------------------------------------------------

    private void flushOnComplete(StreamState st, FluxSink<StreamEvent> sink) {
        switch (st.state) {
            case TAG_BUFFER -> {
                // Incomplete open tag — treat as plain content.
                String pending = st.tagBuffer.toString();
                if (!pending.isEmpty()) {
                    st.fence.text(pending, sink);
                }
            }
            case CLOSE_TAG_BUFFER -> {
                // Incomplete close tag — treat as artifact content.
                String pending = st.closeBuffer.toString();
                if (!pending.isEmpty()) {
                    emitArtifactContent(st, pending, sink);
                }
            }
            case PASSTHROUGH, IN_ARTIFACT -> {
                // Nothing extra to flush.
            }
        }
        st.fence.finish(sink);
    }

    // -------------------------------------------------------------------------
    // Tag parsing
    // -------------------------------------------------------------------------

    /**
     * Parses attributes from a fully buffered open tag string (including the
     * leading {@code <antArtifact} and trailing {@code >}) and emits the
     * artifact-start event.
     */
    private void parseAndEmitOpenTag(StreamState st,
                                     String tagText,
                                     FluxSink<StreamEvent> sink) {
        var attrs = new java.util.HashMap<String, String>();
        String raw = tagText.substring(OPEN_TAG_PREFIX.length(), tagText.length() - 1).stripTrailing();
        Matcher fields = ATTRIBUTE.matcher(raw);
        int pos = 0;
        while (pos < raw.length()) {
            if (!fields.region(pos, raw.length()).lookingAt()
                    || attrs.putIfAbsent(fields.group(1), fields.group(2)) != null) throw new InvalidMarkup();
            pos = fields.end();
        }
        st.currentArtifactId = attrs.get("identifier");
        st.currentType = attrs.get("type");
        st.currentTitle = attrs.get("title");
        st.currentLanguage = attrs.get("language");
        if (st.currentType != null && !TYPES.contains(st.currentType)
                || tooLong(st.currentArtifactId, 255) || tooLong(st.currentTitle, 500)
                || tooLong(st.currentLanguage, 64)) throw new InvalidMarkup();
        if (st.currentArtifactId == null || st.currentArtifactId.isBlank()) {
            st.currentArtifactId = java.util.UUID.randomUUID().toString();
        }

        sink.next(new StreamEvent.ArtifactEvent(
                st.currentArtifactId,
                st.currentType,
                st.currentTitle,
                st.currentLanguage,
                null,    // null content signals artifact-start
                null));  // no versionId yet
    }

    private static boolean tooLong(String value, int limit) {
        return value != null && value.codePointCount(0, value.length()) > limit;
    }

    // -------------------------------------------------------------------------
    // Emission helpers
    // -------------------------------------------------------------------------

    private static void emitContentDelta(String text,
                                         FluxSink<StreamEvent> sink) {
        if (text != null && !text.isEmpty()) {
            sink.next(new StreamEvent.ContentDelta(text));
        }
    }

    private static void emitArtifactContent(StreamState st,
                                            String content,
                                            FluxSink<StreamEvent> sink) {
        if (content != null && !content.isEmpty()) {
            sink.next(new StreamEvent.ArtifactEvent(
                    st.currentArtifactId,
                    st.currentType,
                    st.currentTitle,
                    st.currentLanguage,
                    content,
                    null));
        }
    }

    private static void emitArtifactEnd(StreamState st,
                                        FluxSink<StreamEvent> sink) {
        sink.next(new StreamEvent.ArtifactEvent(
                st.currentArtifactId,
                st.currentType,
                st.currentTitle,
                st.currentLanguage,
                null,
                "complete"));
        // Reset artifact metadata for potential next artifact.
        st.currentArtifactId = null;
        st.currentType       = null;
        st.currentTitle      = null;
        st.currentLanguage   = null;
    }

    // -------------------------------------------------------------------------
    // State machine types
    // -------------------------------------------------------------------------

    /**
     * Delay only a possible Markdown delimiter and its leading whitespace.
     * A structured artifact start confirms the wrapper before either the
     * persistence accumulator or the SSE encoder sees any delimiter bytes.
     */
    private static final class Fence {
        private static final Pattern OPEN = Pattern.compile(
                " {0,3}(`{3,}|~{3,})[ \\t]*[\\w.+#-]*[ \\t]*\\r?\\n");
        private final StringBuilder pending = new StringBuilder();
        private boolean lineStart = true;
        private String delimiter;
        private boolean wrapping;

        void text(String text, FluxSink<StreamEvent> sink) {
            if (pending.isEmpty() && delimiter == null && text.indexOf('\n') < 0
                    && (!lineStart || !possibleStart(text.charAt(0)))) {
                lineStart = false;
                emitContentDelta(text, sink);
                return;
            }
            StringBuilder visible = new StringBuilder();
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (delimiter != null) {
                    if (Character.isWhitespace(c) || wrapping && c == delimiter.charAt(0)) {
                        pending.append(c);
                        if (wrapping && c == '\n' && closes()) reset();
                    } else {
                        drain(visible);
                        visible.append(c);
                        lineStart = false;
                    }
                } else if (lineStart && (!pending.isEmpty() || possibleStart(c))) {
                    pending.append(c);
                    if (c == '\n') {
                        Matcher match = OPEN.matcher(pending);
                        if (match.matches()) delimiter = match.group(1);
                        else drain(visible);
                    } else if (pending.length() <= 7 && !couldOpen()) {
                        drain(visible);
                    }
                } else {
                    visible.append(c);
                    lineStart = c == '\n';
                }
                if (pending.length() > 256) drain(visible);
            }
            emitContentDelta(visible.toString(), sink);
        }

        private static boolean possibleStart(char c) {
            return c == ' ' || c == '`' || c == '~';
        }

        private boolean couldOpen() {
            Matcher match = OPEN.matcher(pending);
            return match.matches() || match.hitEnd();
        }

        void artifact(FluxSink<StreamEvent> sink) {
            if (delimiter == null || wrapping && !pending.toString().isBlank()) {
                finish(sink);
                lineStart = false;
            } else {
                wrapping = true;
                pending.setLength(0);
            }
        }

        void finish(FluxSink<StreamEvent> sink) {
            if (!pending.isEmpty() && !(wrapping && closes())) emitContentDelta(pending.toString(), sink);
            reset();
        }

        private boolean closes() {
            String line = pending.toString().strip();
            return line.length() >= delimiter.length() && line.chars().allMatch(c -> c == delimiter.charAt(0));
        }

        private void drain(StringBuilder visible) {
            if (pending.isEmpty() && delimiter == null) return;
            visible.append(pending);
            boolean newline = !pending.isEmpty() && pending.charAt(pending.length() - 1) == '\n';
            reset();
            lineStart = newline;
        }

        private void reset() {
            pending.setLength(0);
            delimiter = null;
            wrapping = false;
            lineStart = true;
        }
    }

    enum State {
        /** Normal text pass-through mode. */
        PASSTHROUGH,
        /**
         * Accumulating a potential {@code <antArtifact...>} open tag.
         * Returns to {@link #PASSTHROUGH} if the buffer cannot match.
         */
        TAG_BUFFER,
        /** Inside an artifact, scanning for the close tag. */
        IN_ARTIFACT,
        /**
         * Accumulating a potential {@code </antArtifact>} close tag.
         * Returns to {@link #IN_ARTIFACT} if the buffer cannot match.
         */
        CLOSE_TAG_BUFFER
    }

    /** Per-subscription mutable state.  Never shared across streams. */
    private static final class StreamState {
        final Fence fence = new Fence();
        boolean quoted;
        State state = State.PASSTHROUGH;
        final StringBuilder tagBuffer   = new StringBuilder();
        final StringBuilder closeBuffer = new StringBuilder();
        String currentArtifactId;
        String currentType;
        String currentTitle;
        String currentLanguage;
    }
}
