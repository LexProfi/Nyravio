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

import ai.evacortex.nyravio.embedding.VectorSerializer;
import java.util.ArrayList;
import java.util.List;

/**
 * {@link VectorIndex} implementation backed by pgvector on PostgreSQL.
 *
 * <p>Delegates similarity search to the native SQL query in
 * {@link DocumentChunkRepository#findSimilarChunks}. Lifecycle methods
 * are no-ops because pgvector's HNSW index is maintained automatically
 * when the embedding column is populated.
 */
class PgvectorVectorIndex implements VectorIndex {

    private final DocumentChunkRepository documentChunkRepository;

    PgvectorVectorIndex(DocumentChunkRepository documentChunkRepository) {
        this.documentChunkRepository = documentChunkRepository;
    }

    @Override
    public List<VectorSearchResult> findSimilar(String tenantId, List<String> corpusIds,
                                                 float[] queryVector, int maxResults) {
        return findSimilar(tenantId, corpusIds, queryVector, maxResults, null);
    }

    @Override
    public List<VectorSearchResult> findSimilar(String tenantId, List<String> corpusIds,
                                                 float[] queryVector, int maxResults,
                                                 String embeddingSpaceKey) {
        String queryVectorStr = VectorSerializer.serialize(queryVector);
        List<Object[]> rows = documentChunkRepository.findSimilarChunks(
                tenantId, corpusIds, queryVectorStr, maxResults, embeddingSpaceKey);
        return mapResults(rows);
    }

    @Override
    public void afterChunksStored(List<DocumentChunk> chunks) {
        // No-op: pgvector HNSW index auto-updates when embedding column is set.
    }

    @Override
    public void afterCorpusChunksDeleted(String corpusId) {
        // No-op: HNSW entries removed with the rows by CASCADE/DELETE.
    }

    @Override
    public void afterFileChunksDeleted(String fileId) {
        // No-op: HNSW entries removed with the rows by CASCADE/DELETE.
    }

    private List<VectorSearchResult> mapResults(List<Object[]> rows) {
        List<VectorSearchResult> results = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            double similarity = row[11] instanceof Number n ? n.doubleValue() : 0.0;
            results.add(new VectorSearchResult(
                    (String) row[0],  // id (chunkId)
                    (String) row[2],  // file_id
                    (String) row[3],  // corpus_id
                    row[5] instanceof Number n ? n.intValue() : 0,  // chunk_index
                    (String) row[6],  // text_content
                    similarity));
        }
        return results;
    }
}
