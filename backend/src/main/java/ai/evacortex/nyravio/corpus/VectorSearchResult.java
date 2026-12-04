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
 * A single result from a vector similarity search against document chunks.
 *
 * <p>{@code similarity} is nullable: absent for lexical-only hits (future hybrid mode).
 * Additional score fields support hybrid fusion and reranking pipelines.
 */
public record VectorSearchResult(
        String chunkId,
        String fileId,
        String corpusId,
        int chunkIndex,
        String textContent,
        Double similarity,
        String corpusName,
        String fileName,
        Integer lexicalRank,
        Double fusionScore,
        Double rerankerScore
) {

    /** Dense-only result without enrichment names. */
    public VectorSearchResult(String chunkId, String fileId, String corpusId,
                               int chunkIndex, String textContent, double similarity) {
        this(chunkId, fileId, corpusId, chunkIndex, textContent, similarity,
                null, null, null, null, null);
    }

    /** Dense-only result with corpus/file names. */
    public VectorSearchResult(String chunkId, String fileId, String corpusId,
                               int chunkIndex, String textContent, Double similarity,
                               String corpusName, String fileName) {
        this(chunkId, fileId, corpusId, chunkIndex, textContent, similarity,
                corpusName, fileName, null, null, null);
    }
}
