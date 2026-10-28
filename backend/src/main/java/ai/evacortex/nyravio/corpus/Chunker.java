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

import java.util.List;

/**
 * Strategy interface for splitting extracted document text into chunks
 * suitable for vector encoding.
 *
 * <p>Implementations must be stateless and thread-safe.
 */
interface Chunker {

    /**
     * Splits the given text into chunks.
     *
     * <p>Empty or whitespace-only chunks are excluded from the result.
     * The returned chunks carry zero-based indices and character offsets
     * relative to the original text.
     *
     * @param text       the full extracted text (never null)
     * @param targetSize target chunk size in characters (approximate)
     * @param overlap    overlap between consecutive windows (fixed-window only;
     *                   ignored by sentence/paragraph strategies)
     * @return ordered list of non-blank text chunks
     */
    List<TextChunk> chunk(String text, int targetSize, int overlap);
}
