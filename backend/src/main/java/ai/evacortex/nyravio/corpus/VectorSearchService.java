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
import ai.evacortex.nyravio.llm.ExecutionControl;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CancellationException;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.project.ProjectAccessPolicy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Executor;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.data.domain.PageRequest;
import ai.evacortex.nyravio.error.EntityNotFoundException;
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
    private static final Semaphore DENSE_PERMITS = new Semaphore(32);
    private static final int MAX_QUERY_CHARS = 4096;

    private final Executor taskExecutor;
    private final EmbeddingAdapterResolver embeddingAdapterResolver;
    private final VectorIndex vectorIndex;
    private final CorpusRepository corpusRepository;
    private final CorpusBindingRepository corpusBindingRepository;
    private final ProjectAccessPolicy projectAccessPolicy;
    private final CorpusAccessPolicy corpusAccessPolicy;
    private final DocumentChunkRepository documentChunkRepository;
    private final KnowledgeRetrievalProperties retrievalProperties;
    private final PlatformTransactionManager transactionManager;
    private final LexicalDocumentSearch lexicalSearch;
    private final double denseThreshold;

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
            PlatformTransactionManager transactionManager, LexicalDocumentSearch lexicalSearch) {
        this.taskExecutor = taskExecutor;
        this.embeddingAdapterResolver = embeddingAdapterResolver;
        this.vectorIndex = vectorIndex;
        this.corpusRepository = corpusRepository;
        this.corpusBindingRepository = corpusBindingRepository;
        this.projectAccessPolicy = projectAccessPolicy;
        this.corpusAccessPolicy = corpusAccessPolicy;
        this.documentChunkRepository = documentChunkRepository;
        this.retrievalProperties = retrievalProperties;
        this.lexicalSearch = lexicalSearch;
        this.denseThreshold = retrievalProperties.effectiveDenseThreshold(vectorIndex instanceof PgvectorVectorIndex);
        this.transactionManager = transactionManager;
    }

    /** Used by conversation search, which still requires an embedding encoder. */
    public boolean isAvailable(String tenantId) {
        return embeddingAdapterResolver.resolve(tenantId).isPresent();
    }

    VectorSearchResponse searchAutomatically(String tenantId, String userId, String projectId,
                                             String query, int maxResults, boolean alreadyAuthorized,
                                             Supplier<KnowledgeRetrievalMode> currentMode) {
        Runnable checkPolicy = () -> requireMode(currentMode.get(), false);
        return search(tenantId, query, maxResults, true, () -> {
            if (!alreadyAuthorized) {
                checkPolicy.run();
            }
            return resolveAccessibleCorpora(tenantId, userId, projectId, null);
        }, ids -> resolveAccessibleCorpora(tenantId, userId, projectId, ids), checkPolicy, null);
    }

    public List<VectorSearchResult> search(String tenantId, String userId, String query,
                                          String corpusId, int maxResults) {
        return search(tenantId, userId, null, query, corpusId, maxResults);
    }

    public List<VectorSearchResult> search(String tenantId, String userId, String projectId,
                                          String query, String corpusId, int maxResults) {
        return searchWithMeta(tenantId, userId, projectId, query, corpusId, maxResults).results();
    }

    public VectorSearchResponse searchWithMeta(String tenantId, String userId, String projectId,
                                               String query, String corpusId, int maxResults) {
        return searchChatScope(tenantId, userId, projectId, query, corpusId, maxResults, null, null);
    }

    public VectorSearchResponse searchForTool(String tenantId, String userId, String projectId,
                                              String query, String corpusId, int maxResults,
                                              Supplier<KnowledgeRetrievalMode> currentMode, ExecutionControl parent) {
        return searchChatScope(tenantId, userId, projectId, query, corpusId, maxResults, currentMode, parent);
    }

    private VectorSearchResponse searchChatScope(String tenantId, String userId, String projectId,
                                                 String query, String corpusId, int maxResults,
                                                 Supplier<KnowledgeRetrievalMode> currentMode, ExecutionControl parent) {
        Set<String> filter = corpusId == null || corpusId.isBlank() ? null : Set.of(corpusId);
        Runnable checkPolicy = currentMode == null ? null : () -> requireMode(currentMode.get(), true);
        return search(tenantId, query, maxResults, false, () -> {
            if (checkPolicy != null) {
                checkPolicy.run();
            }
            return resolveAccessibleCorpora(tenantId, userId, projectId, filter);
        }, ids -> resolveAccessibleCorpora(tenantId, userId, projectId, ids), checkPolicy, parent);
    }

    private static void requireMode(KnowledgeRetrievalMode mode, boolean tool) {
        if (mode == null || !(tool ? mode.includesToolMode() : mode.includesAutomaticMode())) {
            throw new RetrievalPolicyException(mode != null);
        }
    }

    private static class RetrievalPolicyException extends RuntimeException {
        private final boolean disabled;

        RetrievalPolicyException(boolean disabled) {
            this.disabled = disabled;
        }
    }

    VectorSearchResponse searchManagedCorpus(String tenantId, String userId, Role role,
                                              String corpusId, String query, int maxResults) {
        return search(tenantId, query, maxResults, false, () -> {
            Corpus corpus = corpusRepository.findByIdAndTenantId(corpusId, tenantId)
                    .filter(c -> corpusAccessPolicy.canRead(c, userId, role))
                    .orElseThrow(() -> new EntityNotFoundException("Collection", corpusId));
            return corpus.isEnabled() ? List.of(corpus) : List.of();
        }, ids -> corpusRepository.findAllByTenantIdAndEnabledTrueAndIdIn(tenantId, ids)
                .stream().filter(c -> corpusAccessPolicy.canRead(c, userId, role)).toList(), null, null);
    }

    private record Branch(List<VectorSearchResult> hits, boolean capped, String spaceKey,
                          String diagnostic, boolean operational) {
        static Branch failed(String reason) {
            return new Branch(List.of(), false, null, reason, false);
        }
    }

    private record RankedResults(List<VectorSearchResult> hits, Map<String, String> sourceNames) {}

    private VectorSearchResponse search(String tenantId, String query, int maxResults, boolean includeScope,
                                        Supplier<List<Corpus>> scope,
                                        Function<Set<String>, List<Corpus>> authorize, Runnable checkPolicy,
                                        ExecutionControl parent) {
        Instant started = Instant.now();
        Instant expires = started.plusSeconds(retrievalProperties.timeoutSeconds());
        if (parent != null && parent.deadline().isBefore(expires)) {
            expires = parent.deadline();
        }
        if (!expires.isAfter(started) || (parent != null && !parent.isActive())) {
            return empty(VectorSearchResponse.SearchStatus.UNAVAILABLE, "cancelled");
        }
        long budget = Duration.between(started, expires).toNanos();
        long deadline = System.nanoTime() + budget;
        long branchDeadline = deadline - Math.min(TimeUnit.MILLISECONDS.toNanos(500), budget / 5);
        int limit = Math.min(Math.max(1, maxResults), MAX_RESULTS_CAP);
        if (query == null || query.isBlank()) {
            return empty(VectorSearchResponse.SearchStatus.DISABLED, null);
        }
        String boundedQuery = query.length() > MAX_QUERY_CHARS ? query.substring(0, MAX_QUERY_CHARS) : query;
        var cancellation = new ExecutionControl(expires);
        if (parent != null) {
            parent.onCancel(cancellation::cancel);
        }
        try {
            List<String> ids = await(submit(() -> readWithin(branchDeadline, false,
                    () -> scope.get().stream().map(Corpus::getId).toList()),
                    SEARCH_PERMITS, cancellation), branchDeadline);
            if (ids.isEmpty()) {
                return empty(VectorSearchResponse.SearchStatus.DISABLED, null);
            }

            FutureTask<Branch> lexical = startBranch(() -> {
                var candidates = readWithin(branchDeadline, false, () -> lexicalSearch.search(tenantId, ids,
                        boundedQuery, retrievalProperties.lexicalDepth(), retrievalProperties.embeddedScanLimit()));
                return new Branch(candidates.results(), candidates.capped(), null,
                        candidates.scanLimited() ? "lexical_scan_limit" : null, true);
            }, SEARCH_PERMITS, cancellation);
            FutureTask<Branch> dense = startBranch(() -> denseSearch(
                    tenantId, ids, boundedQuery, branchDeadline, cancellation), DENSE_PERMITS, cancellation);
            try {
                Branch lexicalResult = readBranch(lexical, branchDeadline, "lexical");
                Branch denseResult = readBranch(dense, branchDeadline, "dense");
                String diagnostic = joinDiagnostics(lexicalResult.diagnostic(), denseResult.diagnostic());
                if (!lexicalResult.operational() && !denseResult.operational()) {
                    return empty(VectorSearchResponse.SearchStatus.UNAVAILABLE, diagnostic);
                }
                boolean validateSources = includeScope || !lexicalResult.hits().isEmpty()
                        || !denseResult.hits().isEmpty();
                RankedResults result = !validateSources && checkPolicy == null
                        ? new RankedResults(List.of(), Map.of()) : await(submit(() -> {
                            RankedResults validated = validateSources
                                    ? readWithin(deadline, true, () -> validateAndRank(
                                            tenantId, ids, lexicalResult, denseResult, includeScope, authorize))
                                    : new RankedResults(List.of(), Map.of());
                            if (checkPolicy != null) {
                                // A fresh transaction sees changes committed during source validation.
                                readWithin(deadline, false, () -> {
                                    checkPolicy.run();
                                    return null;
                                });
                            }
                            return validated;
                        }, SEARCH_PERMITS, cancellation), deadline);
                if (!cancellation.isActive()) {
                    return empty(VectorSearchResponse.SearchStatus.UNAVAILABLE, "cancelled");
                }
                List<VectorSearchResult> ranked = result.hits();
                boolean truncated = ranked.size() > limit || denseResult.capped() || lexicalResult.capped();
                int cap = Math.min(limit, retrievalProperties.fusedDepth());
                return new VectorSearchResponse(ranked.stream().limit(cap).toList(),
                        truncated || ranked.size() > cap, !"lexical_scan_limit".equals(lexicalResult.diagnostic()), cap,
                        diagnostic == null ? VectorSearchResponse.SearchStatus.OK
                                : VectorSearchResponse.SearchStatus.PARTIAL, diagnostic, result.sourceNames());
            } finally {
                if (lexical != null) lexical.cancel(true);
                if (dense != null) dense.cancel(true);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return empty(VectorSearchResponse.SearchStatus.UNAVAILABLE, "cancelled");
        } catch (CancellationException e) {
            return empty(VectorSearchResponse.SearchStatus.UNAVAILABLE, "cancelled");
        } catch (TimeoutException e) {
            return empty(VectorSearchResponse.SearchStatus.UNAVAILABLE, "deadline_exceeded");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof EntityNotFoundException missing) {
                throw missing;
            }
            if (e.getCause() instanceof RetrievalPolicyException policy) {
                return policy.disabled ? empty(VectorSearchResponse.SearchStatus.DISABLED, "policy_disabled")
                        : empty(VectorSearchResponse.SearchStatus.UNAVAILABLE, "policy_unavailable");
            }
            log.debug("Document retrieval failed for tenant {}", tenantId, e);
            return empty(VectorSearchResponse.SearchStatus.UNAVAILABLE, "retrieval_failed");
        } catch (RejectedExecutionException e) {
            return empty(VectorSearchResponse.SearchStatus.UNAVAILABLE, "capacity_exhausted");
        } finally {
            cancellation.cancel();
        }
    }

    private record Encoder(EmbeddingAdapter adapter, String key, boolean compatible) {}

    private Branch denseSearch(String tenantId, List<String> ids, String query, long deadline,
                               ExecutionControl cancellation) {
        Encoder encoder = readWithin(deadline, false, () -> {
            var adapter = embeddingAdapterResolver.resolve(tenantId).orElse(null);
            if (adapter == null) {
                return new Encoder(null, null, false);
            }
            String key = adapter.compatibilityKey();
            boolean compatible = key != null && !documentChunkRepository.findCompatibleChunk(
                    tenantId, ids, key, PageRequest.of(0, 1)).isEmpty();
            return new Encoder(adapter, key, compatible);
        });
        var adapter = encoder.adapter();
        if (adapter == null) {
            return new Branch(List.of(), false, null, null, false);
        }
        if (!encoder.compatible()) {
            return Branch.failed("dense_incompatible");
        }
        String key = encoder.key();
        float[] queryVector = adapter.encode(query, deadline, cancellation::onCancel);
        if (!VectorSerializer.isValid(queryVector, adapter.dimensions())) {
            return Branch.failed("dense_invalid_vector");
        }
        int depth = retrievalProperties.denseDepth();
        var candidates = readWithin(deadline, false,
                () -> vectorIndex.findSimilar(tenantId, ids, queryVector, key, depth + 1)).stream().limit(depth + 1L).filter(r -> r.similarity() != null
                        && Double.isFinite(r.similarity()) && r.similarity() >= denseThreshold).toList();
        return new Branch(candidates.stream().limit(depth).toList(), candidates.size() > depth, key, null, true);
    }

    private <T> T readWithin(long deadline, boolean snapshot, Supplier<T> action) {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0 || Thread.currentThread().isInterrupted()) {
            throw new org.springframework.transaction.TransactionTimedOutException("Document retrieval deadline exceeded");
        }
        var tx = new TransactionTemplate(transactionManager);
        tx.setReadOnly(true);
        if (snapshot) {
            tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        }
        tx.setTimeout((int) Math.max(1, TimeUnit.NANOSECONDS.toSeconds(remaining)));
        return tx.execute(status -> action.get());
    }

    private static String joinDiagnostics(String lexical, String dense) {
        return lexical == null ? dense : dense == null ? lexical : lexical + "," + dense;
    }

    private static VectorSearchResponse empty(VectorSearchResponse.SearchStatus status, String diagnostic) {
        return new VectorSearchResponse(List.of(), false, true, 0, status, diagnostic);
    }

    private FutureTask<Branch> startBranch(Callable<Branch> action, Semaphore permits, ExecutionControl cancellation) {
        try {
            return submit(action, permits, cancellation);
        } catch (RejectedExecutionException e) {
            return null;
        }
    }

    private Branch readBranch(FutureTask<Branch> task, long deadline, String name)
            throws InterruptedException {
        if (task == null) {
            return Branch.failed(name + "_capacity_exhausted");
        }
        try {
            return await(task, deadline);
        } catch (TimeoutException e) {
            return Branch.failed(name + "_timeout");
        } catch (ExecutionException e) {
            if (deadline - System.nanoTime() <= 0
                    || e.getCause() instanceof org.springframework.transaction.TransactionTimedOutException) {
                return Branch.failed(name + "_timeout");
            }
            log.debug("{} retrieval branch failed", name, e);
            return Branch.failed(name + "_failed");
        }
    }

    private <T> FutureTask<T> submit(Callable<T> action, Semaphore permits, ExecutionControl cancellation) {
        if (!permits.tryAcquire()) {
            throw new RejectedExecutionException("Document retrieval capacity exhausted");
        }
        var task = new FutureTask<>(action);
        cancellation.onCancel(() -> task.cancel(true));
        try {
            taskExecutor.execute(() -> {
                try {
                    task.run();
                } finally {
                    permits.release();
                }
            });
            return task;
        } catch (RuntimeException e) {
            permits.release();
            throw new RejectedExecutionException(e);
        }
    }

    private static <T> T await(FutureTask<T> task, long deadline)
            throws InterruptedException, ExecutionException, TimeoutException {
        try {
            return task.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } finally {
            if (!task.isDone()) task.cancel(true);
        }
    }

    private RankedResults validateAndRank(
            String tenantId, List<String> ids, Branch lexical, Branch dense, boolean includeScope,
            Function<Set<String>, List<Corpus>> authorize) {
        Set<String> chunkIds = new java.util.HashSet<>();
        lexical.hits().forEach(r -> chunkIds.add(r.chunkId()));
        dense.hits().forEach(r -> chunkIds.add(r.chunkId()));
        Set<String> requested = Set.copyOf(ids);
        var live = (chunkIds.isEmpty() ? List.<DocumentChunkRepository.LiveChunk>of()
                : documentChunkRepository.findLiveChunks(tenantId, chunkIds)).stream()
                .filter(c -> requested.contains(c.getCorpusId()))
                .collect(Collectors.toMap(DocumentChunkRepository.LiveChunk::getChunkId, c -> c));
        Set<String> liveCorpusIds = live.values().stream()
                .map(DocumentChunkRepository.LiveChunk::getCorpusId).collect(Collectors.toSet());
        if (!includeScope && liveCorpusIds.isEmpty()) {
            return new RankedResults(List.of(), Map.of());
        }
        Map<String, Corpus> allowed = authorize.apply(includeScope ? requested : liveCorpusIds).stream()
                .collect(Collectors.toMap(Corpus::getId, c -> c));
        Map<String, String> names = new LinkedHashMap<>();
        if (includeScope) {
            for (String id : ids) {
                Corpus corpus = allowed.get(id);
                if (corpus != null) names.put(id, corpus.getName() == null ? id : corpus.getName());
            }
        }

        var denseRanks = rankBranch(dense, live, allowed, true);
        var lexicalRanks = rankBranch(lexical, live, allowed, false);
        boolean fused = !denseRanks.isEmpty() && !lexicalRanks.isEmpty();
        Set<String> validated = new LinkedHashSet<>(denseRanks.keySet());
        validated.addAll(lexicalRanks.keySet());
        List<VectorSearchResult> ranked = new ArrayList<>();
        double smoothing = retrievalProperties.rrfConstant();
        for (String id : validated) {
            var chunk = live.get(id);
            RankedCandidate denseHit = denseRanks.get(id);
            RankedCandidate lexicalHit = lexicalRanks.get(id);
            Double fusion = fused ? (denseHit == null ? 0 : 1 / (smoothing + denseHit.rank()))
                    + (lexicalHit == null ? 0 : 1 / (smoothing + lexicalHit.rank())) : null;
            ranked.add(new VectorSearchResult(id, chunk.getFileId(), chunk.getCorpusId(),
                    chunk.getChunkIndex(), chunk.getTextContent(),
                    denseHit == null ? null : denseHit.candidate().similarity(),
                    allowed.get(chunk.getCorpusId()).getName(), chunk.getFileName(),
                    lexicalHit == null ? null : lexicalHit.rank(), fusion,
                    chunk.getExtractionVersion(), chunk.getSourceCodePointOffset()));
        }
        if (fused) {
            ranked.sort(Comparator.comparingDouble((VectorSearchResult hit) -> hit.fusionScore()).reversed()
                    .thenComparing(VectorSearchResult::fileId).thenComparingInt(VectorSearchResult::chunkIndex)
                    .thenComparing(VectorSearchResult::chunkId));
        }
        return new RankedResults(ranked, names);
    }

    private record RankedCandidate(VectorSearchResult candidate, int rank) {}

    private static Map<String, RankedCandidate> rankBranch(Branch branch,
            Map<String, DocumentChunkRepository.LiveChunk> live, Map<String, Corpus> allowed, boolean dense) {
        Map<String, RankedCandidate> ranks = new LinkedHashMap<>();
        for (var candidate : branch.hits()) {
            var chunk = live.get(candidate.chunkId());
            if (chunk != null && allowed.containsKey(chunk.getCorpusId())
                    && chunk.getFileId().equals(candidate.fileId())
                    && chunk.getCorpusId().equals(candidate.corpusId())
                    && (!dense || branch.spaceKey().equals(chunk.getEmbeddingSpaceKey()))) {
                ranks.putIfAbsent(candidate.chunkId(), new RankedCandidate(candidate, ranks.size() + 1));
            }
        }
        return ranks;
    }

    record CitationExcerpt(String fileName, String fileId, String extractionVersion, int start, int end, String text) {}

    java.util.Optional<CitationExcerpt> openCitation(DocumentCitationController.Locator locator) {
        var ids = documentChunkRepository.findCitationChunkIds(locator.tenant(), locator.corpus(),
                locator.file(), locator.version(), locator.start(), org.springframework.data.domain.PageRequest.of(0, 8));
        return revalidateEvidence(locator.tenant(), locator.user(), locator.project(), Set.copyOf(ids)).stream()
                .filter(chunk -> locator.file().equals(chunk.getFileId()) && locator.corpus().equals(chunk.getCorpusId())
                        && locator.version().equals(chunk.getExtractionVersion())
                        && java.util.Objects.equals(locator.start(), chunk.getSourceCodePointOffset()))
                .filter(chunk -> locator.end() > locator.start() && locator.end() - locator.start()
                        <= chunk.getTextContent().codePointCount(0, chunk.getTextContent().length()))
                .map(chunk -> new CitationExcerpt(chunk.getFileName(), chunk.getFileId(), locator.version(),
                        locator.start(), locator.end(), chunk.getTextContent().substring(0,
                                chunk.getTextContent().offsetByCodePoints(0, locator.end() - locator.start()))))
                .findFirst();
    }

    List<DocumentChunkRepository.LiveChunk> revalidateEvidence(
            String tenantId, String userId, String projectId, Set<String> ids) {
        if (userId == null || ids.isEmpty()) {
            return List.of();
        }
        return readWithin(System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(2), true, () -> {
            var chunks = documentChunkRepository.findLiveChunks(tenantId, ids);
            Set<String> corpora = chunks.stream().map(DocumentChunkRepository.LiveChunk::getCorpusId)
                    .collect(Collectors.toSet());
            if (corpora.isEmpty()) {
                return List.of();
            }
            Set<String> allowed = resolveAccessibleCorpora(tenantId, userId, projectId, corpora)
                    .stream().map(Corpus::getId).collect(Collectors.toSet());
            return chunks.stream().filter(chunk -> allowed.contains(chunk.getCorpusId())).toList();
        });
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
