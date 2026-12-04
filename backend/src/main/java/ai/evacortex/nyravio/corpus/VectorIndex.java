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
 * Abstraction for vector similarity search and index lifecycle.
 *
 * <p>Two implementations exist:
 * <ul>
 *   <li>{@code PgvectorVectorIndex} — delegates to pgvector native SQL
 *       for PostgreSQL deployments. Lifecycle methods are no-ops because
 *       the HNSW index on the embedding column is updated automatically.
 *   <li>{@code EmbeddedVectorIndex} — in-process ANN search using JVector
 *       for embedded (H2) mode. Maintains an in-memory graph index rebuilt
 *       from the database at startup.
 * </ul>
 *
 * <p>The active implementation is selected at startup based on the
 * database type (see {@code VectorIndexConfiguration}).
 */
public interface VectorIndex {

    /**
     * Search for document chunks similar to the query vector.
     *
     * @param tenantId   the tenant
     * @param corpusIds  corpus IDs to search within
     * @param queryVector the encoded query embedding
     * @param maxResults maximum results to return
     * @return ranked results with similarity scores; empty if unavailable
     */
    List<VectorSearchResult> findSimilar(String tenantId, List<String> corpusIds,
                                         float[] queryVector, int maxResults);

    /**
     * Search for document chunks similar to the query vector, restricting
     * the dense branch to chunks whose embedding space key matches.
     *
     * @param embeddingSpaceKey if non-null, only chunks with this key are
     *                          considered; null means no filtering (all chunks)
     */
    default List<VectorSearchResult> findSimilar(String tenantId, List<String> corpusIds,
                                                  float[] queryVector, int maxResults,
                                                  String embeddingSpaceKey) {
        return findSimilar(tenantId, corpusIds, queryVector, maxResults);
    }

    /**
     * Called after document chunks (with embeddings) are persisted to the
     * database. Implementations that maintain a separate index structure
     * should update it here.
     *
     * @param chunks the newly persisted chunks (may include chunks without
     *               embeddings — implementations should skip those)
     */
    void afterChunksStored(List<DocumentChunk> chunks);

    /**
     * Called when all chunks for a corpus are deleted from the database.
     *
     * @param corpusId the corpus whose chunks were removed
     */
    void afterCorpusChunksDeleted(String corpusId);

    /**
     * Called when all chunks for a file are deleted from the database
     * (e.g. during re-ingestion).
     *
     * @param fileId the file whose chunks were removed
     */
    void afterFileChunksDeleted(String fileId);
}
