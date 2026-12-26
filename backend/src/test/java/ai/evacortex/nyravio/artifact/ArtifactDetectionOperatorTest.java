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

import static org.assertj.core.api.Assertions.assertThat;

import ai.evacortex.nyravio.llm.StreamEvent;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

class ArtifactDetectionOperatorTest {
    @Test
    void fencedArtifactsNeverEmitTechnicalMarkdownEvenAcrossSingleCharacterChunks() {
        String tag = "<antArtifact identifier=\"a\" type=\"code\">x</antArtifact>";
        for (String fence : List.of("```", "~~~~")) {
            String input = "Before\n" + fence + "xml\r\n  " + tag + "\n" + tag + "\n" + fence + "\nAfter";
            var events = operator.apply(Flux.range(0, input.length())
                    .map(i -> delta(input.substring(i, i + 1)))).collectList().block();
            assertThat(events.stream().filter(StreamEvent.ContentDelta.class::isInstance)
                    .map(StreamEvent.ContentDelta.class::cast).map(StreamEvent.ContentDelta::text)
                    .collect(java.util.stream.Collectors.joining())).isEqualTo("Before\nAfter");
            assertThat(events.stream().filter(StreamEvent.ArtifactEvent.class::isInstance)).hasSize(6);
        }
    }

    @Test
    void ordinaryFencesAndIncompleteTagsRoundTrip() {
        for (String input : List.of("```xml\n<book/>\n```", "```java\nvar a = 3;\n```\n",
                "```xml\n<antArt", "```\n```", "a `b`\n~~~text\nabc\n~~~")) {
            var output = operator.apply(Flux.range(0, input.length()).map(i -> delta(input.substring(i, i + 1))))
                    .cast(StreamEvent.ContentDelta.class).map(StreamEvent.ContentDelta::text)
                    .collect(java.util.stream.Collectors.joining()).block();
            assertThat(output).isEqualTo(input);
        }
    }


    private final ArtifactDetectionOperator operator =
            new ArtifactDetectionOperator();

    // -------------------------------------------------------------------------
    // Passthrough — no artifacts present
    // -------------------------------------------------------------------------

    @Test
    void plainTextPassesThroughAsContentDelta() {
        Flux<StreamEvent> input = Flux.just(
                delta("Hello, world!"));

        StepVerifier.create(operator.apply(input))
                .expectNext(delta("Hello, world!"))
                .verifyComplete();
    }

    @Test
    void multipleContentDeltasWithoutTagsPassThrough() {
        Flux<StreamEvent> input = Flux.just(
                delta("First chunk. "),
                delta("Second chunk."));

        StepVerifier.create(operator.apply(input))
                .expectNext(delta("First chunk. "))
                .expectNext(delta("Second chunk."))
                .verifyComplete();
    }

    @Test
    void nonContentDeltaEventsPassThroughUnchanged() {
        StreamEvent finish = new StreamEvent.FinishEvent(
                ai.evacortex.nyravio.llm.FinishReason.STOP, null);
        StreamEvent thinking = new StreamEvent.ThinkingDelta("reasoning...");
        StreamEvent usage = new StreamEvent.UsageReport(
                100, 50, null, null, null);

        Flux<StreamEvent> input = Flux.just(finish, thinking, usage);

        StepVerifier.create(operator.apply(input))
                .expectNext(finish)
                .expectNext(thinking)
                .expectNext(usage)
                .verifyComplete();
    }

    @Test
    void mixedNonArtifactStreamPassesThrough() {
        StreamEvent finish = new StreamEvent.FinishEvent(
                ai.evacortex.nyravio.llm.FinishReason.STOP, null);

        Flux<StreamEvent> input = Flux.just(
                delta("Hello "),
                delta("world"),
                finish);

        StepVerifier.create(operator.apply(input))
                .expectNext(delta("Hello "))
                .expectNext(delta("world"))
                .expectNext(finish)
                .verifyComplete();
    }

    // -------------------------------------------------------------------------
    // Angle bracket in plain text that is NOT an artifact tag
    // -------------------------------------------------------------------------

