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
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Response DTO for semantic search within a single corpus.
 */
public record SemanticSearchResponse(
        List<Hit> hits,
        int total,
        String query,
        String status,
        String diagnostic
) {

    /**
     * A single search hit representing a matching document chunk.
     */
    public record Hit(
            String chunkId,
            String fileId,
            String corpusId,
            int chunkIndex,
            String textContent,
            Double similarity,
            String fileName,
            @JsonProperty("lexical_rank") Integer lexicalRank,
            @JsonProperty("fusion_score") Double fusionScore
    ) {}
}
