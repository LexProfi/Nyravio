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

import ai.evacortex.nyravio.embedding.EmbeddingAdapter;
import ai.evacortex.nyravio.embedding.EmbeddingAdapterResolver;
import ai.evacortex.nyravio.embedding.VectorSerializer;
import ai.evacortex.nyravio.identity.Role;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Orchestrates vector similarity search across document corpora.
 *
 * <p>Encodes the query text via the embedding adapter, assembles the
 * set of accessible corpus IDs based on scope rules (spec §7), and
 * runs a cosine similarity search against pgvector.
 */
@Service
public class VectorSearchService {

    private static final Logger log = LoggerFactory.getLogger(VectorSearchService.class);

    static final int DEFAULT_MAX_RESULTS = 10;
    static final double DEFAULT_MIN_SIMILARITY = 0.3;

    private final EmbeddingAdapterResolver embeddingAdapterResolver;
    private final DocumentChunkRepository documentChunkRepository;
    private final CorpusRepository corpusRepository;

    public VectorSearchService(EmbeddingAdapterResolver embeddingAdapterResolver,
                               DocumentChunkRepository documentChunkRepository,
                               CorpusRepository corpusRepository) {
        this.embeddingAdapterResolver = embeddingAdapterResolver;
        this.documentChunkRepository = documentChunkRepository;
        this.corpusRepository = corpusRepository;
    }

    /**
     * @return true if vector search is available for the given tenant
     */
    public boolean isAvailable(String tenantId) {
        return embeddingAdapterResolver.resolve(tenantId).isPresent();
    }

    /**
     * Search for chunks similar to the query text.
     *
     * @param tenantId    the tenant
     * @param userId      the requesting user (for scope filtering)
     * @param query       the natural language query
     * @param corpusId    optional — restrict to a single corpus
     * @param maxResults  maximum number of results (capped at 50)
     * @return ranked search results, or empty if embedding is not configured
     */
    @Transactional(readOnly = true)
    public List<VectorSearchResult> search(String tenantId, String userId,
                                           String query, String corpusId,
                                           int maxResults) {
        Optional<EmbeddingAdapter> adapterOpt = embeddingAdapterResolver.resolve(tenantId);
        if (adapterOpt.isEmpty()) {
            log.debug("Vector search unavailable — embedding adapter not configured");
            return List.of();
        }

        // Encode the query
        float[] queryVector;
        try {
            queryVector = adapterOpt.get().encode(query);
        } catch (Exception e) {
            log.warn("Failed to encode search query: {}", e.getMessage());
            return List.of();
        }

        // Assemble accessible corpus IDs
        List<String> corpusIds;
        if (corpusId != null && !corpusId.isBlank()) {
            // Single-corpus search — verify access
            Corpus corpus = corpusRepository.findByIdAndTenantId(corpusId, tenantId)
                    .orElse(null);
            if (corpus == null || !corpus.isEnabled()) {
                return List.of();
            }
            corpusIds = List.of(corpusId);
        } else {
            corpusIds = resolveAccessibleCorpusIds(tenantId, userId);
        }

        if (corpusIds.isEmpty()) {
            return List.of();
        }

        int effectiveMax = Math.min(Math.max(1, maxResults), 50);
        String queryVectorStr = VectorSerializer.serialize(queryVector);

        List<Object[]> rows = documentChunkRepository.findSimilarChunks(
                tenantId, corpusIds, queryVectorStr, effectiveMax);

        return mapResults(rows);
    }

    /**
     * Resolve corpus IDs accessible to the user (spec §7.1 global scope):
     * all tenant-shared (enabled) + user's own user-private corpora.
     */
    private List<String> resolveAccessibleCorpusIds(String tenantId, String userId) {
        List<String> ids = new ArrayList<>();

        // Tenant-shared corpora (enabled only)
        corpusRepository.findAllByTenantIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                tenantId, CorpusScope.TENANT_SHARED, PageRequest.of(0, 500))
                .forEach(c -> ids.add(c.getId()));

        // User-private corpora (enabled only)
        corpusRepository.findAllByTenantIdAndOwnerIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                tenantId, userId, CorpusScope.USER_PRIVATE, PageRequest.of(0, 500))
                .forEach(c -> ids.add(c.getId()));

        return ids;
    }

    private List<VectorSearchResult> mapResults(List<Object[]> rows) {
        List<VectorSearchResult> results = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            double similarity = row[11] instanceof Number n ? n.doubleValue() : 0.0;
            if (similarity < DEFAULT_MIN_SIMILARITY) {
                continue;
            }
            results.add(new VectorSearchResult(
                    (String) row[0],  // id
                    (String) row[2],  // file_id
                    (String) row[3],  // corpus_id
                    row[5] instanceof Number n ? n.intValue() : 0,  // chunk_index
                    (String) row[6],  // text_content
                    similarity));
        }
        return results;
    }
}
