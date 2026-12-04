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
        int groupStartCp = text.codePointCount(0, groupStart);

        for (int i = 1; i < sentences.size(); i++) {
            SentenceSpan next = sentences.get(i);
            int prospectiveLength = next.end() - groupStart;

            if (prospectiveLength > targetSize && groupEnd > groupStart) {
                // Emit current group
                String content = text.substring(groupStart, groupEnd);
                int contentCp = content.codePointCount(0, content.length());
                chunks.add(new TextChunk(chunkIndex++, content, groupStart,
                        content.length(), groupStartCp, groupStartCp + contentCp));

                // Advance: count code points from old start to new start
                groupStartCp += text.codePointCount(groupStart, next.start());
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
                int remainingCp = remaining.codePointCount(0, remaining.length());
                chunks.add(new TextChunk(chunkIndex, remaining, groupStart,
                        remaining.length(), groupStartCp, groupStartCp + remainingCp));
            }
        }
        return chunks;
    }

    /**
     * Post-processes a chunk list, splitting any chunk that exceeds the hard
     * maximum code point count into sub-chunks at code point boundaries.
     * Re-indexes all chunks sequentially.
     *
     * @param chunks  original chunk list
     * @param hardMax maximum code points per chunk
     * @return a new list where every chunk is within the limit
     */
    static List<TextChunk> enforceHardMax(List<TextChunk> chunks, int hardMax) {
        boolean anyExceeds = false;
        for (TextChunk c : chunks) {
            if (c.content().codePointCount(0, c.content().length()) > hardMax) {
                anyExceeds = true;
                break;
            }
        }
        if (!anyExceeds) {
            return chunks;
        }
        List<TextChunk> result = new ArrayList<>();
        int idx = 0;
        for (TextChunk c : chunks) {
            int cpCount = c.content().codePointCount(0, c.content().length());
            if (cpCount <= hardMax) {
                result.add(new TextChunk(idx++, c.content(), c.charOffset(),
                        c.charLength(), c.startCodepoint(), c.endCodepoint()));
                continue;
            }
            // Sub-chunk at code point boundaries
            String text = c.content();
            int subCharStart = 0;
            int subCpStart = c.startCodepoint();
            while (subCharStart < text.length()) {
                String remaining = text.substring(subCharStart);
                int remainingCp = remaining.codePointCount(0, remaining.length());
                if (remainingCp <= hardMax) {
                    result.add(new TextChunk(idx++, remaining,
                            c.charOffset() + subCharStart, remaining.length(),
                            subCpStart, subCpStart + remainingCp));
                    break;
                }
                int charLen = remaining.offsetByCodePoints(0, hardMax);
                String sub = remaining.substring(0, charLen);
                result.add(new TextChunk(idx++, sub,
                        c.charOffset() + subCharStart, charLen,
                        subCpStart, subCpStart + hardMax));
                subCharStart += charLen;
                subCpStart += hardMax;
            }
        }
        return result;
    }

    record SentenceSpan(int start, int end) {}
}
