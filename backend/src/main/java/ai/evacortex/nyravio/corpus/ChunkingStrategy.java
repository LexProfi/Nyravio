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
 * Text chunking strategies for the document ingestion pipeline.
 *
 * <p>The strategy controls how extracted document text is divided into
 * segments for independent vector encoding.
 */
public enum ChunkingStrategy {

    /**
     * Split at sentence boundaries, grouping consecutive sentences until
     * adding the next sentence would exceed the target chunk size.
     */
    SENTENCES,

    /**
     * Split at paragraph boundaries (double newlines or newline + indent).
     * Paragraphs exceeding the chunk size are sub-split at sentence boundaries.
     */
    PARAGRAPHS,

    /**
     * Split into fixed-size character windows with configurable overlap.
     * Window boundaries are aligned to word boundaries where possible.
     */
    FIXED_WINDOW
}
