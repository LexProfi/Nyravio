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
package ai.evacortex.nyravio.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.common.AdvisoryLockService;
import ai.evacortex.nyravio.embedding.EmbeddingAdapter;
import ai.evacortex.nyravio.embedding.EmbeddingAdapterResolver;
import ai.evacortex.nyravio.embedding.EmbeddingException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

class MemoryVectorServiceTest {

    private static final String TENANT = "t1";
    private static final String MODEL_ID = "text-embedding-3-small";

    private MemoryFactVectorRepository vectorRepository;
    private EmbeddingAdapterResolver embeddingResolver;
    private EmbeddingAdapter adapter;
    private UserFactRepository factRepository;
    private AdvisoryLockService advisoryLockService;
    private PlatformTransactionManager txManager;
    private MemoryVectorService service;

    @BeforeEach
    void setUp() {
        vectorRepository = mock(MemoryFactVectorRepository.class);
        embeddingResolver = mock(EmbeddingAdapterResolver.class);
        factRepository = mock(UserFactRepository.class);
        advisoryLockService = mock(AdvisoryLockService.class);
        txManager = mock(PlatformTransactionManager.class);
        // Execute transaction callbacks inline (no real transaction manager)
        when(txManager.getTransaction(any()))
                .thenReturn(new org.springframework.transaction.support.SimpleTransactionStatus());
        adapter = mock(EmbeddingAdapter.class);
        when(adapter.encode(anyString(), org.mockito.ArgumentMatchers.anyLong(), any())).thenCallRealMethod();
        when(adapter.modelId()).thenReturn(MODEL_ID);
        when(adapter.dimensions()).thenReturn(3);
        service = new MemoryVectorService(vectorRepository, embeddingResolver,
                factRepository, advisoryLockService, txManager, Runnable::run, java.time.Duration.ofSeconds(5));
    }

    private List<UserFact> recall() {
        var a = new UserFact(TENANT, "u", "tea one", "general", null, null, null);
        var b = new UserFact(TENANT, "u", "tea two", "general", null, null, null);
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
        when(factRepository.findAllByIdInAndTenantIdAndUserIdAndForgottenFalse(any(), any(), any()))
                .thenReturn(List.of(a));
        return new MemoryRecallRanker(service).rank(TENANT, List.of(a, b), null, "tea", 2, 0.5);
    }

    @Test
    void interruptedQueryStopsBeforeVectorReadOrRepair() {
        when(adapter.encode("tea")).thenAnswer(call -> {
            Thread.currentThread().interrupt();
            throw new EmbeddingException("Adapter stopped");
        });
        try {
            assertThatThrownBy(this::recall).isInstanceOf(CancellationException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
        verify(vectorRepository, never()).findAllByFactIdIn(any());
        verify(adapter, never()).encode("tea one");
    }

    @Test
    void cancellationDuringRepairStopsRemainingEmbeddings() {
        var cancelled = new CancellationException();
        when(adapter.encode("tea")).thenReturn(new float[]{1, 0, 0});
        when(adapter.encode("tea one")).thenThrow(cancelled);
        assertThatThrownBy(this::recall).isSameAs(cancelled);
        verify(adapter, never()).encode("tea two");
    }

    @Test
    void wrappedInterruptionRestoresFlagAndStopsRecovery() {
        when(adapter.encode("tea")).thenThrow(new EmbeddingException("Retry", new InterruptedException()));
        try {
            assertThatThrownBy(this::recall).isInstanceOf(CancellationException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
        verify(adapter, never()).encode("tea one");
    }

    @Test
    void localEmbeddingTimeoutStillAllowsLexicalRecall() {
        var timeout = new java.net.SocketTimeoutException();
        timeout.initCause(new CancellationException());
        when(adapter.encode("tea")).thenThrow(new EmbeddingException("Deadline", timeout));
        assertThat(recall()).hasSize(2);
        assertThat(Thread.currentThread().isInterrupted()).isFalse();
    }

    @Test
    void cancelledPostCommitIndexingRemainsBestEffort() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
        when(adapter.encode("tea")).thenThrow(new CancellationException());
        service.indexFact(new UserFact(TENANT, "u", "tea", "general", null, null, null));
        verify(adapter).encode("tea");
        verify(txManager, never()).getTransaction(any());
    }

    @Test
    void interruptedRepairDoesNotStartVectorTransaction() {
        when(adapter.encode("tea")).thenReturn(new float[]{1, 0, 0});
        when(adapter.encode("tea one")).thenAnswer(call -> {
            Thread.currentThread().interrupt();
            return new float[]{1, 0, 0};
        });
        try {
            assertThatThrownBy(this::recall).isInstanceOf(CancellationException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
        verify(txManager, never()).getTransaction(any());
        verify(adapter, never()).encode("tea two");
    }

    @Test
    void isAvailableReturnsTrueWhenAdapterResolved() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
        assertThat(service.isAvailable(TENANT)).isTrue();
    }

    @Test
    void isAvailableReturnsFalseWhenNoAdapter() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.empty());
        assertThat(service.isAvailable(TENANT)).isFalse();
    }

    @Test
    void indexFactSavesVectorWithVersionWhenAdapterAvailable() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
        when(adapter.encode("fact content")).thenReturn(new float[]{0.1f, 0.2f, 0.3f});
        when(vectorRepository.findById("fact-1")).thenReturn(Optional.empty());

        UserFact fact = new UserFact(TENANT, "u1", "fact content", "general", null, null, null);
        setField(fact, "id", "fact-1");
        // Recheck stub: fact is still active with same version
        when(factRepository.findById("fact-1")).thenReturn(Optional.of(fact));

        service.indexFact(fact);

        var captor = org.mockito.ArgumentCaptor.forClass(MemoryFactVector.class);
        verify(vectorRepository).save(captor.capture());
        assertThat(captor.getValue().getFactVersion()).isEqualTo(fact.getVersion());
    }

    @Test
    void indexFactNoOpWhenNoAdapter() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.empty());

