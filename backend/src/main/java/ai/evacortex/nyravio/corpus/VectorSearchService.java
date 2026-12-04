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
import ai.evacortex.nyravio.upload.FileUpload;
import ai.evacortex.nyravio.upload.FileUploadRepository;
import ai.evacortex.nyravio.project.ProjectAccessPolicy;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Orchestrates vector similarity search across document corpora.
 *
 * <p>Encodes the query text via the embedding adapter, assembles the
 * set of accessible corpus IDs based on scope rules, and delegates
 * similarity search to the active {@link VectorIndex} implementation
 * (pgvector on PostgreSQL, JVector in embedded mode).
 *
 * <p>Authorization universe resolution uses unpaginated queries to
 * guarantee completeness — no authorized corpus is silently excluded.
 */
@Service
public class VectorSearchService {

    private static final Logger log = LoggerFactory.getLogger(VectorSearchService.class);

    static final int MAX_RESULTS_CAP = 50;

    private static final ExecutorService SEARCH_EXECUTOR =
            Executors.newVirtualThreadPerTaskExecutor();

    /** Exposed for orderly shutdown via {@code StaticExecutorShutdownHook}. */
    public static ExecutorService staticExecutor() { return SEARCH_EXECUTOR; }

    // Limits real in-flight retrieval even if providers disregard interruption.
    private static final Semaphore SEARCH_PERMITS = new Semaphore(64);

    private final EmbeddingAdapterResolver embeddingAdapterResolver;
    private final VectorIndex vectorIndex;
    private final CorpusRepository corpusRepository;
    private final CorpusBindingRepository corpusBindingRepository;
    private final ProjectAccessPolicy projectAccessPolicy;
    private final CorpusAccessPolicy corpusAccessPolicy;
    private final FileUploadRepository fileUploadRepository;
    private final KnowledgeRetrievalProperties retrievalProperties;

    public VectorSearchService(EmbeddingAdapterResolver embeddingAdapterResolver,
                               VectorIndex vectorIndex,
                               CorpusRepository corpusRepository,
                               CorpusBindingRepository corpusBindingRepository,
                               ProjectAccessPolicy projectAccessPolicy,
                               CorpusAccessPolicy corpusAccessPolicy,
                               FileUploadRepository fileUploadRepository,
                               KnowledgeRetrievalProperties retrievalProperties) {
        this.embeddingAdapterResolver = embeddingAdapterResolver;
        this.vectorIndex = vectorIndex;
        this.corpusRepository = corpusRepository;
        this.corpusBindingRepository = corpusBindingRepository;
        this.projectAccessPolicy = projectAccessPolicy;
        this.corpusAccessPolicy = corpusAccessPolicy;
        this.fileUploadRepository = fileUploadRepository;
        this.retrievalProperties = retrievalProperties;
    }

    /**
     * @return true if vector search is available for the given tenant
     */
    public boolean isAvailable(String tenantId) {
        return embeddingAdapterResolver.resolve(tenantId).isPresent();
    }

    /**
     * Search for chunks similar to the query text (global scope).
     */
    public List<VectorSearchResult> search(String tenantId, String userId,
                                           String query, String corpusId,
                                           int maxResults) {
        return search(tenantId, userId, null, query, corpusId, maxResults);
    }

    /**
     * Search for chunks similar to the query text with scope awareness.
     */
    public List<VectorSearchResult> search(String tenantId, String userId,
                                           String projectId, String query,
                                           String corpusId, int maxResults) {
        return searchWithMeta(tenantId, userId, projectId, query, corpusId, maxResults)
                .results();
    }

    public VectorSearchResponse searchWithMeta(String tenantId, String userId,
                                                String projectId, String query,
                                                String corpusId, int maxResults) {
        VectorSearchResponse empty = new VectorSearchResponse(
                List.of(), false, true, 0);
        if (projectId != null && !projectAccessPolicy.canAccess(tenantId, userId, projectId)) {
            return empty;
        }
        Optional<EmbeddingAdapter> adapterOpt = embeddingAdapterResolver.resolve(tenantId);
        if (adapterOpt.isEmpty()) {
            log.debug("Vector search unavailable — embedding adapter not configured");
            return empty;
        }

        List<String> corpusIds;
        if (corpusId != null && !corpusId.isBlank()) {
            Corpus corpus = corpusRepository.findByIdAndTenantId(corpusId, tenantId)
                    .orElse(null);
            if (corpus == null || !corpus.isEnabled()
                    || !corpusAccessPolicy.canSearchInScope(corpus, userId, projectId)) {
                return empty;
            }
            corpusIds = List.of(corpusId);
        } else {
            corpusIds = resolveAccessibleCorpusIds(tenantId, userId, projectId);
        }

        if (corpusIds.isEmpty()) {
            return empty;
        }

        return executeVectorSearch(tenantId, corpusIds, query, maxResults, adapterOpt.get());
    }

