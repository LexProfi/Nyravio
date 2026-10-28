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
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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
     * Search for chunks similar to the query text (global scope).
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
        return search(tenantId, userId, null, query, corpusId, maxResults);
    }

    /**
     * Search for chunks similar to the query text with scope awareness.
     *
     * <p>When {@code projectId} is non-null, project scope rules apply
     * (spec §7.2): tenant-shared + project-private, user-private excluded.
     * When {@code projectId} is null, global scope (spec §7.1):
     * tenant-shared + user-private.
     *
     * @param tenantId    the tenant
     * @param userId      the requesting user (for scope filtering)
     * @param projectId   optional project context (changes scope rules)
     * @param query       the natural language query
     * @param corpusId    optional — restrict to a single corpus
     * @param maxResults  maximum number of results (capped at 50)
     * @return ranked search results, or empty if embedding is not configured
     */
    @Transactional(readOnly = true)
    public List<VectorSearchResult> search(String tenantId, String userId,
                                           String projectId, String query,
                                           String corpusId, int maxResults) {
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
            corpusIds = resolveAccessibleCorpusIds(tenantId, userId, projectId);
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
     * Resolve corpus IDs accessible to the user based on scope rules.
     *
     * <p>Global scope (spec §7.1, projectId=null):
     * tenant-shared (enabled) + user-private (enabled).
     *
     * <p>Project scope (spec §7.2, projectId non-null):
     * tenant-shared (enabled) + project-private (enabled).
     * User-private corpora are explicitly excluded in project context.
     */
    List<String> resolveAccessibleCorpusIds(String tenantId, String userId,
                                            String projectId) {
        Set<String> ids = new LinkedHashSet<>();

        // Tenant-shared corpora (enabled) — always included
        corpusRepository.findAllByTenantIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                tenantId, CorpusScope.TENANT_SHARED, PageRequest.of(0, 500))
                .forEach(c -> ids.add(c.getId()));

        if (projectId != null) {
            // Project scope (§7.2): project-private, EXCLUDE user-private
            corpusRepository.findAllByTenantIdAndProjectIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                    tenantId, projectId, CorpusScope.PROJECT_PRIVATE, PageRequest.of(0, 500))
                    .forEach(c -> ids.add(c.getId()));
        } else {
            // Global scope (§7.1): user-private
            if (userId != null) {
                corpusRepository.findAllByTenantIdAndOwnerIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                        tenantId, userId, CorpusScope.USER_PRIVATE, PageRequest.of(0, 500))
                        .forEach(c -> ids.add(c.getId()));
            }
        }

        return new ArrayList<>(ids);
    }

    /**
     * Resolve the corpora accessible to the user in the given scope.
     * Returns full Corpus entities (needed for attribution and
     * knowledge-sources instruction).
     */
    @Transactional(readOnly = true)
    public List<Corpus> resolveAccessibleCorpora(String tenantId, String userId,
                                                  String projectId) {
        List<Corpus> corpora = new ArrayList<>();

        corpusRepository.findAllByTenantIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                tenantId, CorpusScope.TENANT_SHARED, PageRequest.of(0, 500))
                .forEach(corpora::add);

        if (projectId != null) {
            corpusRepository.findAllByTenantIdAndProjectIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                    tenantId, projectId, CorpusScope.PROJECT_PRIVATE, PageRequest.of(0, 500))
                    .forEach(corpora::add);
        } else if (userId != null) {
            corpusRepository.findAllByTenantIdAndOwnerIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                    tenantId, userId, CorpusScope.USER_PRIVATE, PageRequest.of(0, 500))
                    .forEach(corpora::add);
        }

        return corpora;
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
