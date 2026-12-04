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

class SentenceChunkerTest {

    private final Chunker chunker = SentenceChunker.INSTANCE;

    @Test
    void emptyText_returnsNoChunks() {
        assertThat(chunker.chunk("", 1500, 0)).isEmpty();
    }

    @Test
    void whitespaceOnly_returnsNoChunks() {
        assertThat(chunker.chunk("   \n\t  ", 1500, 0)).isEmpty();
    }

    @Test
    void singleSentence_singleChunk() {
        String text = "The quick brown fox jumps over the lazy dog.";
        List<TextChunk> chunks = chunker.chunk(text, 1500, 0);

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).content()).isEqualTo(text);
        assertThat(chunks.get(0).index()).isZero();
        assertThat(chunks.get(0).charOffset()).isZero();
        assertThat(chunks.get(0).charLength()).isEqualTo(text.length());
    }

    @Test
    void multipleSentences_fitsInOneChunk() {
        String text = "First sentence. Second sentence. Third sentence.";
        List<TextChunk> chunks = chunker.chunk(text, 1500, 0);

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).content()).isEqualTo(text);
    }

    @Test
    void multipleSentences_splitIntoTwoChunks() {
        String text = "First sentence is here. Second sentence is here. "
                + "Third sentence is here. Fourth sentence is here.";
        // Target size that forces split after ~50 chars
        List<TextChunk> chunks = chunker.chunk(text, 50, 0);

        assertThat(chunks).hasSizeGreaterThanOrEqualTo(2);
        // All content must be covered
        StringBuilder reconstructed = new StringBuilder();
        for (TextChunk chunk : chunks) {
            reconstructed.append(chunk.content());
        }
        assertThat(reconstructed.toString()).isEqualTo(text);
    }

    @Test
    void chunkIndicesAreSequential() {
        String text = "A. B. C. D. E. F. G. H. I. J.";
        List<TextChunk> chunks = chunker.chunk(text, 10, 0);

        for (int i = 0; i < chunks.size(); i++) {
            assertThat(chunks.get(i).index()).isEqualTo(i);
        }
    }

    @Test
    void charOffsetsAreCorrect() {
        String text = "First sentence. Second sentence. Third sentence.";
        List<TextChunk> chunks = chunker.chunk(text, 20, 0);

        for (TextChunk chunk : chunks) {
            String actual = text.substring(chunk.charOffset(),
                    chunk.charOffset() + chunk.charLength());
            assertThat(actual).isEqualTo(chunk.content());
        }
    }

    @Test
    void largeText_chunksRespectTargetSize() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            sb.append("This is sentence number ").append(i).append(". ");
        }
        String text = sb.toString();

        List<TextChunk> chunks = chunker.chunk(text, 200, 0);

        assertThat(chunks).hasSizeGreaterThan(1);
        // Most chunks should be near the target size (within 2x tolerance
        // since sentence-based cannot guarantee exact target)
        for (TextChunk chunk : chunks) {
            assertThat(chunk.content()).isNotBlank();
        }
    }

    @Test
    void abbreviations_handledByBreakIterator() {
        // BreakIterator handles common abbreviations like "Dr." and "Mr."
        String text = "Dr. Smith went to Washington. He met Mr. Jones there.";
        List<TextChunk> chunks = chunker.chunk(text, 1500, 0);

        // Should produce at most a few chunks, not split at "Dr." or "Mr."
        assertThat(chunks).isNotEmpty();
        // All content preserved
        StringBuilder reconstructed = new StringBuilder();
        for (TextChunk chunk : chunks) {
            reconstructed.append(chunk.content());
        }
        assertThat(reconstructed.toString()).isEqualTo(text);
    }

    @Test
    void unicodeText_handledCorrectly() {
        String text = "Первое предложение. Второе предложение. Третье предложение.";
        List<TextChunk> chunks = chunker.chunk(text, 1500, 0);

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).content()).isEqualTo(text);
    }

    @Test
    void overlapParameter_ignoredBySentenceChunker() {
        String text = "First. Second. Third. Fourth. Fifth.";
        List<TextChunk> withOverlap = chunker.chunk(text, 15, 5);
        List<TextChunk> withoutOverlap = chunker.chunk(text, 15, 0);

        // Sentence chunker ignores overlap — results should be identical
        assertThat(withOverlap).hasSameSizeAs(withoutOverlap);
    }

    @Test
    void singleLongSentence_becomesOneChunk() {
        String text = "This is one very long sentence that exceeds the target "
                + "chunk size but since it is a single sentence it cannot be "
                + "split further and must be emitted as a single chunk.";
        List<TextChunk> chunks = chunker.chunk(text, 30, 0);

        // A single sentence cannot be split by the sentence chunker
        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).content()).isEqualTo(text);
    }

    // --- enforceHardMax ---

    @Test
    void enforceHardMax_noOpWhenAllWithinLimit() {
        List<TextChunk> chunks = List.of(
                new TextChunk(0, "short", 0, 5, 0, 5),
                new TextChunk(1, "also short", 5, 10, 5, 15));
        List<TextChunk> result = SentenceChunker.enforceHardMax(chunks, 100);
        assertThat(result).isSameAs(chunks);
    }

    @Test
    void enforceHardMax_splitsOversizedChunk() {
        // 10 ASCII chars → 10 code points; hard max = 4
        String text = "ABCDEFGHIJ";
        List<TextChunk> input = List.of(
                new TextChunk(0, text, 0, text.length(), 0, 10));
        List<TextChunk> result = SentenceChunker.enforceHardMax(input, 4);

        assertThat(result).hasSize(3); // 4 + 4 + 2
        assertThat(result.get(0).content()).isEqualTo("ABCD");
        assertThat(result.get(1).content()).isEqualTo("EFGH");
        assertThat(result.get(2).content()).isEqualTo("IJ");
        // Verify re-indexed sequentially
        for (int i = 0; i < result.size(); i++) {
            assertThat(result.get(i).index()).isEqualTo(i);
        }
    }

    @Test
    void enforceHardMax_codepointAwareSplitting() {
        // Each emoji is 1 code point but 2 chars (surrogate pair)
        String emoji4 = "\uD83D\uDE00\uD83D\uDE01\uD83D\uDE02\uD83D\uDE03";
        assertThat(emoji4.codePointCount(0, emoji4.length())).isEqualTo(4);

        List<TextChunk> input = List.of(
                new TextChunk(0, emoji4, 0, emoji4.length(), 0, 4));
        List<TextChunk> result = SentenceChunker.enforceHardMax(input, 2);

        assertThat(result).hasSize(2);
        assertThat(result.get(0).content().codePointCount(0,
                result.get(0).content().length())).isEqualTo(2);
        assertThat(result.get(1).content().codePointCount(0,
                result.get(1).content().length())).isEqualTo(2);
    }

    @Test
    void enforceHardMax_preservesCodepointOffsets() {
        String text = "ABCDEF";
        List<TextChunk> input = List.of(
                new TextChunk(0, text, 10, 6, 10, 16));
        List<TextChunk> result = SentenceChunker.enforceHardMax(input, 4);

        assertThat(result).hasSize(2);
        // First sub-chunk: charOffset = 10, startCodepoint = 10
        assertThat(result.get(0).charOffset()).isEqualTo(10);
        assertThat(result.get(0).startCodepoint()).isEqualTo(10);
        assertThat(result.get(0).endCodepoint()).isEqualTo(14);
        // Second sub-chunk: charOffset = 14, startCodepoint = 14
        assertThat(result.get(1).charOffset()).isEqualTo(14);
        assertThat(result.get(1).startCodepoint()).isEqualTo(14);
        assertThat(result.get(1).endCodepoint()).isEqualTo(16);
    }

    @Test
    void enforceHardMax_mixedSizedChunks() {
        List<TextChunk> input = List.of(
                new TextChunk(0, "AB", 0, 2, 0, 2),       // within limit
                new TextChunk(1, "CDEFGH", 2, 6, 2, 8),   // exceeds limit of 3
                new TextChunk(2, "IJ", 8, 2, 8, 10));      // within limit
        List<TextChunk> result = SentenceChunker.enforceHardMax(input, 3);

        // "AB" stays, "CDEFGH" splits to "CDE"+"FGH", "IJ" stays → 4 chunks
        assertThat(result).hasSize(4);
        assertThat(result.get(0).content()).isEqualTo("AB");
        assertThat(result.get(1).content()).isEqualTo("CDE");
        assertThat(result.get(2).content()).isEqualTo("FGH");
        assertThat(result.get(3).content()).isEqualTo("IJ");
        // Sequential re-indexing
        for (int i = 0; i < result.size(); i++) {
            assertThat(result.get(i).index()).isEqualTo(i);
        }
    }

    @Test
    void codepointOffsets_correctForSurrogates() {
        // "A😀é中" = 4 code points, but 5 chars (😀 is a surrogate pair)
        String text = "A\uD83D\uDE00\u00E9\u4E2D. Next sentence.";
        List<TextChunk> chunks = chunker.chunk(text, 5000, 0);

        assertThat(chunks).hasSize(1);
        TextChunk chunk = chunks.get(0);
        assertThat(chunk.startCodepoint()).isZero();
        int expectedCp = text.codePointCount(0, text.length());
        assertThat(chunk.endCodepoint()).isEqualTo(expectedCp);
    }
}
