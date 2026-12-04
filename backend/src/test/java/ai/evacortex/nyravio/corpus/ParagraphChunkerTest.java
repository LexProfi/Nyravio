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

class ParagraphChunkerTest {

    private final Chunker chunker = ParagraphChunker.INSTANCE;

    @Test
    void emptyText_returnsNoChunks() {
        assertThat(chunker.chunk("", 1500, 0)).isEmpty();
    }

    @Test
    void whitespaceOnly_returnsNoChunks() {
        assertThat(chunker.chunk("   \n\n  ", 1500, 0)).isEmpty();
    }

    @Test
    void singleParagraph_singleChunk() {
        String text = "This is a single paragraph with multiple sentences. "
                + "It should remain as one chunk. Nothing special here.";
        List<TextChunk> chunks = chunker.chunk(text, 1500, 0);

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).content()).isEqualTo(text);
        assertThat(chunks.get(0).index()).isZero();
    }

    @Test
    void twoParagraphs_twoChunks() {
        String text = "First paragraph content.\n\nSecond paragraph content.";
        List<TextChunk> chunks = chunker.chunk(text, 1500, 0);

        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0).content()).isEqualTo("First paragraph content.");
        assertThat(chunks.get(1).content()).isEqualTo("Second paragraph content.");
    }

    @Test
    void paragraphsWithMultipleNewlines() {
        String text = "First paragraph.\n\n\nSecond paragraph.\n\n\n\nThird paragraph.";
        List<TextChunk> chunks = chunker.chunk(text, 1500, 0);

        assertThat(chunks).hasSize(3);
        assertThat(chunks.get(0).content()).isEqualTo("First paragraph.");
        assertThat(chunks.get(1).content()).isEqualTo("Second paragraph.");
        assertThat(chunks.get(2).content()).isEqualTo("Third paragraph.");
    }

    @Test
    void oversizedParagraph_subSplitAtSentenceBoundaries() {
        String text = "Sentence one. Sentence two. Sentence three. Sentence four. "
                + "Sentence five. Sentence six. Sentence seven.";
        // Target size that forces sub-splitting
        List<TextChunk> chunks = chunker.chunk(text, 40, 0);

        assertThat(chunks).hasSizeGreaterThan(1);
        // All content preserved
        StringBuilder reconstructed = new StringBuilder();
        for (TextChunk chunk : chunks) {
            reconstructed.append(chunk.content());
        }
        assertThat(reconstructed.toString()).isEqualTo(text);
    }

    @Test
    void mixedParagraphs_smallAndLarge() {
        String text = "Short para.\n\n"
                + "This is a longer paragraph that exceeds the target chunk size. "
                + "It has many sentences. It needs to be sub-split. "
                + "This is the fourth sentence. And a fifth one.\n\n"
                + "Another short paragraph.";

        List<TextChunk> chunks = chunker.chunk(text, 60, 0);

        assertThat(chunks).hasSizeGreaterThan(2);
        assertThat(chunks.get(0).content()).isEqualTo("Short para.");
    }

    @Test
    void chunkIndicesAreSequential() {
        String text = "Para 1.\n\nPara 2.\n\nPara 3.\n\nPara 4.";
        List<TextChunk> chunks = chunker.chunk(text, 1500, 0);

        for (int i = 0; i < chunks.size(); i++) {
            assertThat(chunks.get(i).index()).isEqualTo(i);
        }
    }

    @Test
    void charOffsetsAreCorrect() {
        String text = "First paragraph.\n\nSecond paragraph.\n\nThird paragraph.";
        List<TextChunk> chunks = chunker.chunk(text, 1500, 0);

        for (TextChunk chunk : chunks) {
            String actual = text.substring(chunk.charOffset(),
                    chunk.charOffset() + chunk.charLength());
            assertThat(actual).isEqualTo(chunk.content());
        }
    }

    @Test
    void indentBasedParagraphBreak() {
        String text = "First paragraph.\n    Indented second paragraph.";
        List<TextChunk> chunks = chunker.chunk(text, 1500, 0);

        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0).content()).isEqualTo("First paragraph.");
        assertThat(chunks.get(1).content()).startsWith("Indented");
    }

    @Test
    void overlapParameter_ignored() {
        String text = "Para 1.\n\nPara 2.\n\nPara 3.";
        List<TextChunk> with = chunker.chunk(text, 1500, 200);
        List<TextChunk> without = chunker.chunk(text, 1500, 0);

        assertThat(with).hasSameSizeAs(without);
    }

    @Test
    void codepointOffsets_correctForParagraphs() {
        String text = "First paragraph.\n\nSecond paragraph.\n\nThird paragraph.";
        List<TextChunk> chunks = chunker.chunk(text, 1500, 0);

        assertThat(chunks).hasSize(3);
        for (TextChunk chunk : chunks) {
            int expectedStartCp = text.codePointCount(0, chunk.charOffset());
            assertThat(chunk.startCodepoint()).isEqualTo(expectedStartCp);
            int expectedEndCp = expectedStartCp
                    + chunk.content().codePointCount(0, chunk.content().length());
            assertThat(chunk.endCodepoint()).isEqualTo(expectedEndCp);
        }
    }

    @Test
    void codepointOffsets_correctForSubSplitParagraph() {
        // Oversized paragraph forces sub-splitting; offsets must be relative
        // to the full document, not the paragraph substring.
        String text = "Short.\n\nSentence one. Sentence two. Sentence three. "
                + "Sentence four. Sentence five.";
        List<TextChunk> chunks = chunker.chunk(text, 40, 0);

        assertThat(chunks).hasSizeGreaterThan(2);
        for (TextChunk chunk : chunks) {
            int expectedStartCp = text.codePointCount(0, chunk.charOffset());
            assertThat(chunk.startCodepoint()).isEqualTo(expectedStartCp);
            int expectedEndCp = expectedStartCp
                    + chunk.content().codePointCount(0, chunk.content().length());
            assertThat(chunk.endCodepoint()).isEqualTo(expectedEndCp);
        }
    }
}
