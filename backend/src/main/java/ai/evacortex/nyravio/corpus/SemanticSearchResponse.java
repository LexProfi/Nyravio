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
 * Response DTO for semantic search within a single corpus.
 */
public record SemanticSearchResponse(
        List<Hit> hits,
        int total,
        String query
) {

    /**
     * A single search hit representing a matching document chunk.
     *
     * <p>{@code similarity} is nullable: absent for lexical-only hits.
     */
    public record Hit(
            String chunkId,
            String fileId,
            String corpusId,
            int chunkIndex,
            String textContent,
            Double similarity,
            String fileName,
            Integer lexicalRank,
            Double fusionScore
    ) {

        /** Backward-compatible constructor for dense-only results. */
        public Hit(String chunkId, String fileId, String corpusId,
                   int chunkIndex, String textContent, double similarity,
                   String fileName) {
            this(chunkId, fileId, corpusId, chunkIndex, textContent, similarity,
                    fileName, null, null);
        }
    }
}
