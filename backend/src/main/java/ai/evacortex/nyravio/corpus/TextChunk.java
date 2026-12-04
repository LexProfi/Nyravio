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

/**
 * Intermediate representation of a text chunk produced by a {@link Chunker}.
 *
 * @param index          zero-based chunk index within the document
 * @param content        the chunk text (never blank after filtering)
 * @param charOffset     character offset within the full extracted text
 * @param charLength     character length of this chunk
 * @param startCodepoint code point offset within the full extracted text
 * @param endCodepoint   end code point offset (exclusive)
 */
record TextChunk(int index, String content, int charOffset, int charLength,
                 int startCodepoint, int endCodepoint) {

    TextChunk {
        if (content == null) {
            throw new IllegalArgumentException("Chunk content must not be null");
        }
    }

    /**
     * Backward-compatible constructor without code point offsets.
     * Code point positions default to zero.
     */
    TextChunk(int index, String content, int charOffset, int charLength) {
        this(index, content, charOffset, charLength, 0, 0);
    }
}