    @Test
    void lessThanSignNotFollowedByAntArtifactPassesThrough() {
        // When the parser buffers '<', it peeks at the next char.  If the
        // next char makes the buffer impossible to match as "<antArtifact",
        // the buffer is flushed immediately.  The reassembled text must equal
        // the original; individual chunk boundaries may vary.
        Flux<StreamEvent> input = Flux.just(
                delta("a < b and b > c"));

        List<StreamEvent> events = collectAll(input);

        assertThat(events).allMatch(e -> e instanceof StreamEvent.ContentDelta);
        String reassembled = events.stream()
                .map(e -> ((StreamEvent.ContentDelta) e).text())
                .reduce("", String::concat);
        assertThat(reassembled).isEqualTo("a < b and b > c");
    }

    @Test
    void htmlTagInTextPassesThroughAsContent() {
        Flux<StreamEvent> input = Flux.just(
                delta("Use <b>bold</b> text."));

        List<StreamEvent> events = collectAll(input);

        // All events should be ContentDeltas
        assertThat(events).allMatch(e -> e instanceof StreamEvent.ContentDelta);
        // Reassembled text should equal the original
        String reassembled = events.stream()
                .map(e -> ((StreamEvent.ContentDelta) e).text())
                .reduce("", String::concat);
        assertThat(reassembled).isEqualTo("Use <b>bold</b> text.");
    }

    @Test
    void angleBracketInCodePassesThrough() {
        String code = "if (x < 10 && y > 5) { return; }";
        Flux<StreamEvent> input = Flux.just(delta(code));

        List<StreamEvent> events = collectAll(input);

        assertThat(events).allMatch(e -> e instanceof StreamEvent.ContentDelta);
        String text = events.stream()
                .map(e -> ((StreamEvent.ContentDelta) e).text())
                .reduce("", String::concat);
        assertThat(text).isEqualTo(code);
    }

    // -------------------------------------------------------------------------
    // Full artifact in a single chunk
    // -------------------------------------------------------------------------

    @Test
    void singleChunkArtifactProducesThreePhaseEvents() {
        String input = "<antArtifact identifier=\"hello\" type=\"code\" "
                + "title=\"Hello\" language=\"python\">"
                + "print('hi')"
                + "</antArtifact>";

        Flux<StreamEvent> stream = Flux.just(delta(input));
        List<StreamEvent> events = collectAll(stream);

        assertThat(events).hasSize(3);

        StreamEvent.ArtifactEvent start = (StreamEvent.ArtifactEvent) events.get(0);
        assertThat(start.artifactId()).isEqualTo("hello");
        assertThat(start.type()).isEqualTo("code");
        assertThat(start.title()).isEqualTo("Hello");
        assertThat(start.language()).isEqualTo("python");
        assertThat(start.content()).isNull();
        assertThat(start.versionId()).isNull();

        StreamEvent.ArtifactEvent body = (StreamEvent.ArtifactEvent) events.get(1);
        assertThat(body.artifactId()).isEqualTo("hello");
        assertThat(body.content()).isEqualTo("print('hi')");
        assertThat(body.versionId()).isNull();

        StreamEvent.ArtifactEvent end = (StreamEvent.ArtifactEvent) events.get(2);
        assertThat(end.artifactId()).isEqualTo("hello");
        assertThat(end.content()).isNull();
        assertThat(end.versionId()).isEqualTo("complete");
    }

    @Test
    void textBeforeAndAfterArtifactSplitsCorrectly() {
        String input = "Here is code:\n"
                + "<antArtifact identifier=\"app\" type=\"code\" "
                + "title=\"App\" language=\"java\">class App {}</antArtifact>"
                + "\nDone.";

        Flux<StreamEvent> stream = Flux.just(delta(input));
        List<StreamEvent> events = collectAll(stream);

        // [ContentDelta("Here is code:\n"), ArtifactStart, ArtifactBody,
        //  ArtifactEnd, ContentDelta("\nDone.")]
        assertThat(events).hasSize(5);
        assertThat(events.get(0)).isEqualTo(delta("Here is code:\n"));

        StreamEvent.ArtifactEvent start = (StreamEvent.ArtifactEvent) events.get(1);
        assertThat(start.artifactId()).isEqualTo("app");
        assertThat(start.content()).isNull();

        StreamEvent.ArtifactEvent body = (StreamEvent.ArtifactEvent) events.get(2);
        assertThat(body.content()).isEqualTo("class App {}");

        StreamEvent.ArtifactEvent end = (StreamEvent.ArtifactEvent) events.get(3);
        assertThat(end.versionId()).isEqualTo("complete");

        assertThat(events.get(4)).isEqualTo(delta("\nDone."));
    }