    /**
     * Search with pre-resolved corpus IDs — avoids redundant authorization
     * resolution when the caller has already determined the corpus universe.
     */
    public VectorSearchResponse searchWithCorpusIds(String tenantId,
                                                     List<String> corpusIds,
                                                     String query, int maxResults) {
        VectorSearchResponse empty = new VectorSearchResponse(
                List.of(), false, true, 0);
        if (corpusIds.isEmpty()) {
            return empty;
        }
        Optional<EmbeddingAdapter> adapterOpt = embeddingAdapterResolver.resolve(tenantId);
        if (adapterOpt.isEmpty()) {
            return empty;
        }
        return executeVectorSearch(tenantId, corpusIds, query, maxResults, adapterOpt.get());
    }

    private VectorSearchResponse executeVectorSearch(String tenantId,
                                                      List<String> corpusIds,
                                                      String query, int maxResults,
                                                      EmbeddingAdapter adapter) {
        VectorSearchResponse empty = new VectorSearchResponse(
                List.of(), false, true, 0);

        int effectiveMax = Math.min(Math.max(1, maxResults), MAX_RESULTS_CAP);
        double minRelevance = retrievalProperties.minRelevance();
        int timeoutSeconds = retrievalProperties.timeoutSeconds();

        // Fetch one extra to detect truncation
        int querySize = effectiveMax + 1;

        Future<List<VectorSearchResult>> pending = SEARCH_EXECUTOR.submit(() -> {
            if (!SEARCH_PERMITS.tryAcquire()) {
                log.warn("Vector retrieval capacity exhausted (tenant={})", tenantId);
                throw new CapacityExhaustedException();
            }
            try {
                float[] queryVector = adapter.encode(query);
                int expected = adapter.dimensions();
                if (queryVector.length != expected) {
                    log.warn("Query vector dimension mismatch: expected={}, actual={}, tenant={}",
                            expected, queryVector.length, tenantId);
                    return List.of();
                }
                String spaceKey = adapter.compatibilityKey();
                return vectorIndex.findSimilar(tenantId, corpusIds, queryVector,
                        querySize, spaceKey);
            } finally {
                SEARCH_PERMITS.release();
            }
        });
        try {
            List<VectorSearchResult> rawResults = pending.get(timeoutSeconds, TimeUnit.SECONDS);
            boolean truncated = rawResults.size() > effectiveMax;
            List<VectorSearchResult> capped = truncated
                    ? rawResults.subList(0, effectiveMax) : rawResults;
            List<VectorSearchResult> filtered = capped.stream()
                    .filter(r -> r.similarity() != null && r.similarity() >= minRelevance)
                    .toList();

            return new VectorSearchResponse(
                    enrichWithNames(tenantId, filtered), truncated, true, effectiveMax,
                    VectorSearchResponse.SearchStatus.SUCCESS);
        } catch (TimeoutException e) {
            pending.cancel(true);
            log.warn("Vector search timed out after {}s for tenant={}",
                    timeoutSeconds, tenantId);
            return new VectorSearchResponse(
                    List.of(), false, true, 0, VectorSearchResponse.SearchStatus.TIMEOUT);
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            return new VectorSearchResponse(
                    List.of(), false, true, 0, VectorSearchResponse.SearchStatus.ERROR);
        } catch (java.util.concurrent.ExecutionException e) {
            pending.cancel(true);
            if (e.getCause() instanceof CapacityExhaustedException) {
                return new VectorSearchResponse(
                        List.of(), false, true, 0,
                        VectorSearchResponse.SearchStatus.CAPACITY_EXHAUSTED);
            }
            log.warn("Vector search failed: {}", e.getMessage());
            return new VectorSearchResponse(
                    List.of(), false, true, 0, VectorSearchResponse.SearchStatus.ERROR);
        } catch (Exception e) {
            pending.cancel(true);
            log.warn("Vector search failed: {}", e.getMessage());
            return new VectorSearchResponse(
                    List.of(), false, true, 0, VectorSearchResponse.SearchStatus.ERROR);
        }
    }

    private static final class CapacityExhaustedException extends RuntimeException {
        CapacityExhaustedException() { super("Search capacity exhausted"); }
    }

