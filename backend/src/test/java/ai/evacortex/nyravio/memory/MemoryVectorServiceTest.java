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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.embedding.EmbeddingAdapter;
import ai.evacortex.nyravio.embedding.EmbeddingAdapterResolver;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class MemoryVectorServiceTest {

    private static final String TENANT = "t1";

    @Mock private MemoryFactVectorRepository vectorRepository;
    @Mock private EmbeddingAdapterResolver embeddingResolver;
    @Mock private EmbeddingAdapter embeddingAdapter;
    @Mock private UserFactRepository factRepository;

    private MemoryVectorService service;

    @BeforeEach
    void setUp() {
        service = new MemoryVectorService(vectorRepository, embeddingResolver, factRepository);
    }

    // ── Availability ────────────────────────────────────────────────────

    @Test
    void isAvailable_adapterPresent_returnsTrue() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(embeddingAdapter));
        assertThat(service.isAvailable(TENANT)).isTrue();
    }

    @Test
    void isAvailable_adapterAbsent_returnsFalse() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.empty());
        assertThat(service.isAvailable(TENANT)).isFalse();
    }

    // ── Indexing ────────────────────────────────────────────────────────

    @Test
    void indexFact_noAdapter_doesNothing() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.empty());
        UserFact fact = testFact("f1", "User likes Java");
        service.indexFact(fact);
        verify(vectorRepository, never()).save(any());
    }

    @Test
    void indexFact_withAdapter_storesVector() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(embeddingAdapter));
        when(embeddingAdapter.encode("User likes Java"))
                .thenReturn(new float[]{0.1f, 0.2f, 0.3f});
        when(vectorRepository.findById("f1")).thenReturn(Optional.empty());

        UserFact fact = testFact("f1", "User likes Java");
        service.indexFact(fact);

        verify(vectorRepository).save(any(MemoryFactVector.class));
    }

    @Test
    void indexFact_encodingFails_logsAndContinues() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(embeddingAdapter));
        when(embeddingAdapter.encode(any())).thenThrow(new RuntimeException("API error"));

        UserFact fact = testFact("f1", "User likes Java");
        service.indexFact(fact);

        verify(vectorRepository, never()).save(any());
    }

    @Test
    void indexFact_matchingVersion_indexesSuccessfully() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(embeddingAdapter));
        when(embeddingAdapter.encode("User likes Java"))
                .thenReturn(new float[]{0.1f, 0.2f, 0.3f});
        when(vectorRepository.findById("f1")).thenReturn(Optional.empty());

        UserFact fact = testFactWithVersion("f1", "User likes Java", 3);
        when(factRepository.findById("f1")).thenReturn(Optional.of(fact));

        service.indexFact(fact, 3);

        verify(vectorRepository).save(any(MemoryFactVector.class));
    }

    @Test
    void indexFact_outdatedVersion_skipsIndexing() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(embeddingAdapter));

        UserFact fact = testFactWithVersion("f1", "User likes Java", 1);
        UserFact currentFact = testFactWithVersion("f1", "User likes Kotlin", 2);
        when(factRepository.findById("f1")).thenReturn(Optional.of(currentFact));

        service.indexFact(fact, 1);

        verify(vectorRepository, never()).save(any());
    }

    @Test
    void indexFact_factDeletedBeforeIndex_skipsIndexing() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(embeddingAdapter));

        UserFact fact = testFactWithVersion("f1", "User likes Java", 0);
        when(factRepository.findById("f1")).thenReturn(Optional.empty());

        service.indexFact(fact, 0);

        verify(vectorRepository, never()).save(any());
    }

    @Test
    void indexFact_negativeExpectedVersion_skipsVersionCheck() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(embeddingAdapter));
        when(embeddingAdapter.encode("User likes Java"))
                .thenReturn(new float[]{0.1f, 0.2f, 0.3f});
        when(vectorRepository.findById("f1")).thenReturn(Optional.empty());

        UserFact fact = testFact("f1", "User likes Java");
        service.indexFact(fact, -1);

        verify(factRepository, never()).findById(any());
        verify(vectorRepository).save(any(MemoryFactVector.class));
    }

    // ── Batch indexing ──────────────────────────────────────────────────

    @Test
    void indexFactsBatch_noAdapter_doesNothing() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.empty());
        service.indexFactsBatch(List.of(testFact("f1", "fact")));
        verify(vectorRepository, never()).save(any());
    }

    @Test
    void indexFactsBatch_emptyList_doesNothing() {
        service.indexFactsBatch(List.of());
        verify(embeddingResolver, never()).resolve(any());
    }

    // ── findSimilar ─────────────────────────────────────────────────────

    @Test
    void findSimilar_noAdapter_returnsEmpty() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.empty());

        List<MemoryVectorService.ScoredFactId> result =
                service.findSimilar(TENANT, List.of("f1"), "query", 10);

        assertThat(result).isEmpty();
    }

    @Test
    void findSimilar_noVectors_returnsEmpty() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(embeddingAdapter));
        when(embeddingAdapter.encode("query")).thenReturn(new float[]{1f, 0f, 0f});
        when(vectorRepository.findAllByFactIdIn(any())).thenReturn(List.of());

        List<MemoryVectorService.ScoredFactId> result =
                service.findSimilar(TENANT, List.of("f1"), "query", 10);

        assertThat(result).isEmpty();
    }

    @Test
    void findSimilar_returnsRankedResults() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(embeddingAdapter));
        float[] queryVec = {1f, 0f, 0f};
        when(embeddingAdapter.encode("query")).thenReturn(queryVec);
        when(embeddingAdapter.modelId()).thenReturn("test");

        // f1: exact match direction, f2: orthogonal
        byte[] f1Bytes = MemoryVectorService.vectorToBytes(new float[]{1f, 0f, 0f});
        byte[] f2Bytes = MemoryVectorService.vectorToBytes(new float[]{0f, 1f, 0f});

        MemoryFactVector v1 = new MemoryFactVector("f1", TENANT, f1Bytes, "test", 3);
        MemoryFactVector v2 = new MemoryFactVector("f2", TENANT, f2Bytes, "test", 3);
        when(vectorRepository.findAllByFactIdIn(List.of("f1", "f2")))
                .thenReturn(List.of(v1, v2));

        List<MemoryVectorService.ScoredFactId> result =
                service.findSimilar(TENANT, List.of("f1", "f2"), "query", 10);

        assertThat(result).hasSize(2);
        assertThat(result.getFirst().factId()).isEqualTo("f1");
        assertThat(result.getFirst().similarity()).isCloseTo(1.0, org.assertj.core.data.Offset.offset(0.001));
        assertThat(result.get(1).factId()).isEqualTo("f2");
        assertThat(result.get(1).similarity()).isCloseTo(0.0, org.assertj.core.data.Offset.offset(0.001));
    }

    @Test
    void findSimilar_respectsMaxResults() {
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(embeddingAdapter));
        when(embeddingAdapter.encode("query")).thenReturn(new float[]{1f, 0f});
        when(embeddingAdapter.modelId()).thenReturn("test");

        byte[] bytes = MemoryVectorService.vectorToBytes(new float[]{1f, 0f});
        MemoryFactVector v1 = new MemoryFactVector("f1", TENANT, bytes, "test", 2);
        MemoryFactVector v2 = new MemoryFactVector("f2", TENANT, bytes, "test", 2);
        when(vectorRepository.findAllByFactIdIn(any())).thenReturn(List.of(v1, v2));

        List<MemoryVectorService.ScoredFactId> result =
                service.findSimilar(TENANT, List.of("f1", "f2"), "query", 1);

        assertThat(result).hasSize(1);
    }

    // ── removeFact ──────────────────────────────────────────────────────

    @Test
    void removeFact_deletesVector() {
        service.removeFact("f1");
        verify(vectorRepository).deleteByFactId("f1");
    }

    // ── Vector serialization ────────────────────────────────────────────

    @Test
    void vectorToBytes_roundTrip() {
        float[] original = {0.1f, -0.5f, 1.0f, 0.0f};
        byte[] bytes = MemoryVectorService.vectorToBytes(original);
        float[] restored = MemoryVectorService.bytesToVector(bytes, 4);

        assertThat(restored).isEqualTo(original);
    }

    @Test
    void bytesToVector_wrongSize_returnsNull() {
        float[] result = MemoryVectorService.bytesToVector(new byte[]{1, 2}, 3);
        assertThat(result).isNull();
    }

    @Test
    void bytesToVector_null_returnsNull() {
        assertThat(MemoryVectorService.bytesToVector(null, 3)).isNull();
    }

    // ── Cosine similarity ───────────────────────────────────────────────

    @Test
    void cosineSimilarity_identicalVectors_returnsOne() {
        float[] v = {1f, 2f, 3f};
        assertThat(MemoryVectorService.cosineSimilarity(v, v))
                .isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-6));
    }

    @Test
    void cosineSimilarity_orthogonalVectors_returnsZero() {
        assertThat(MemoryVectorService.cosineSimilarity(
                new float[]{1f, 0f}, new float[]{0f, 1f}))
                .isCloseTo(0.0, org.assertj.core.data.Offset.offset(1e-6));
    }

    @Test
    void cosineSimilarity_oppositeVectors_returnsNegOne() {
        assertThat(MemoryVectorService.cosineSimilarity(
                new float[]{1f, 0f}, new float[]{-1f, 0f}))
                .isCloseTo(-1.0, org.assertj.core.data.Offset.offset(1e-6));
    }

    @Test
    void cosineSimilarity_mismatchedDimensions_returnsZero() {
        assertThat(MemoryVectorService.cosineSimilarity(
                new float[]{1f, 0f}, new float[]{1f, 0f, 0f}))
                .isEqualTo(0.0);
    }

    @Test
    void cosineSimilarity_zeroVector_returnsZero() {
        assertThat(MemoryVectorService.cosineSimilarity(
                new float[]{0f, 0f}, new float[]{1f, 0f}))
                .isEqualTo(0.0);
    }

    // ── Helpers ─────────────────────────────────────────────────────────

    private UserFact testFact(String id, String content) {
        return testFactWithVersion(id, content, 0);
    }

    private UserFact testFactWithVersion(String id, String content, long version) {
        UserFact f = new UserFact(TENANT, "u1", content, "general", null, null, null);
        try {
            var idField = UserFact.class.getDeclaredField("id");
            idField.setAccessible(true);
            idField.set(f, id);
            var versionField = UserFact.class.getDeclaredField("version");
            versionField.setAccessible(true);
            versionField.set(f, version);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
        return f;
    }
}
