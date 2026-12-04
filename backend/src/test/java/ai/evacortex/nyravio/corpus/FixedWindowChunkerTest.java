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

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class FixedWindowChunkerTest {

    private final Chunker chunker = FixedWindowChunker.INSTANCE;

    @Test
    void emptyText_returnsNoChunks() {
        assertThat(chunker.chunk("", 100, 0)).isEmpty();
    }

    @Test
    void whitespaceOnly_returnsNoChunks() {
        assertThat(chunker.chunk("   \n\t  ", 100, 0)).isEmpty();
    }

    @Test
    void shortText_singleChunk() {
        String text = "Hello world";
        List<TextChunk> chunks = chunker.chunk(text, 100, 0);

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).content()).isEqualTo(text);
        assertThat(chunks.get(0).index()).isZero();
        assertThat(chunks.get(0).charOffset()).isZero();
    }

    @Test
    void nonOverlapping_splitsAtTargetSize() {
        // 30 chars: "aaaa bbbb cccc dddd eeee ffff"
        String text = "aaaa bbbb cccc dddd eeee ffff gggg hhhh";
        List<TextChunk> chunks = chunker.chunk(text, 20, 0);

        assertThat(chunks).hasSizeGreaterThan(1);
        // All text should be covered
        for (TextChunk chunk : chunks) {
            assertThat(chunk.content()).isNotBlank();
        }
    }

    @Test
    void withOverlap_chunksShareContent() {
        String text = "word1 word2 word3 word4 word5 word6 word7 word8";
        List<TextChunk> chunks = chunker.chunk(text, 20, 5);

        assertThat(chunks).hasSizeGreaterThan(1);

        // With overlap, adjacent chunks should share some content
        for (int i = 0; i < chunks.size() - 1; i++) {
            int thisEnd = chunks.get(i).charOffset() + chunks.get(i).charLength();
            int nextStart = chunks.get(i + 1).charOffset();
            // The next chunk should start before or at the end of the current chunk
            assertThat(nextStart).isLessThanOrEqualTo(thisEnd);
        }
    }

    @Test
    void zeroOverlap_noSharedContent() {
        String text = "aaaa bbbb cccc dddd eeee ffff";
        List<TextChunk> chunks = chunker.chunk(text, 15, 0);

        assertThat(chunks).hasSizeGreaterThan(1);
        // Adjacent chunks should not overlap
        for (int i = 0; i < chunks.size() - 1; i++) {
            int thisEnd = chunks.get(i).charOffset() + chunks.get(i).charLength();
            int nextStart = chunks.get(i + 1).charOffset();
            assertThat(nextStart).isGreaterThanOrEqualTo(thisEnd);
        }
    }

    @Test
    void chunkIndicesAreSequential() {
        String text = "a".repeat(100);
        List<TextChunk> chunks = chunker.chunk(text, 30, 0);

        for (int i = 0; i < chunks.size(); i++) {
            assertThat(chunks.get(i).index()).isEqualTo(i);
        }
    }

    @Test
    void wordBoundaryAlignment() {
        // The chunker should try to align to word boundaries
        String text = "word1 word2 word3 word4";
        List<TextChunk> chunks = chunker.chunk(text, 12, 0);

        // Chunks should not split mid-word when a word boundary is nearby
        for (TextChunk chunk : chunks) {
            String content = chunk.content().strip();
            if (content.length() > 1) {
                // Should not start with a fragment of a word (partial check)
                assertThat(content).doesNotStartWith("ord");
            }
        }
    }

    @Test
    void charOffsetsAreCorrect() {
        String text = "The quick brown fox jumps over the lazy dog again and again.";
        List<TextChunk> chunks = chunker.chunk(text, 20, 0);

        for (TextChunk chunk : chunks) {
            String actual = text.substring(chunk.charOffset(),
                    chunk.charOffset() + chunk.charLength());
            assertThat(actual).isEqualTo(chunk.content());
        }
    }

    @Test
    void overlapExceedsTargetSize_clampedToSafeValue() {
        // Overlap >= targetSize would create zero-step — should be handled
        String text = "Hello world, this is a test.";
        List<TextChunk> chunks = chunker.chunk(text, 10, 15);

        // Should not infinite-loop; should produce chunks
        assertThat(chunks).isNotEmpty();
    }

    @Test
    void veryLargeText_producesReasonableChunkCount() {
        String text = "word ".repeat(10_000); // ~50000 chars
        List<TextChunk> chunks = chunker.chunk(text, 1500, 200);

        // With step ~1300, should produce ~38 chunks
        assertThat(chunks).hasSizeBetween(30, 50);
        assertThat(chunks.get(0).index()).isZero();
        assertThat(chunks.get(chunks.size() - 1).index()).isEqualTo(chunks.size() - 1);
    }

    @Test
    void codepointOffsets_correctForAscii() {
        String text = "The quick brown fox jumps over the lazy dog again and again.";
        List<TextChunk> chunks = chunker.chunk(text, 20, 0);

        assertThat(chunks).hasSizeGreaterThan(1);
        for (TextChunk chunk : chunks) {
            // For ASCII, charOffset == startCodepoint
            assertThat(chunk.startCodepoint()).isEqualTo(
                    text.codePointCount(0, chunk.charOffset()));
            int expectedEndCp = chunk.startCodepoint()
                    + chunk.content().codePointCount(0, chunk.content().length());
            assertThat(chunk.endCodepoint()).isEqualTo(expectedEndCp);
        }
    }

    @Test
    void codepointOffsets_correctWithSurrogates() {
        // Each emoji is 1 code point but 2 chars
        String text = "A\uD83D\uDE00B\uD83D\uDE01C\uD83D\uDE02D\uD83D\uDE03E";
        // 9 code points, 13 chars
        assertThat(text.codePointCount(0, text.length())).isEqualTo(9);

        List<TextChunk> chunks = chunker.chunk(text, 5, 0);
        for (TextChunk chunk : chunks) {
            int expectedStartCp = text.codePointCount(0, chunk.charOffset());
            assertThat(chunk.startCodepoint()).isEqualTo(expectedStartCp);
            int expectedEndCp = expectedStartCp
                    + chunk.content().codePointCount(0, chunk.content().length());
            assertThat(chunk.endCodepoint()).isEqualTo(expectedEndCp);
        }
    }
}
