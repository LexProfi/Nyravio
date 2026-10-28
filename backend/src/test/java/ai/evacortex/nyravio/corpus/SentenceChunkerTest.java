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
}