    // -------------------------------------------------------------------------
    // Attribute parsing
    // -------------------------------------------------------------------------

    @Test
    void assignsOneIdentifierAcrossDeltasWhenProviderOmitsIt() {
        var events = collectAll(Flux.just(delta("<antArtifact type=\"document\">"),
                delta("<h1>Moon</h1>"), delta("</antArtifact>")));
        var first = (StreamEvent.ArtifactEvent) events.get(0);
        assertThat(first.artifactId()).isNotBlank();
        assertThat(events).allSatisfy(event -> assertThat(((StreamEvent.ArtifactEvent) event).artifactId())
                .isEqualTo(first.artifactId()));
    }

    @Test
    void missingAttributesAreNull() {
        String input = "<antArtifact identifier=\"only-id\">content</antArtifact>";
        Flux<StreamEvent> stream = Flux.just(delta(input));

        List<StreamEvent> events = collectAll(stream);
        StreamEvent.ArtifactEvent start = (StreamEvent.ArtifactEvent) events.get(0);

        assertThat(start.artifactId()).isEqualTo("only-id");
        assertThat(start.type()).isNull();
        assertThat(start.title()).isNull();
        assertThat(start.language()).isNull();
    }

    @Test
    void allFourAttributesParsedCorrectly() {
        String tag = "<antArtifact identifier=\"my-id\" type=\"text/html\" "
                + "title=\"My Page\" language=\"html\">";
        Flux<StreamEvent> stream = Flux.just(
                delta(tag + "body" + "</antArtifact>"));

        List<StreamEvent> events = collectAll(stream);
        StreamEvent.ArtifactEvent start = (StreamEvent.ArtifactEvent) events.get(0);

        assertThat(start.artifactId()).isEqualTo("my-id");
        assertThat(start.type()).isEqualTo("text/html");
        assertThat(start.title()).isEqualTo("My Page");
        assertThat(start.language()).isEqualTo("html");
    }

    @Test
    void attributesInAnyOrderAreParsed() {
        String tag = "<antArtifact language=\"js\" title=\"Script\" "
                + "type=\"code\" identifier=\"script-1\">";
        Flux<StreamEvent> stream = Flux.just(
                delta(tag + "var x = 1;" + "</antArtifact>"));

        List<StreamEvent> events = collectAll(stream);
        StreamEvent.ArtifactEvent start = (StreamEvent.ArtifactEvent) events.get(0);

        assertThat(start.artifactId()).isEqualTo("script-1");
        assertThat(start.type()).isEqualTo("code");
        assertThat(start.title()).isEqualTo("Script");
        assertThat(start.language()).isEqualTo("js");
    }

    @Test
    void artifactMetadataRepeatedInBodyAndEndEvents() {
        String input = "<antArtifact identifier=\"x\" type=\"code\" "
                + "title=\"T\" language=\"py\">body</antArtifact>";
        Flux<StreamEvent> stream = Flux.just(delta(input));

        List<StreamEvent> events = collectAll(stream);
        StreamEvent.ArtifactEvent body = (StreamEvent.ArtifactEvent) events.get(1);
        StreamEvent.ArtifactEvent end  = (StreamEvent.ArtifactEvent) events.get(2);

        assertThat(body.artifactId()).isEqualTo("x");
        assertThat(body.type()).isEqualTo("code");
        assertThat(body.title()).isEqualTo("T");
        assertThat(body.language()).isEqualTo("py");

        assertThat(end.artifactId()).isEqualTo("x");
        assertThat(end.type()).isEqualTo("code");
        assertThat(end.title()).isEqualTo("T");
        assertThat(end.language()).isEqualTo("py");
        assertThat(end.versionId()).isEqualTo("complete");
    }

    // -------------------------------------------------------------------------
    // Tag split across chunk boundaries
    // -------------------------------------------------------------------------

    @Test
    void openTagSplitAcrossChunks() {
        // Split: "<antArtifact id" | "entifier=\"x\" type=\"code\">body</antArtifact>"
        Flux<StreamEvent> stream = Flux.just(
                delta("<antArtifact id"),
                delta("entifier=\"x\" type=\"code\">body</antArtifact>"));

        List<StreamEvent> events = collectAll(stream);
        StreamEvent.ArtifactEvent start = (StreamEvent.ArtifactEvent) events.get(0);
        assertThat(start.artifactId()).isEqualTo("x");
        assertThat(start.type()).isEqualTo("code");
        assertThat(start.content()).isNull();

        StreamEvent.ArtifactEvent body = (StreamEvent.ArtifactEvent) events.get(1);
        assertThat(body.content()).isEqualTo("body");

        StreamEvent.ArtifactEvent end = (StreamEvent.ArtifactEvent) events.get(2);
        assertThat(end.versionId()).isEqualTo("complete");
    }

