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
package ai.evacortex.nyravio.corpus;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Splits text at sentence boundaries, grouping consecutive sentences until
 * adding the next sentence would exceed the target chunk size.
 *
 * <p>Uses {@link BreakIterator#getSentenceInstance(Locale)} for Unicode-aware
 * sentence boundary detection. The algorithm preserves natural semantic units
 * and produces chunks that read coherently.
 *
 * <p>This class is stateless and thread-safe.
 */
final class SentenceChunker implements Chunker {

    static final SentenceChunker INSTANCE = new SentenceChunker();

    private SentenceChunker() {}

    @Override
    public List<TextChunk> chunk(String text, int targetSize, int overlap) {
        List<SentenceSpan> sentences = detectSentences(text);
        if (sentences.isEmpty()) {
            return List.of();
        }
        return groupSentencesIntoChunks(text, sentences, targetSize);
    }

    /**
     * Detects sentence boundaries using Java's BreakIterator, which implements
     * Unicode UAX #29 sentence break rules.
     */
    static List<SentenceSpan> detectSentences(String text) {
        List<SentenceSpan> sentences = new ArrayList<>();
        BreakIterator iterator = BreakIterator.getSentenceInstance(Locale.ROOT);
        iterator.setText(text);

        int start = iterator.first();
        int end = iterator.next();
        while (end != BreakIterator.DONE) {
            String segment = text.substring(start, end);
            if (!segment.isBlank()) {
                sentences.add(new SentenceSpan(start, end));
            }
            start = end;
            end = iterator.next();
        }
        return sentences;
    }

    private static List<TextChunk> groupSentencesIntoChunks(
            String text, List<SentenceSpan> sentences, int targetSize) {

        List<TextChunk> chunks = new ArrayList<>();
        int chunkIndex = 0;
        int groupStart = sentences.get(0).start();
        int groupEnd = sentences.get(0).end();

        for (int i = 1; i < sentences.size(); i++) {
            SentenceSpan next = sentences.get(i);
            int prospectiveLength = next.end() - groupStart;

            if (prospectiveLength > targetSize && groupEnd > groupStart) {
                // Current group is full — emit it
                chunks.add(createChunk(text, chunkIndex++, groupStart, groupEnd));
                groupStart = next.start();
                groupEnd = next.end();
            } else {
                groupEnd = next.end();
            }
        }

        // Emit final group
        if (groupEnd > groupStart) {
            String remaining = text.substring(groupStart, groupEnd);
            if (!remaining.isBlank()) {
                chunks.add(createChunk(text, chunkIndex, groupStart, groupEnd));
            }
        }
        return chunks;
    }

    private static TextChunk createChunk(String text, int index, int start, int end) {
        String content = text.substring(start, end);
        return new TextChunk(index, content, start, content.length());
    }

    record SentenceSpan(int start, int end) {}
}
