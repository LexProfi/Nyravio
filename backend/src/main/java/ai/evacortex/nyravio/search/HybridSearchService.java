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
package ai.evacortex.nyravio.search;

import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.ThreadRepository;
import ai.evacortex.nyravio.corpus.VectorSearchService;
import ai.evacortex.nyravio.embedding.EmbeddingAdapter;
import ai.evacortex.nyravio.embedding.EmbeddingAdapterResolver;
import ai.evacortex.nyravio.embedding.VectorSerializer;
import ai.evacortex.nyravio.search.KeywordSearchStrategy.KeywordHit;
import ai.evacortex.nyravio.search.RankFusion.FusedResult;
import ai.evacortex.nyravio.search.RankFusion.SemanticHit;
import ai.evacortex.nyravio.common.MetadataDataSourceProvider;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class HybridSearchService implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(HybridSearchService.class);

    /** Bounds the number of concurrent search tasks (keyword + semantic) across
     *  all active requests. Prevents unbounded virtual-thread and connection
     *  pressure under high load. Each search request acquires 2 permits. */
    private static final int MAX_CONCURRENT_SEARCH_TASKS = 32;

    private final ExecutorService searchExecutor;
    private final Semaphore searchPermits;
    private final KeywordSearchStrategy keywordStrategy;
    private final VectorSearchService vectorSearchService;
    private final EmbeddingAdapterResolver embeddingAdapterResolver;
    private final MessageRepository messageRepository;
    private final HybridSearchProperties properties;
    private final SnippetGenerator snippetGenerator;
    private final ThreadRepository threadRepository;
    private final boolean pgvectorNativeQueryEnabled;

    @Autowired
    HybridSearchService(KeywordSearchStrategy keywordStrategy,
                        VectorSearchService vectorSearchService,
                        EmbeddingAdapterResolver embeddingAdapterResolver,
                        MessageRepository messageRepository,
                        HybridSearchProperties properties,
                        SnippetGenerator snippetGenerator,
                        ThreadRepository threadRepository,
                        MetadataDataSourceProvider metadataDs) {
        this(keywordStrategy, vectorSearchService, embeddingAdapterResolver,
                messageRepository, properties, snippetGenerator, threadRepository,
                detectPgvector(metadataDs.get()));
    }

    HybridSearchService(KeywordSearchStrategy keywordStrategy,
                        VectorSearchService vectorSearchService,
                        EmbeddingAdapterResolver embeddingAdapterResolver,
                        MessageRepository messageRepository,
                        HybridSearchProperties properties,
                        SnippetGenerator snippetGenerator,
                        ThreadRepository threadRepository,
                        boolean pgvectorNativeQueryEnabled) {
        this.keywordStrategy = keywordStrategy;
        this.vectorSearchService = vectorSearchService;
        this.embeddingAdapterResolver = embeddingAdapterResolver;
        this.messageRepository = messageRepository;
        this.properties = properties;
        this.snippetGenerator = snippetGenerator;
        this.threadRepository = threadRepository;
        this.pgvectorNativeQueryEnabled = pgvectorNativeQueryEnabled;
        this.searchExecutor = Executors.newVirtualThreadPerTaskExecutor();
        this.searchPermits = new Semaphore(MAX_CONCURRENT_SEARCH_TASKS);
    }

    @Override
    public void destroy() {
        searchExecutor.shutdown();
        try {
            if (!searchExecutor.awaitTermination(10, TimeUnit.SECONDS)) {
                log.warn("Search executor did not terminate in 10s, forcing shutdown");
                searchExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            searchExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    public List<ConversationSearchResult> searchConversations(String tenantId,
                                                              String userId,
                                                              String query,
                                                              String projectId,
                                                              int limit) {
        String trimmed = validateAndNormalize(query);
        if (trimmed == null) {
            return List.of();
        }

        int effectiveLimit = normalizeLimit(limit);
        int fetchLimit = effectiveLimit * properties.keywordFetchMultiplier();
        int perPathTimeout = properties.perPathTimeoutSeconds();
        // Shared deadline: overall search must complete within 2× per-path
        // timeout. This prevents snippet generation and sequential exception
        // handling from extending total latency unboundedly.
        long deadlineNanos = System.nanoTime()
                + TimeUnit.SECONDS.toNanos(perPathTimeout * 2L);

        // Launch both paths in parallel with bounded concurrency.
        var keywordFuture = submitBounded(
                () -> runKeywordPath(tenantId, userId, trimmed, projectId,
                        fetchLimit),
                perPathTimeout);
        var semanticFuture = submitBounded(
                () -> runSemanticPath(tenantId, userId, trimmed, projectId,
                        fetchLimit),
                perPathTimeout);

        List<KeywordHit> keywordHits;
        List<SemanticHit> semanticHits;
        try {
            keywordHits = keywordFuture.join();
        } catch (Exception e) {
            keywordFuture.cancel(true);
            log.warn("Keyword search failed: {}", e.getMessage());
            keywordHits = null;
        }
        try {
            semanticHits = semanticFuture.join();
        } catch (Exception e) {
            semanticFuture.cancel(true);
            log.warn("Semantic search failed: {}", e.getMessage());
            semanticHits = null;
        }

        // submitBounded returns null on capacity exhaustion or interruption
        if (keywordHits == null) {
            keywordHits = List.of();
        }
        if (semanticHits == null) {
            semanticHits = List.of();
        }

        // Check shared deadline before expensive snippet generation
        if (System.nanoTime() > deadlineNanos) {
            log.warn("Search deadline exceeded before snippet generation");
            return List.of();
        }

        List<FusedResult> fused = RankFusion.fuse(
                keywordHits, semanticHits, properties.fusionOffsetConstant());

        List<FusedResult> top = fused.size() > effectiveLimit
                ? fused.subList(0, effectiveLimit) : fused;

        List<ConversationSearchResult> results = new ArrayList<>(top.size());
        for (FusedResult r : top) {
            String snippet = snippetGenerator.generate(
                    r.threadId(), trimmed,
                    properties.snippetMessageFetch(),
                    properties.snippetMaxLength());
            results.add(new ConversationSearchResult(
                    r.threadId(), r.title(), snippet,
                    r.score(), r.projectId(), r.updatedAt()));
        }
        return results;
    }

    @Transactional(readOnly = true)
    public List<ThreadMessageMatch> searchWithinThread(String tenantId,
                                                       String userId,
                                                       String threadId,
                                                       String query,
                                                       int limit) {
        String trimmed = validateAndNormalize(query);
        if (trimmed == null) {
            return List.of();
        }

        if (threadRepository.findByIdAndTenantIdAndOwnerId(
                threadId, tenantId, userId).isEmpty()) {
            return List.of();
        }

        int effectiveLimit = normalizeLimit(limit);
        return keywordStrategy.searchWithinThread(
                tenantId, userId, threadId, trimmed, effectiveLimit);
    }

    private String validateAndNormalize(String query) {
        if (query == null) {
            return null;
        }
        String trimmed = query.strip();
        if (trimmed.length() < properties.minQueryLength()) {
            return null;
        }
        if (trimmed.length() > properties.maxQueryLength()) {
            trimmed = trimmed.substring(0, properties.maxQueryLength());
        }
        return trimmed;
    }

    private int normalizeLimit(int limit) {
        if (limit <= 0) {
            return properties.defaultServiceLimit();
        }
        return Math.min(limit, properties.maxResultCount());
    }

    private List<KeywordHit> runKeywordPath(String tenantId, String userId,
                                            String query, String projectId,
                                            int limit) {
        return keywordStrategy.searchConversations(
                tenantId, userId, query, projectId, limit);
    }

    private List<SemanticHit> runSemanticPath(String tenantId, String userId,
                                              String query, String projectId,
                                              int maxResults) {
        if (!properties.hybridModeEnabled()
                || !pgvectorNativeQueryEnabled
                || !vectorSearchService.isAvailable(tenantId)) {
            return List.of();
        }

        return executeSemanticSearch(tenantId, userId, query, projectId,
                maxResults);
    }

    private List<SemanticHit> executeSemanticSearch(String tenantId,
                                                     String userId,
                                                     String query,
                                                     String projectId,
                                                     int maxResults) {
        EmbeddingAdapter adapter = embeddingAdapterResolver.resolve(tenantId)
                .orElse(null);
        if (adapter == null) {
            return List.of();
        }

        float[] queryVector = adapter.encode(query);
        String vectorStr = VectorSerializer.toPgvectorLiteral(queryVector);

        List<Object[]> rows = messageRepository.findSimilarMessageThreads(
                tenantId, userId, vectorStr, projectId, maxResults);

        double minRelevance = properties.semanticMinRelevance();
        List<SemanticHit> hits = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            String threadId = (String) row[0];
            String title = (String) row[1];
            String rowProjectId = (String) row[2];
            Instant updatedAt = row[3] instanceof Instant i ? i
                    : ((java.sql.Timestamp) row[3]).toInstant();
            double similarity = ((Number) row[4]).doubleValue();

            if (similarity >= minRelevance) {
                hits.add(new SemanticHit(threadId, title, rowProjectId,
                        updatedAt, similarity));
            }
        }
        return hits;
    }

    /**
     * Submits a task with bounded concurrency. The semaphore limits the total
     * number of in-flight search tasks across all concurrent requests, preventing
     * unbounded virtual-thread and connection-pool pressure under high load.
     */
    private <T> CompletableFuture<T> submitBounded(Supplier<T> task,
                                                    int timeoutSeconds) {
        return CompletableFuture.supplyAsync(() -> {
            boolean acquired = false;
            try {
                acquired = searchPermits.tryAcquire(
                        timeoutSeconds, TimeUnit.SECONDS);
                if (!acquired) {
                    log.warn("Search concurrency limit reached ({} permits)",
                            MAX_CONCURRENT_SEARCH_TASKS);
                    return null;
                }
                return task.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            } finally {
                if (acquired) {
                    searchPermits.release();
                }
            }
        }, searchExecutor).orTimeout(timeoutSeconds, TimeUnit.SECONDS);
    }

    private static boolean detectPgvector(DataSource dataSource) {
        if (dataSource == null) {
            return false;
        }
        try (var conn = dataSource.getConnection()) {
            String productName = conn.getMetaData().getDatabaseProductName();
            if (productName == null || !productName.contains("PostgreSQL")) {
                return false;
            }
            try (var stmt = conn.createStatement();
                 var rs = stmt.executeQuery(
                    "SELECT 1 FROM pg_extension WHERE extname = 'vector'")) {
                return rs.next();
            }
        } catch (SQLException e) {
            log.debug("pgvector detection failed, native vector query disabled: {}",
                    e.getMessage());
            return false;
        }
    }
}