    @Test
    void closeTagSplitAcrossChunks() {
        // Open tag in first chunk, close tag split across chunks 2 and 3
        Flux<StreamEvent> stream = Flux.just(
                delta("<antArtifact identifier=\"y\" type=\"code\">hello"),
                delta("</antArti"),
                delta("fact>"));

        List<StreamEvent> events = collectAll(stream);

        // Find start event
        StreamEvent.ArtifactEvent start = (StreamEvent.ArtifactEvent) events.get(0);
        assertThat(start.content()).isNull();

        // Body content assembled across chunks
        String bodyText = events.stream()
                .filter(e -> e instanceof StreamEvent.ArtifactEvent ae
                        && ae.content() != null)
                .map(e -> ((StreamEvent.ArtifactEvent) e).content())
                .reduce("", String::concat);
        assertThat(bodyText).isEqualTo("hello");

        // End event
        StreamEvent.ArtifactEvent end = events.stream()
                .filter(e -> e instanceof StreamEvent.ArtifactEvent ae
                        && "complete".equals(ae.versionId()))
                .map(e -> (StreamEvent.ArtifactEvent) e)
                .findFirst().orElseThrow();
        assertThat(end.artifactId()).isEqualTo("y");
    }

    @Test
    void openTagSplitRightAtLessThan() {
        // First chunk ends with '<', second starts with 'antArtifact...'
        Flux<StreamEvent> stream = Flux.just(
                delta("Preamble<"),
                delta("antArtifact identifier=\"z\" type=\"code\">data</antArtifact>"));

        List<StreamEvent> events = collectAll(stream);

        assertThat(events.get(0)).isEqualTo(delta("Preamble"));
        StreamEvent.ArtifactEvent start = (StreamEvent.ArtifactEvent) events.get(1);
        assertThat(start.artifactId()).isEqualTo("z");
        assertThat(start.content()).isNull();

        StreamEvent.ArtifactEvent body = (StreamEvent.ArtifactEvent) events.get(2);
        assertThat(body.content()).isEqualTo("data");

        StreamEvent.ArtifactEvent end = (StreamEvent.ArtifactEvent) events.get(3);
        assertThat(end.versionId()).isEqualTo("complete");
    }

    @Test
    void openTagSplitAtEveryCharacter() {
        // Build the open tag and split it one character at a time.
        String fullTag  = "<antArtifact identifier=\"split\" type=\"code\">x</antArtifact>";
        List<StreamEvent> chunks = new ArrayList<>();
        for (char c : fullTag.toCharArray()) {
            chunks.add(delta(String.valueOf(c)));
        }

        List<StreamEvent> events = collectAll(Flux.fromIterable(chunks));

        StreamEvent.ArtifactEvent start = (StreamEvent.ArtifactEvent) events.get(0);
        assertThat(start.artifactId()).isEqualTo("split");
        assertThat(start.content()).isNull();

        StreamEvent.ArtifactEvent body = (StreamEvent.ArtifactEvent) events.get(1);
        assertThat(body.content()).isEqualTo("x");

        StreamEvent.ArtifactEvent end = (StreamEvent.ArtifactEvent) events.get(2);
        assertThat(end.versionId()).isEqualTo("complete");
    }

    // -------------------------------------------------------------------------
    // Multiple artifacts in one stream
    // -------------------------------------------------------------------------