    private List<VectorSearchResult> enrichWithNames(String tenantId,
                                                      List<VectorSearchResult> results) {
        if (results.isEmpty()) {
            return results;
        }

        Set<String> corpusIds = results.stream()
                .map(VectorSearchResult::corpusId).collect(Collectors.toSet());
        Set<String> fileIds = results.stream()
                .map(VectorSearchResult::fileId).collect(Collectors.toSet());

        Map<String, String> corpusNames = corpusRepository
                .findAllByIdInAndTenantId(corpusIds, tenantId).stream()
                .collect(Collectors.toMap(Corpus::getId, Corpus::getName,
                        (a, b) -> a));
        Map<String, String> fileNames = fileUploadRepository
                .findAllByIdInAndTenantId(fileIds, tenantId).stream()
                .collect(Collectors.toMap(FileUpload::getId,
                        FileUpload::getOriginalFilename, (a, b) -> a));

        return results.stream()
                .map(r -> new VectorSearchResult(
                        r.chunkId(), r.fileId(), r.corpusId(), r.chunkIndex(),
                        r.textContent(), r.similarity(),
                        corpusNames.getOrDefault(r.corpusId(), r.corpusId()),
                        fileNames.getOrDefault(r.fileId(), r.fileId())))
                .toList();
    }

    /**
     * Resolve the complete authorization universe — all corpora the user
     * is authorized to search in the given scope. Uses unpaginated queries
     * to guarantee no authorized corpus is silently excluded.
     *
     * <p>Global scope (projectId=null):
     * tenant-shared (enabled) + user-private (enabled).
     *
     * <p>Project scope (projectId non-null):
     * tenant-shared (enabled) + project-private (enabled) +
     * cross-scope bindings (enabled).
     * User-private corpora are explicitly excluded in project context.
     */
    @Transactional(readOnly = true)
    public List<Corpus> resolveAccessibleCorpora(String tenantId, String userId,
                                                  String projectId) {
        if (projectId != null && !projectAccessPolicy.canAccess(tenantId, userId, projectId)) {
            return List.of();
        }
        Set<String> ids = new LinkedHashSet<>();
        List<Corpus> corpora = new ArrayList<>();

        // Tenant-shared corpora (enabled) — always included
        for (Corpus c : corpusRepository.findAllByTenantIdAndScopeAndEnabledTrue(
                tenantId, CorpusScope.TENANT_SHARED)) {
            if (ids.add(c.getId())) corpora.add(c);
        }

        if (projectId != null) {
            // Project scope: project-private, EXCLUDE user-private
            for (Corpus c : corpusRepository.findAllByTenantIdAndProjectIdAndScopeAndEnabledTrue(
                    tenantId, projectId, CorpusScope.PROJECT_PRIVATE)) {
                if (ids.add(c.getId())) corpora.add(c);
            }

            // Cross-scope bindings: batch-load to avoid N+1
            List<CorpusBinding> bindings = corpusBindingRepository.findAllByProjectIdAndTenantId(
                    projectId, tenantId);
            List<String> bindingCorpusIds = bindings.stream()
                    .map(CorpusBinding::getCorpusId)
                    .filter(cid -> !ids.contains(cid))
                    .distinct()
                    .toList();
            if (!bindingCorpusIds.isEmpty()) {
                Map<String, Corpus> bindingCorpora = corpusRepository
                        .findAllById(bindingCorpusIds).stream()
                        .filter(c -> c.getTenantId().equals(tenantId))
                        .collect(Collectors.toMap(Corpus::getId, c -> c, (a, b) -> a));
                Map<String, String> creatorByCorpusId = bindings.stream()
                        .collect(Collectors.toMap(CorpusBinding::getCorpusId,
                                CorpusBinding::getCreatedBy, (a, b) -> a));
                for (Corpus c : bindingCorpora.values()) {
                    if (!c.isEnabled() || ids.contains(c.getId())) continue;
                    String creator = creatorByCorpusId.get(c.getId());
                    boolean allowed = switch (c.getScope()) {
                        case TENANT_SHARED -> true;
                        case USER_PRIVATE -> creator != null && creator.equals(c.getOwnerId());
                        case PROJECT_PRIVATE -> creator != null && projectAccessPolicy.canAccess(
                                tenantId, creator, c.getProjectId());
                    };
                    if (allowed) {
                        ids.add(c.getId());
                        corpora.add(c);
                    }
                }
            }
        } else if (userId != null) {
            // Global scope: user-private
            for (Corpus c : corpusRepository.findAllByTenantIdAndOwnerIdAndScopeAndEnabledTrue(
                    tenantId, userId, CorpusScope.USER_PRIVATE)) {
                if (ids.add(c.getId())) corpora.add(c);
            }
        }

        return corpora;
    }

    List<String> resolveAccessibleCorpusIds(String tenantId, String userId,
                                            String projectId) {
        return resolveAccessibleCorpora(tenantId, userId, projectId).stream()
                .map(Corpus::getId)
                .toList();
    }

}
