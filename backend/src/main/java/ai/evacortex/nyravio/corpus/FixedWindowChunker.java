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

import java.util.ArrayList;
import java.util.List;

/**
 * Splits text into fixed-size character windows with configurable overlap.
 * Window boundaries are aligned to word boundaries where possible to avoid
 * splitting mid-word.
 *
 * <p>The overlap ensures that information near a split boundary appears in
 * at least two chunks, reducing the chance of losing context at boundaries.
 * Setting overlap to zero produces non-overlapping windows.
 *
 * <p>This class is stateless and thread-safe.
 */
final class FixedWindowChunker implements Chunker {

    static final FixedWindowChunker INSTANCE = new FixedWindowChunker();

    /**
     * Maximum number of characters to scan backward when looking for a word
     * boundary to align the window end. If no boundary is found within this
     * range, the window ends at the exact target position.
     */
    private static final int WORD_BOUNDARY_SCAN_LIMIT = 50;

    private FixedWindowChunker() {}

    @Override
    public List<TextChunk> chunk(String text, int targetSize, int overlap) {
        if (text.isBlank()) {
            return List.of();
        }

        int effectiveOverlap = Math.max(0, Math.min(overlap, targetSize - 1));
        int step = targetSize - effectiveOverlap;
        if (step <= 0) {
            step = 1;
        }

        List<TextChunk> chunks = new ArrayList<>();
        int chunkIndex = 0;
        int pos = 0;
        int cpPos = 0;
        int lastCharPos = 0;

        while (pos < text.length()) {
            cpPos += text.codePointCount(lastCharPos, pos);
            lastCharPos = pos;

            int rawEnd = Math.min(pos + targetSize, text.length());
            int end = alignToWordBoundary(text, pos, rawEnd);

            // Never split in the middle of a UTF-16 surrogate pair — include
            // the low surrogate in this chunk to produce valid text and
            // guarantee correct incremental code point counting.
            if (end > pos && end < text.length()
                    && Character.isHighSurrogate(text.charAt(end - 1))
                    && Character.isLowSurrogate(text.charAt(end))) {
                end++;
            }

            String content = text.substring(pos, end);
            if (!content.isBlank()) {
                int contentCp = content.codePointCount(0, content.length());
                chunks.add(new TextChunk(chunkIndex++, content, pos, content.length(),
                        cpPos, cpPos + contentCp));
            }

            if (end >= text.length()) {
                break;
            }

            // Compute next position based on actual chunk end to prevent
            // content loss from word-boundary alignment pulling end backward.
            // With overlap: next window starts (end - effectiveOverlap).
            // Without overlap: next window starts at end (no gap).
            int nextPos = end - effectiveOverlap;
            // Ensure we always advance to avoid infinite loop
            if (nextPos <= pos) {
                nextPos = pos + 1;
            }
            pos = nextPos;
        }

        return chunks;
    }

    /**
     * Tries to align the window end to a word boundary by scanning backward
     * from rawEnd. Returns rawEnd unchanged if no whitespace is found within
     * the scan limit, or if the text ends exactly at rawEnd.
     */
    private static int alignToWordBoundary(String text, int windowStart, int rawEnd) {
        if (rawEnd >= text.length()) {
            return rawEnd;
        }
        // If the character at rawEnd is whitespace, it's already a good boundary
        if (Character.isWhitespace(text.charAt(rawEnd))) {
            return rawEnd;
        }

        int scanStart = Math.max(windowStart + 1, rawEnd - WORD_BOUNDARY_SCAN_LIMIT);
        for (int i = rawEnd - 1; i >= scanStart; i--) {
            if (Character.isWhitespace(text.charAt(i))) {
                return i + 1;
            }
        }
        // No word boundary found within scan range — use exact position
        return rawEnd;
    }
}