    @Test
    void twoArtifactsInOneStream() {
        String input = "Before"
                + "<antArtifact identifier=\"a1\" type=\"code\" "
                + "title=\"First\" language=\"py\">print(1)</antArtifact>"
                + " Middle "
                + "<antArtifact identifier=\"a2\" type=\"text\" "
                + "title=\"Second\" language=\"\">Hello</antArtifact>"
                + "After";

        List<StreamEvent> events = collectAll(Flux.just(delta(input)));

        // ContentDelta("Before"), A1-start, A1-body, A1-end,
        // ContentDelta(" Middle "), A2-start, A2-body, A2-end, ContentDelta("After")
        assertThat(events).hasSize(9);

        assertThat(events.get(0)).isEqualTo(delta("Before"));

        StreamEvent.ArtifactEvent a1Start = (StreamEvent.ArtifactEvent) events.get(1);
        assertThat(a1Start.artifactId()).isEqualTo("a1");
        assertThat(a1Start.content()).isNull();

        StreamEvent.ArtifactEvent a1Body = (StreamEvent.ArtifactEvent) events.get(2);
        assertThat(a1Body.content()).isEqualTo("print(1)");

        StreamEvent.ArtifactEvent a1End = (StreamEvent.ArtifactEvent) events.get(3);
        assertThat(a1End.versionId()).isEqualTo("complete");

        assertThat(events.get(4)).isEqualTo(delta(" Middle "));

        StreamEvent.ArtifactEvent a2Start = (StreamEvent.ArtifactEvent) events.get(5);
        assertThat(a2Start.artifactId()).isEqualTo("a2");

        StreamEvent.ArtifactEvent a2Body = (StreamEvent.ArtifactEvent) events.get(6);
        assertThat(a2Body.content()).isEqualTo("Hello");

        StreamEvent.ArtifactEvent a2End = (StreamEvent.ArtifactEvent) events.get(7);
        assertThat(a2End.versionId()).isEqualTo("complete");

        assertThat(events.get(8)).isEqualTo(delta("After"));
    }

    @Test
    void secondArtifactHasCorrectMetadata() {
        String input =
                "<antArtifact identifier=\"first\" type=\"code\" "
                + "title=\"T1\" language=\"py\">a</antArtifact>"
                + "<antArtifact identifier=\"second\" type=\"text\" "
                + "title=\"T2\" language=\"md\">b</antArtifact>";

        List<StreamEvent> events = collectAll(Flux.just(delta(input)));

        StreamEvent.ArtifactEvent secondStart =
                (StreamEvent.ArtifactEvent) events.get(3); // after first's 3 events

        assertThat(secondStart.artifactId()).isEqualTo("second");
        assertThat(secondStart.type()).isEqualTo("text");
        assertThat(secondStart.title()).isEqualTo("T2");
        assertThat(secondStart.language()).isEqualTo("md");
    }

    // -------------------------------------------------------------------------
    // Artifact body containing HTML/code with '<' characters
    // -------------------------------------------------------------------------

    @Test
    void artifactBodyWithHtmlTagsEmittedAsArtifactContent() {
        String body = "<html><body><p>Hello</p></body></html>";
        String input = "<antArtifact identifier=\"page\" type=\"text/html\" "
                + "title=\"Page\" language=\"html\">"
                + body
                + "</antArtifact>";

        List<StreamEvent> events = collectAll(Flux.just(delta(input)));

        // All intermediate events should be ArtifactEvent with non-null content
        String assembledBody = events.stream()
                .filter(e -> e instanceof StreamEvent.ArtifactEvent ae
                        && ae.content() != null)
                .map(e -> ((StreamEvent.ArtifactEvent) e).content())
                .reduce("", String::concat);

        assertThat(assembledBody).isEqualTo(body);

        StreamEvent.ArtifactEvent end = (StreamEvent.ArtifactEvent) events.getLast();
        assertThat(end.versionId()).isEqualTo("complete");
    }

    @Test
    void artifactBodyWithXmlLikeTagsIsPreserved() {
        String body = "<foo>bar</foo><baz/>";
        String input = "<antArtifact identifier=\"x\" type=\"code\" "
                + "title=\"X\" language=\"xml\">" + body + "</antArtifact>";

        List<StreamEvent> events = collectAll(Flux.just(delta(input)));

        String assembled = events.stream()
                .filter(e -> e instanceof StreamEvent.ArtifactEvent ae
                        && ae.content() != null)
                .map(e -> ((StreamEvent.ArtifactEvent) e).content())
                .reduce("", String::concat);
        assertThat(assembled).isEqualTo(body);
    }

    // -------------------------------------------------------------------------
    // Edge cases: malformed / incomplete tags
    // -------------------------------------------------------------------------