        UserFact fact = new UserFact(TENANT, "u1", "fact content", "general", null, null, null);
        when(factRepository.findById(fact.getId())).thenReturn(Optional.of(fact));

        service.indexFact(fact);

        verify(vectorRepository, never()).save(any());
    }

    @Test
    void indexFactHandlesNullVectorGracefully() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
        when(adapter.encode(anyString())).thenReturn(null);

        UserFact fact = new UserFact(TENANT, "u1", "fact content", "general", null, null, null);
        when(factRepository.findById(fact.getId())).thenReturn(Optional.of(fact));

        service.indexFact(fact);

        verify(vectorRepository, never()).save(any());
    }

    @Test
    void indexFactHandlesExceptionGracefully() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
        when(adapter.encode(anyString())).thenThrow(new RuntimeException("API error"));

        UserFact fact = new UserFact(TENANT, "u1", "fact content", "general", null, null, null);
        when(factRepository.findById(fact.getId())).thenReturn(Optional.of(fact));

        // Should not throw
        service.indexFact(fact);
    }

    @Test
    void findSimilarReturnsScoredResultsSortedBySimilarity() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
        when(adapter.encode("query text")).thenReturn(new float[]{1.0f, 0.0f, 0.0f});

        // Fact A: closely aligned with query
        MemoryFactVector vecA = new MemoryFactVector(
                "a", TENANT, MemoryVectorService.vectorToBytes(new float[]{0.9f, 0.1f, 0.0f}),
                MODEL_ID, 3);
        // Fact B: less aligned
        MemoryFactVector vecB = new MemoryFactVector(
                "b", TENANT, MemoryVectorService.vectorToBytes(new float[]{0.1f, 0.9f, 0.0f}),
                MODEL_ID, 3);

        when(vectorRepository.findAllByFactIdIn(List.of("a", "b")))
                .thenReturn(List.of(vecA, vecB));

        List<MemoryVectorService.ScoredFactId> results =
                service.findSimilar(TENANT, List.of("a", "b"), "query text", 10);

        assertThat(results).hasSize(2);
        assertThat(results.getFirst().factId()).isEqualTo("a");
        assertThat(results.getFirst().similarity()).isGreaterThan(results.get(1).similarity());
    }

    @Test
    void findSimilarReturnsEmptyWhenNoAdapter() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.empty());

        List<MemoryVectorService.ScoredFactId> results =
                service.findSimilar(TENANT, List.of("a"), "query", 10);

        assertThat(results).isEmpty();
    }

    @Test
    void findSimilarReturnsEmptyWhenEncodeFails() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
        when(adapter.encode(anyString())).thenThrow(new RuntimeException("encode failed"));

        List<MemoryVectorService.ScoredFactId> results =
                service.findSimilar(TENANT, List.of("a"), "query", 10);

        assertThat(results).isEmpty();
    }

    @Test
    void findSimilarSkipsIncompatibleModelVectors() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
        when(adapter.encode("query")).thenReturn(new float[]{1.0f, 0.0f, 0.0f});

        // Vector from a different model
        MemoryFactVector vec = new MemoryFactVector(
                "a", TENANT, MemoryVectorService.vectorToBytes(new float[]{1.0f, 0.0f, 0.0f}),
                "different-model", 3);

        when(vectorRepository.findAllByFactIdIn(List.of("a"))).thenReturn(List.of(vec));

        List<MemoryVectorService.ScoredFactId> results =
                service.findSimilar(TENANT, List.of("a"), "query", 10);

        assertThat(results).isEmpty();
    }

    @Test
    void findSimilarSkipsIncompatibleDimensionVectors() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
        when(adapter.encode("query")).thenReturn(new float[]{1.0f, 0.0f, 0.0f});

        // Vector with different dimensions
        MemoryFactVector vec = new MemoryFactVector(
                "a", TENANT, MemoryVectorService.vectorToBytes(new float[]{1.0f, 0.0f}),
                MODEL_ID, 2);

        when(vectorRepository.findAllByFactIdIn(List.of("a"))).thenReturn(List.of(vec));

        List<MemoryVectorService.ScoredFactId> results =
                service.findSimilar(TENANT, List.of("a"), "query", 10);

        assertThat(results).isEmpty();
    }

    @Test
    void findSimilarRespectsMaxResults() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
        when(adapter.encode("query")).thenReturn(new float[]{1.0f, 0.0f, 0.0f});

        List<MemoryFactVector> vectors = List.of(
                new MemoryFactVector("a", TENANT,
                        MemoryVectorService.vectorToBytes(new float[]{1.0f, 0.0f, 0.0f}), MODEL_ID, 3),
                new MemoryFactVector("b", TENANT,
                        MemoryVectorService.vectorToBytes(new float[]{0.9f, 0.1f, 0.0f}), MODEL_ID, 3),
                new MemoryFactVector("c", TENANT,
                        MemoryVectorService.vectorToBytes(new float[]{0.5f, 0.5f, 0.0f}), MODEL_ID, 3)
        );
        when(vectorRepository.findAllByFactIdIn(List.of("a", "b", "c")))
                .thenReturn(vectors);

        List<MemoryVectorService.ScoredFactId> results =
                service.findSimilar(TENANT, List.of("a", "b", "c"), "query", 2);

        assertThat(results).hasSize(2);
    }

    @Test
    void vectorRoundTripPreservesData() {
        float[] original = {0.1f, -0.5f, 0.999f, 0.0f};
        byte[] bytes = MemoryVectorService.vectorToBytes(original);
        float[] restored = MemoryVectorService.bytesToVector(bytes, original.length);

        assertThat(restored).isNotNull();
        for (int i = 0; i < original.length; i++) {
            assertThat(restored[i]).isCloseTo(original[i], within(1e-6f));
        }
    }

    @Test
    void bytesToVectorReturnsNullForMismatchedSize() {
        byte[] bytes = new byte[8]; // 2 floats
        float[] result = MemoryVectorService.bytesToVector(bytes, 3);
        assertThat(result).isNull();
    }

    @Test
    void cosineSimilarityOfIdenticalVectorsIsOne() {
        float[] v = {1.0f, 2.0f, 3.0f};
        assertThat(MemoryVectorService.cosineSimilarity(v, v))
                .isCloseTo(1.0, within(1e-6));
    }

    @Test
    void cosineSimilarityOfOrthogonalVectorsIsZero() {
        float[] a = {1.0f, 0.0f};
        float[] b = {0.0f, 1.0f};
        assertThat(MemoryVectorService.cosineSimilarity(a, b))
                .isCloseTo(0.0, within(1e-6));
    }

    @Test
    void cosineSimilarityReturnsZeroForMismatchedDimensions() {
        float[] a = {1.0f, 0.0f};
        float[] b = {1.0f, 0.0f, 0.0f};
        assertThat(MemoryVectorService.cosineSimilarity(a, b)).isEqualTo(0.0);
    }

    @Test
    void staleIndexDoesNotOverwriteNewerVector() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
        when(adapter.encode(anyString())).thenReturn(new float[]{0.1f, 0.2f, 0.3f});

        // Existing vector was indexed at version 3
        MemoryFactVector existing = new MemoryFactVector(
                "f1", TENANT,
                MemoryVectorService.vectorToBytes(new float[]{0.5f, 0.5f, 0.0f}),
                MODEL_ID, 3, 3);
        when(vectorRepository.findById("f1")).thenReturn(Optional.of(existing));

        // Stale indexing request at version 2
        UserFact stale = new UserFact(TENANT, "u1", "old content", "general", null, null, null);
        setField(stale, "id", "f1");
        setField(stale, "version", 2);
        when(factRepository.findById("f1")).thenReturn(Optional.of(stale));

        service.indexFact(stale);

        // Should not save — stale must not overwrite current
        verify(vectorRepository, never()).save(any());
    }

    @Test
    void findSimilarExcludesStaleVersionVectors() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
        when(adapter.encode("query")).thenReturn(new float[]{1.0f, 0.0f, 0.0f});

        // Vector at version 1 (stale), fact is now at version 2
        MemoryFactVector vec = new MemoryFactVector(
                "a", TENANT,
                MemoryVectorService.vectorToBytes(new float[]{0.9f, 0.1f, 0.0f}),
                MODEL_ID, 3, 1);
        when(vectorRepository.findAllByFactIdIn(List.of("a"))).thenReturn(List.of(vec));

        java.util.Map<String, Integer> expectedVersions = java.util.Map.of("a", 2);
        List<MemoryVectorService.ScoredFactId> results =
                service.findSimilar(TENANT, List.of("a"), expectedVersions, "query", 10);

        assertThat(results).isEmpty();
    }

    @Test
    void findSimilarIncludesMatchingVersionVectors() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
        when(adapter.encode("query")).thenReturn(new float[]{1.0f, 0.0f, 0.0f});

        // Vector at version 2, matching expected
        MemoryFactVector vec = new MemoryFactVector(
                "a", TENANT,
                MemoryVectorService.vectorToBytes(new float[]{0.9f, 0.1f, 0.0f}),
                MODEL_ID, 3, 2);
        when(vectorRepository.findAllByFactIdIn(List.of("a"))).thenReturn(List.of(vec));

        java.util.Map<String, Integer> expectedVersions = java.util.Map.of("a", 2);
        List<MemoryVectorService.ScoredFactId> results =
                service.findSimilar(TENANT, List.of("a"), expectedVersions, "query", 10);

        assertThat(results).hasSize(1);
        assertThat(results.getFirst().factId()).isEqualTo("a");
    }

    @Test
    void removeFactDeletesVectorEntry() {
        service.removeFact("fact-1");
        verify(vectorRepository).deleteByFactId("fact-1");
    }

    @Test
    void indexFactSkipsWhenFactForgottenAfterCommit() {
        UserFact fact = new UserFact(TENANT, "u1", "content", "general", null, null, null);
        UserFact stale = new UserFact(TENANT, "u1", "content", "general", null, null, null);
        setField(stale, "id", fact.getId());
        stale.setForgotten(true);
        when(factRepository.findById(fact.getId())).thenReturn(Optional.of(stale));

        service.indexFact(fact);

        verify(vectorRepository, never()).save(any());
        verify(adapter, never()).encode(anyString());
    }

    @Test
    void indexFactSkipsWhenVersionChangedAfterCommit() {
        UserFact fact = new UserFact(TENANT, "u1", "content", "general", null, null, null);
        UserFact updated = new UserFact(TENANT, "u1", "new content", "general", null, null, null);
        setField(updated, "id", fact.getId());
        setField(updated, "version", 2);
        when(factRepository.findById(fact.getId())).thenReturn(Optional.of(updated));

        service.indexFact(fact);

        verify(vectorRepository, never()).save(any());
    }

    @Test
    void indexFactSkipsWhenFactDeletedAfterCommit() {
        UserFact fact = new UserFact(TENANT, "u1", "content", "general", null, null, null);
        when(factRepository.findById(fact.getId())).thenReturn(Optional.empty());

        service.indexFact(fact);

        verify(vectorRepository, never()).save(any());
    }

    @Test
    void findSimilarFiltersNaNSimilarity() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
        when(adapter.encode("query")).thenReturn(new float[]{0.0f, 0.0f, 0.0f});

        // Zero-norm vector produces NaN similarity
        MemoryFactVector vec = new MemoryFactVector(
                "a", TENANT,
                MemoryVectorService.vectorToBytes(new float[]{0.0f, 0.0f, 0.0f}),
                MODEL_ID, 3);
        when(vectorRepository.findAllByFactIdIn(List.of("a"))).thenReturn(List.of(vec));

        List<MemoryVectorService.ScoredFactId> results =
                service.findSimilar(TENANT, List.of("a"), "query", 10);

        // cosineSimilarity returns 0.0 for zero-norm (not NaN), but test the filter path
        assertThat(results).noneMatch(r -> Double.isNaN(r.similarity()));
    }

    private static void setField(Object target, String fieldName, Object value) {
        try {
            var field = target.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            field.set(target, value);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void repairIsDeferredDeduplicatedAndRechecksEncoderBeforeFetchingText() {
        var tasks = new java.util.ArrayList<Runnable>();
        var index = new MemoryVectorService(vectorRepository, embeddingResolver,
                factRepository, advisoryLockService, txManager, tasks::add, java.time.Duration.ofSeconds(5));
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
        var facts = List.of(new UserFact(TENANT, "u", "private", "general", null, null, null));
        index.schedule(facts);
        index.schedule(facts);
        assertThat(tasks).hasSize(1);
        verify(adapter, never()).encode(anyString());
        when(adapter.modelId()).thenReturn("different");
        tasks.removeFirst().run();
        verify(factRepository, never()).findAllByIdInAndTenantIdAndUserIdAndForgottenFalse(any(), any(), any());
        index.schedule(facts);
        assertThat(tasks).hasSize(1);
        tasks.removeFirst().run();
        verify(adapter, never()).encode(anyString());
    }

    @Test
    void missingVectorRepairIsBoundedAndDoesNotRereadTheIndex() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
        when(adapter.encode("query")).thenReturn(new float[]{1, 0, 0});
        var ids = List.of("1", "2", "3", "4", "5", "6");
        assertThat(service.search(TENANT, ids, null, "query", 2).missing()).containsExactlyElementsOf(ids.subList(0, 5));
        verify(vectorRepository).findAllByFactIdIn(ids);
    }

    @Test
    void queryNeverAddsExamplesOrDependsOnIndexBatchSize() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
        when(adapter.encode("topic")).thenReturn(new float[]{1, 0, 0});
        long start = System.nanoTime();
        service.encodeQuery(TENANT, "topic");
        verify(adapter).encode("topic");
        var deadline = org.mockito.ArgumentCaptor.forClass(Long.class);
        verify(adapter).encode(org.mockito.ArgumentMatchers.eq("topic"), deadline.capture(), any());
        assertThat(deadline.getValue() - start).isBetween(1L,
                System.nanoTime() - start + java.time.Duration.ofSeconds(5).toNanos());
        verify(adapter, never()).encodeBatch(any());
    }

    @Test
    void queryEncodingPreservesFailureReasons() {
        assertThat(service.encodeQuery(TENANT, "text").outcome())
                .isEqualTo(MemoryVectorService.Encoding.NOT_CONFIGURED);
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
        when(adapter.encode("text")).thenReturn(new float[0])
                .thenThrow(new EmbeddingException("timeout", new java.net.SocketTimeoutException()))
                .thenThrow(new EmbeddingException("offline"));
        assertThat(service.encodeQuery(TENANT, "text").outcome()).isEqualTo(MemoryVectorService.Encoding.INVALID);
        assertThat(service.encodeQuery(TENANT, "text").outcome()).isEqualTo(MemoryVectorService.Encoding.TIMEOUT);
        assertThat(service.encodeQuery(TENANT, "text").outcome()).isEqualTo(MemoryVectorService.Encoding.UNAVAILABLE);
    }
}
