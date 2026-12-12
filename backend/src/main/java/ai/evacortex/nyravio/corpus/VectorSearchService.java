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
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.project.ProjectAccessPolicy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Function;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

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

    // Limits real in-flight retrieval even if providers disregard interruption.
    private static final Semaphore SEARCH_PERMITS = new Semaphore(64);

    private final Executor taskExecutor;
    private final EmbeddingAdapterResolver embeddingAdapterResolver;
    private final VectorIndex vectorIndex;
    private final CorpusRepository corpusRepository;
    private final CorpusBindingRepository corpusBindingRepository;
    private final ProjectAccessPolicy projectAccessPolicy;
    private final CorpusAccessPolicy corpusAccessPolicy;
    private final DocumentChunkRepository documentChunkRepository;
    private final KnowledgeRetrievalProperties retrievalProperties;
    private final TransactionTemplate sourceSnapshot;

    public VectorSearchService(
            @Qualifier("tenantTaskExecutor") Executor taskExecutor,
            EmbeddingAdapterResolver embeddingAdapterResolver,
            VectorIndex vectorIndex,
            CorpusRepository corpusRepository,
            CorpusBindingRepository corpusBindingRepository,
            ProjectAccessPolicy projectAccessPolicy,
            CorpusAccessPolicy corpusAccessPolicy,
            DocumentChunkRepository documentChunkRepository,
            KnowledgeRetrievalProperties retrievalProperties,
            PlatformTransactionManager transactionManager) {
        this.taskExecutor = taskExecutor;
        this.embeddingAdapterResolver = embeddingAdapterResolver;
        this.vectorIndex = vectorIndex;
        this.corpusRepository = corpusRepository;
        this.corpusBindingRepository = corpusBindingRepository;
        this.projectAccessPolicy = projectAccessPolicy;
        this.corpusAccessPolicy = corpusAccessPolicy;
        this.documentChunkRepository = documentChunkRepository;
        this.retrievalProperties = retrievalProperties;
        this.sourceSnapshot = new TransactionTemplate(transactionManager);
        sourceSnapshot.setReadOnly(true);
        sourceSnapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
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
        Set<String> filter = corpusId == null || corpusId.isBlank() ? null : Set.of(corpusId);
        List<String> ids = resolveAccessibleCorpora(tenantId, userId, projectId, filter)
                .stream().map(Corpus::getId).toList();
        return searchInResolvedScope(tenantId, userId, projectId, ids, query, maxResults);
    }

    VectorSearchResponse searchInResolvedScope(String tenantId, String userId, String projectId,
                                               List<String> corpusIds, String query, int maxResults) {
        return searchCandidates(tenantId, corpusIds, query, maxResults,
                ids -> resolveAccessibleCorpora(tenantId, userId, projectId, ids));
    }

    List<VectorSearchResult> searchManagedCorpus(String tenantId, String userId, Role role,
                                                 Corpus corpus, String query, int maxResults) {
        if (!corpus.isEnabled() || !tenantId.equals(corpus.getTenantId())) {
            return List.of();
        }
        return searchCandidates(tenantId, List.of(corpus.getId()), query, maxResults,
                ids -> corpusRepository.findAllByTenantIdAndEnabledTrueAndIdIn(tenantId, ids)
                        .stream().filter(c -> corpusAccessPolicy.canRead(c, userId, role))
                        .toList()).results();
    }

    private VectorSearchResponse searchCandidates(String tenantId, List<String> corpusIds,
                                                  String query, int maxResults,
                                                  Function<Set<String>, List<Corpus>> authorize) {
        if (corpusIds.isEmpty()) {
            return new VectorSearchResponse(List.of(), false, true, 0);
        }
        return embeddingAdapterResolver.resolve(tenantId)
                .map(adapter -> executeVectorSearch(tenantId, corpusIds, query,
                        maxResults, adapter, authorize))
                .orElseGet(() -> new VectorSearchResponse(List.of(), false, true, 0));
    }

    private VectorSearchResponse executeVectorSearch(String tenantId,
                                                      List<String> corpusIds,
                                                      String query, int maxResults,
                                                      EmbeddingAdapter adapter,
                                                      Function<Set<String>, List<Corpus>> authorize) {
        int effectiveMax = Math.min(Math.max(1, maxResults), MAX_RESULTS_CAP);
        double minRelevance = retrievalProperties.minRelevance();
        int timeoutSeconds = retrievalProperties.timeoutSeconds();

        // Fetch one extra to detect truncation
        int querySize = effectiveMax + 1;

        // Bounded admission: check capacity before creating virtual thread.
        if (!SEARCH_PERMITS.tryAcquire()) {
            log.warn("Vector retrieval capacity exhausted (tenant={})", tenantId);
            return new VectorSearchResponse(
                    List.of(), false, true, 0,
                    VectorSearchResponse.SearchStatus.CAPACITY_EXHAUSTED);
        }

        // FutureTask.cancel(true) interrupts the executing virtual thread,
        // unlike CompletableFuture which cannot interrupt.
        Set<String> requestedCorpora = Set.copyOf(corpusIds);
        FutureTask<List<VectorSearchResult>> task = new FutureTask<>(() -> {
            float[] queryVector = adapter.encode(query);
            int expected = adapter.dimensions();
            if (queryVector.length != expected) {
                log.warn("Query vector dimension mismatch: expected={}, actual={}, tenant={}",
                        expected, queryVector.length, tenantId);
                return List.of();
            }
            List<VectorSearchResult> candidates = vectorIndex
                    .findSimilar(tenantId, corpusIds, queryVector, querySize).stream()
                    .limit(querySize)
                    .filter(r -> requestedCorpora.contains(r.corpusId()))
                    .filter(r -> r.similarity() >= minRelevance)
                    .toList();
            if (candidates.isEmpty()) {
                return List.of();
            }
            // Read source state and grants from one snapshot after the index returns.
            return sourceSnapshot.execute(status -> validateCandidates(tenantId, candidates, authorize));
        });

        // Permit released in outer Runnable so cancellation before start
        // (FutureTask.run() becomes a no-op) still releases the permit.
        try {
            taskExecutor.execute(() -> {
                try {
                    task.run();
                } finally {
                    SEARCH_PERMITS.release();
                }
            });
        } catch (Exception e) {
            // Executor rejected — task never started, release the permit.
            SEARCH_PERMITS.release();
            log.warn("Vector search task rejected: {}", e.getMessage());
            return new VectorSearchResponse(
                    List.of(), false, true, 0, VectorSearchResponse.SearchStatus.ERROR);
        }

        try {
            List<VectorSearchResult> rawResults = task.get(timeoutSeconds, TimeUnit.SECONDS);
            boolean truncated = rawResults.size() > effectiveMax;
            List<VectorSearchResult> capped = truncated
                    ? rawResults.subList(0, effectiveMax) : rawResults;
            return new VectorSearchResponse(
                    capped, truncated, true, effectiveMax,
                    VectorSearchResponse.SearchStatus.SUCCESS);
        } catch (TimeoutException e) {
            task.cancel(true);
            log.warn("Vector search timed out after {}s for tenant={}",
                    timeoutSeconds, tenantId);
            return new VectorSearchResponse(
                    List.of(), false, true, 0, VectorSearchResponse.SearchStatus.TIMEOUT);
        } catch (InterruptedException e) {
            task.cancel(true);
            Thread.currentThread().interrupt();
            return new VectorSearchResponse(
                    List.of(), false, true, 0, VectorSearchResponse.SearchStatus.ERROR);
        } catch (java.util.concurrent.ExecutionException e) {
            log.warn("Vector search failed: {}", e.getMessage());
            return new VectorSearchResponse(
                    List.of(), false, true, 0, VectorSearchResponse.SearchStatus.ERROR);
        }
    }

    private List<VectorSearchResult> validateCandidates(
            String tenantId, List<VectorSearchResult> candidates,
            Function<Set<String>, List<Corpus>> authorize) {
        Set<String> chunkIds = candidates.stream()
                .map(VectorSearchResult::chunkId).collect(Collectors.toSet());
        Map<String, DocumentChunkRepository.LiveChunk> live = documentChunkRepository
                .findLiveChunks(tenantId, chunkIds).stream()
                .collect(Collectors.toMap(DocumentChunkRepository.LiveChunk::getChunkId, c -> c));
        Set<String> liveCorpusIds = live.values().stream()
                .map(DocumentChunkRepository.LiveChunk::getCorpusId).collect(Collectors.toSet());
        if (liveCorpusIds.isEmpty()) {
            return List.of();
        }
        Map<String, Corpus> allowed = authorize.apply(liveCorpusIds).stream()
                .collect(Collectors.toMap(Corpus::getId, c -> c));

        List<VectorSearchResult> validated = new ArrayList<>();
        for (VectorSearchResult candidate : candidates) {
            var chunk = live.get(candidate.chunkId());
            if (chunk == null || !chunk.getCorpusId().equals(candidate.corpusId())
                    || !chunk.getFileId().equals(candidate.fileId())) {
                continue;
            }
            Corpus corpus = allowed.get(chunk.getCorpusId());
            if (corpus != null) {
                validated.add(new VectorSearchResult(chunk.getChunkId(), chunk.getFileId(),
                        chunk.getCorpusId(), chunk.getChunkIndex(), chunk.getTextContent(),
                        candidate.similarity(), corpus.getName(), chunk.getFileName()));
            }
        }
        return validated;
    }

    @Transactional(readOnly = true)
    public List<Corpus> resolveAccessibleCorpora(String tenantId, String userId, String projectId) {
        return resolveAccessibleCorpora(tenantId, userId, projectId, null);
    }

    private List<Corpus> resolveAccessibleCorpora(String tenantId, String userId,
                                                  String projectId, Set<String> filter) {
        if (projectId != null && !projectAccessPolicy.canAccess(tenantId, userId, projectId)) {
            return List.of();
        }

        List<Corpus> direct = new ArrayList<>();
        List<Corpus> possibleBindings;
        if (filter != null) {
            var candidates = corpusRepository.findAllByTenantIdAndEnabledTrueAndIdIn(tenantId, filter);
            possibleBindings = new ArrayList<>();
            for (Corpus candidate : candidates) {
                if (corpusAccessPolicy.canSearchInScope(candidate, userId, projectId)) {
                    direct.add(candidate);
                } else {
                    possibleBindings.add(candidate);
                }
            }
        } else {
            direct.addAll(corpusRepository.findAllByTenantIdAndScopeAndEnabledTrue(
                    tenantId, CorpusScope.TENANT_SHARED));
            if (projectId != null) {
                direct.addAll(corpusRepository.findAllByTenantIdAndProjectIdAndScopeAndEnabledTrue(
                        tenantId, projectId, CorpusScope.PROJECT_PRIVATE));
            } else if (userId != null) {
                direct.addAll(corpusRepository.findAllByTenantIdAndOwnerIdAndScopeAndEnabledTrue(
                        tenantId, userId, CorpusScope.USER_PRIVATE));
            }
            possibleBindings = null;
        }

        if (projectId == null || (possibleBindings != null && possibleBindings.isEmpty())) {
            return direct.stream().distinct().toList();
        }
        List<CorpusBinding> bindings;
        if (possibleBindings == null) {
            bindings = corpusBindingRepository.findAllByProjectIdAndTenantId(projectId, tenantId);
            Set<String> directIds = direct.stream().map(Corpus::getId).collect(Collectors.toSet());
            Set<String> externalIds = bindings.stream().map(CorpusBinding::getCorpusId)
                    .filter(id -> !directIds.contains(id)).collect(Collectors.toSet());
            if (externalIds.isEmpty()) {
                return direct.stream().distinct().toList();
            }
            possibleBindings = corpusRepository.findAllByTenantIdAndEnabledTrueAndIdIn(
                    tenantId, externalIds);
        } else {
            bindings = corpusBindingRepository.findAllByProjectIdAndTenantIdAndCorpusIdIn(
                    projectId, tenantId, possibleBindings.stream().map(Corpus::getId).toList());
        }

        Map<String, String> creators = bindings.stream().collect(Collectors.toMap(
                CorpusBinding::getCorpusId, CorpusBinding::getCreatedBy));
        List<ProjectAccessPolicy.ProjectGrant> grants = possibleBindings.stream()
                .filter(c -> c.getScope() == CorpusScope.PROJECT_PRIVATE
                        && c.getProjectId() != null && creators.containsKey(c.getId()))
                .map(c -> new ProjectAccessPolicy.ProjectGrant(c.getProjectId(), creators.get(c.getId())))
                .distinct().toList();
        Set<ProjectAccessPolicy.ProjectGrant> allowedGrants = grants.isEmpty()
                ? Set.of() : projectAccessPolicy.filterAccessible(tenantId, grants);
        for (Corpus corpus : possibleBindings) {
            String creator = creators.get(corpus.getId());
            if (creator == null) continue;
            boolean allowed = switch (corpus.getScope()) {
                case TENANT_SHARED -> true;
                case USER_PRIVATE -> creator.equals(corpus.getOwnerId());
                case PROJECT_PRIVATE -> allowedGrants.contains(
                        new ProjectAccessPolicy.ProjectGrant(corpus.getProjectId(), creator));
            };
            if (allowed) direct.add(corpus);
        }
        return direct.stream().distinct().toList();
    }
}