    @Test
    void incompleteOpenTagAtEndOfStreamFlushedAsContent() {
        // Stream ends while tag buffer still holds a partial open tag
        Flux<StreamEvent> stream = Flux.just(
                delta("Text before "),
                delta("<antArtifact identifier=\"inc"));
        // Stream ends without closing the tag

        List<StreamEvent> events = collectAll(stream);

        assertThat(events).allMatch(e -> e instanceof StreamEvent.ContentDelta);
        String text = events.stream()
                .map(e -> ((StreamEvent.ContentDelta) e).text())
                .reduce("", String::concat);
        assertThat(text).isEqualTo("Text before <antArtifact identifier=\"inc");
    }

    @Test
    void partialClosingTagAtEndOfStreamFlushedAsArtifactContent() {
        // Stream ends in the middle of a close tag
        Flux<StreamEvent> stream = Flux.just(
                delta("<antArtifact identifier=\"q\" type=\"code\" "
                        + "title=\"Q\" language=\"py\">code"),
                delta("</antArti")); // stream ends here

        List<StreamEvent> events = collectAll(stream);

        // Expect: ArtifactStart, ArtifactBody("code"), ArtifactBody("</antArti")
        // (no end event because stream terminated)
        StreamEvent.ArtifactEvent start = (StreamEvent.ArtifactEvent) events.get(0);
        assertThat(start.content()).isNull();

        String assembled = events.stream()
                .filter(e -> e instanceof StreamEvent.ArtifactEvent ae
                        && ae.content() != null)
                .map(e -> ((StreamEvent.ArtifactEvent) e).content())
                .reduce("", String::concat);
        assertThat(assembled).isEqualTo("code</antArti");
    }

    @Test
    void tagLookingLikeAntArtifactButIsNotEmittedAsContent() {
        // "<antAlgorithm>" should not trigger the artifact state machine
        Flux<StreamEvent> stream = Flux.just(
                delta("<antAlgorithm>fast</antAlgorithm>"));

        List<StreamEvent> events = collectAll(stream);

        assertThat(events).allMatch(e -> e instanceof StreamEvent.ContentDelta);
        String text = events.stream()
                .map(e -> ((StreamEvent.ContentDelta) e).text())
                .reduce("", String::concat);
        assertThat(text).isEqualTo("<antAlgorithm>fast</antAlgorithm>");
    }

    @Test
    void emptyContentDeltaIsIgnored() {
        Flux<StreamEvent> stream = Flux.just(
                delta(""),
                delta("Hello"),
                delta(""));

        StepVerifier.create(operator.apply(stream))
                .expectNext(delta("Hello"))
                .verifyComplete();
    }

    @Test
    void nullTextInContentDeltaIsIgnored() {
        Flux<StreamEvent> stream = Flux.just(
                new StreamEvent.ContentDelta(null),
                delta("Hello"));

        StepVerifier.create(operator.apply(stream))
                .expectNext(delta("Hello"))
                .verifyComplete();
    }

    // -------------------------------------------------------------------------
    // State isolation — two independent subscriptions
    // -------------------------------------------------------------------------

    @Test
    void twoSubscriptionsHaveIndependentState() {
        // Each apply() call should produce a fresh state object; subscribing
        // the same Flux twice should yield two independent transformed streams.
        String input = "<antArtifact identifier=\"iso\" type=\"code\" "
                + "title=\"Iso\" language=\"py\">pass</antArtifact>";

        List<StreamEvent> events1 = collectAll(Flux.just(delta(input)));
        List<StreamEvent> events2 = collectAll(Flux.just(delta(input)));

        assertThat(events1).hasSize(3);
        assertThat(events2).hasSize(3);

        StreamEvent.ArtifactEvent start1 =
                (StreamEvent.ArtifactEvent) events1.get(0);
        StreamEvent.ArtifactEvent start2 =
                (StreamEvent.ArtifactEvent) events2.get(0);

        assertThat(start1.artifactId()).isEqualTo("iso");
        assertThat(start2.artifactId()).isEqualTo("iso");
    }

    // -------------------------------------------------------------------------
    // Real-world Anthropic-style example
    // -------------------------------------------------------------------------

    @Test
    void realisticAnthropicOutputParsedCorrectly() {
        // Simulate a realistic streamed response in multiple chunks
        List<StreamEvent> chunks = List.of(
                delta("Here is a solution:\n\n"),
                delta("<antArtifact identifier=\"my-app\" type=\"code\" "),
                delta("title=\"Main Application\" language=\"python\">"),
                delta("def main():\n"),
                delta("    print(\"Hello, world!\")\n"),
                delta("</antArtifact>"),
                delta("\n\nThe code above demonstrates a simple app."));

        List<StreamEvent> events = collectAll(Flux.fromIterable(chunks));

        // Preamble
        assertThat(events.get(0))
                .isEqualTo(delta("Here is a solution:\n\n"));

        // Artifact start
        StreamEvent.ArtifactEvent start = (StreamEvent.ArtifactEvent) events.get(1);
        assertThat(start.artifactId()).isEqualTo("my-app");
        assertThat(start.type()).isEqualTo("code");
        assertThat(start.title()).isEqualTo("Main Application");
        assertThat(start.language()).isEqualTo("python");
        assertThat(start.content()).isNull();
        assertThat(start.versionId()).isNull();

        // Body deltas
        String body = events.stream()
                .filter(e -> e instanceof StreamEvent.ArtifactEvent ae
                        && ae.content() != null)
                .map(e -> ((StreamEvent.ArtifactEvent) e).content())
                .reduce("", String::concat);
        assertThat(body).isEqualTo("def main():\n    print(\"Hello, world!\")\n");

        // End event
        StreamEvent last = events.getLast();
        assertThat(last)
                .isEqualTo(delta("\n\nThe code above demonstrates a simple app."));

        StreamEvent.ArtifactEvent end = events.stream()
                .filter(e -> e instanceof StreamEvent.ArtifactEvent ae
                        && "complete".equals(ae.versionId()))
                .map(e -> (StreamEvent.ArtifactEvent) e)
                .findFirst().orElseThrow();
        assertThat(end.artifactId()).isEqualTo("my-app");
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static StreamEvent.ContentDelta delta(String text) {
        return new StreamEvent.ContentDelta(text);
    }

    /**
     * Applies the operator to {@code flux} and collects all emitted events.
     * Use this instead of calling {@code operator.apply()} manually in tests
     * that only need the resulting list.
     */
    private List<StreamEvent> collectAll(Flux<StreamEvent> rawInput) {
        List<StreamEvent> result = new ArrayList<>();
        operator.apply(rawInput).toIterable().forEach(result::add);
        return result;
    }

    @Test
    void introductionCannotTurnAnUnclosedDocumentIntoASuccess() {
        var input = Flux.<StreamEvent>just(
                delta("Here. <antArtifact identifier=\"draft\" type=\"document\" title=\"Draft\"># Partial"),
                new StreamEvent.FinishEvent(ai.evacortex.nyravio.llm.FinishReason.STOP, null));
        var terminal = operator.apply(input).ofType(StreamEvent.FinishEvent.class).single().block();
        assertThat(terminal).isEqualTo(StreamEvent.FinishEvent.failed(StreamEvent.Failure.INCOMPLETE_ARTIFACT));
    }

    @Test void literalMarkupSurvivesEverySplitInsideAndOutsideCode() {
        String escaped = "<\\antArtifact type=\"code\">example<\\/antArtifact>";
        String literal = "<antArtifact type=\"code\">example</antArtifact>";
        String input = escaped + "<antArtifact type=\"code\">" + escaped + "</antArtifact>";
        for (int i = 0; i < input.length(); i++) {
            var events = collectAll(Flux.just(delta(input.substring(0, i)), delta(input.substring(i))));
            var body = new StringBuilder();
            var prose = new StringBuilder();
            for (var event : events) {
                if (event instanceof StreamEvent.ContentDelta d) prose.append(d.text());
                if (event instanceof StreamEvent.ArtifactEvent a && a.content() != null) body.append(a.content());
            }
            assertThat(body.toString()).isEqualTo(literal);
            assertThat(prose.toString()).isEqualTo(literal);
        }
    }

    @Test void rejectsMalformedMetadataAndBoundsAnUnterminatedOpening() {
        for (String fields : List.of("type=code>", "type=\"unsupported\">", "type=\"code\" type=\"code\">",
                "title=\"" + "a".repeat(501) + "\">", "language=\"" + "a".repeat(65) + "\">",
                "identifier=\"" + "a".repeat(256) + "\">", "title=\"" + "x".repeat(1000000))) {
            StepVerifier.create(operator.apply(Flux.just(delta("<antArtifact " + fields))))
                    .expectError(ArtifactDetectionOperator.InvalidMarkup.class).verify();
        }
    }
}
