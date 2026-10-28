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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.embedding.EmbeddingAdapter;
import ai.evacortex.nyravio.embedding.EmbeddingAdapterResolver;
import ai.evacortex.nyravio.embedding.EmbeddingException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

@ExtendWith(MockitoExtension.class)
class VectorSearchServiceTest {

    private static final String TENANT_ID = "test-tenant";
    private static final String USER_ID = "user-1";

    @Mock private EmbeddingAdapterResolver embeddingAdapterResolver;
    @Mock private DocumentChunkRepository documentChunkRepository;
    @Mock private CorpusRepository corpusRepository;
    @Mock private EmbeddingAdapter embeddingAdapter;

    private VectorSearchService service;

    @BeforeEach
    void setUp() {
        service = new VectorSearchService(
                embeddingAdapterResolver, documentChunkRepository, corpusRepository);
    }

    @Test
    void isAvailable_trueWhenAdapterConfigured() {
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.of(embeddingAdapter));
        assertThat(service.isAvailable(TENANT_ID)).isTrue();
    }

    @Test
    void isAvailable_falseWhenAdapterNotConfigured() {
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.empty());
        assertThat(service.isAvailable(TENANT_ID)).isFalse();
    }

    @Test
    void search_returnsEmpty_whenAdapterNotConfigured() {
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.empty());

        List<VectorSearchResult> results = service.search(
                TENANT_ID, USER_ID, "test query", null, 10);
        assertThat(results).isEmpty();
    }

    @Test
    void search_returnsEmpty_whenQueryEncodingFails() {
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.of(embeddingAdapter));
        when(embeddingAdapter.encode("test query"))
                .thenThrow(new EmbeddingException("Service unavailable"));

        List<VectorSearchResult> results = service.search(
                TENANT_ID, USER_ID, "test query", null, 10);
        assertThat(results).isEmpty();
    }

    @Test
    void search_returnsEmpty_whenNoAccessibleCorpora() {
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.of(embeddingAdapter));
        when(embeddingAdapter.encode("test query"))
                .thenReturn(new float[]{0.1f, 0.2f});
        when(corpusRepository.findAllByTenantIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                eq(TENANT_ID), eq(CorpusScope.TENANT_SHARED), any()))
                .thenReturn(new PageImpl<>(List.of()));
        when(corpusRepository.findAllByTenantIdAndOwnerIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                eq(TENANT_ID), eq(USER_ID), eq(CorpusScope.USER_PRIVATE), any()))
                .thenReturn(new PageImpl<>(List.of()));

        List<VectorSearchResult> results = service.search(
                TENANT_ID, USER_ID, "test query", null, 10);
        assertThat(results).isEmpty();
    }

    @Test
    void search_returnsResults_withSimilarityAboveThreshold() {
        float[] queryVec = {0.1f, 0.2f, 0.3f};
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.of(embeddingAdapter));
        when(embeddingAdapter.encode("test query")).thenReturn(queryVec);

        // Specific corpus search
        Corpus corpus = createCorpus("corpus-1");
        when(corpusRepository.findByIdAndTenantId("corpus-1", TENANT_ID))
                .thenReturn(Optional.of(corpus));

        Object[] row = createResultRow("chunk-1", "file-1", "corpus-1", 0,
                "relevant text", 0.85);
        when(documentChunkRepository.findSimilarChunks(
                eq(TENANT_ID), eq(List.of("corpus-1")), any(), eq(10)))
                .thenReturn(List.<Object[]>of(row));

        List<VectorSearchResult> results = service.search(
                TENANT_ID, USER_ID, "test query", "corpus-1", 10);

        assertThat(results).hasSize(1);
        assertThat(results.get(0).textContent()).isEqualTo("relevant text");
        assertThat(results.get(0).similarity()).isEqualTo(0.85);
    }

    @Test
    void search_filtersOutLowSimilarity() {
        float[] queryVec = {0.1f, 0.2f, 0.3f};
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.of(embeddingAdapter));
        when(embeddingAdapter.encode("test query")).thenReturn(queryVec);

        Corpus corpus = createCorpus("corpus-1");
        when(corpusRepository.findByIdAndTenantId("corpus-1", TENANT_ID))
                .thenReturn(Optional.of(corpus));

        Object[] highSim = createResultRow("c1", "f1", "corpus-1", 0, "good", 0.8);
        Object[] lowSim = createResultRow("c2", "f1", "corpus-1", 1, "bad", 0.1);
        when(documentChunkRepository.findSimilarChunks(
                eq(TENANT_ID), eq(List.of("corpus-1")), any(), eq(10)))
                .thenReturn(List.<Object[]>of(highSim, lowSim));

        List<VectorSearchResult> results = service.search(
                TENANT_ID, USER_ID, "test query", "corpus-1", 10);

        assertThat(results).hasSize(1);
        assertThat(results.get(0).chunkId()).isEqualTo("c1");
    }

    @Test
    void search_returnsEmpty_whenCorpusNotFound() {
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.of(embeddingAdapter));
        when(embeddingAdapter.encode("test query"))
                .thenReturn(new float[]{0.1f, 0.2f});
        when(corpusRepository.findByIdAndTenantId("nonexistent", TENANT_ID))
                .thenReturn(Optional.empty());

        List<VectorSearchResult> results = service.search(
                TENANT_ID, USER_ID, "test query", "nonexistent", 10);
        assertThat(results).isEmpty();
        verify(documentChunkRepository, never())
                .findSimilarChunks(any(), anyList(), any(), anyInt());
    }

    @Test
    void search_capsMaxResultsAt50() {
        float[] queryVec = {0.1f, 0.2f};
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.of(embeddingAdapter));
        when(embeddingAdapter.encode("test query")).thenReturn(queryVec);

        Corpus corpus = createCorpus("corpus-1");
        when(corpusRepository.findByIdAndTenantId("corpus-1", TENANT_ID))
                .thenReturn(Optional.of(corpus));
        when(documentChunkRepository.findSimilarChunks(
                eq(TENANT_ID), eq(List.of("corpus-1")), any(), eq(50)))
                .thenReturn(List.of());

        service.search(TENANT_ID, USER_ID, "test query", "corpus-1", 100);

        verify(documentChunkRepository).findSimilarChunks(
                eq(TENANT_ID), eq(List.of("corpus-1")), any(), eq(50));
    }

    // --- Project scope (spec §7.2) ---

    @Test
    void resolveAccessibleCorpusIds_globalScope_tenantSharedPlusUserPrivate() {
        Corpus shared = new Corpus(TENANT_ID, null, null,
                "Shared", null, CorpusScope.TENANT_SHARED);
        Corpus userPrivate = new Corpus(TENANT_ID, USER_ID, null,
                "Private", null, CorpusScope.USER_PRIVATE);

        when(corpusRepository.findAllByTenantIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                eq(TENANT_ID), eq(CorpusScope.TENANT_SHARED), any()))
                .thenReturn(new PageImpl<>(List.of(shared)));
        when(corpusRepository.findAllByTenantIdAndOwnerIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                eq(TENANT_ID), eq(USER_ID), eq(CorpusScope.USER_PRIVATE), any()))
                .thenReturn(new PageImpl<>(List.of(userPrivate)));

        List<String> ids = service.resolveAccessibleCorpusIds(
                TENANT_ID, USER_ID, null);

        assertThat(ids).containsExactly(shared.getId(), userPrivate.getId());
    }

    @Test
    void resolveAccessibleCorpusIds_projectScope_tenantSharedPlusProjectPrivate() {
        String projectId = "proj-1";
        Corpus shared = new Corpus(TENANT_ID, null, null,
                "Shared", null, CorpusScope.TENANT_SHARED);
        Corpus projectPrivate = new Corpus(TENANT_ID, null, projectId,
                "Project Docs", null, CorpusScope.PROJECT_PRIVATE);

        when(corpusRepository.findAllByTenantIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                eq(TENANT_ID), eq(CorpusScope.TENANT_SHARED), any()))
                .thenReturn(new PageImpl<>(List.of(shared)));
        when(corpusRepository.findAllByTenantIdAndProjectIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                eq(TENANT_ID), eq(projectId), eq(CorpusScope.PROJECT_PRIVATE), any()))
                .thenReturn(new PageImpl<>(List.of(projectPrivate)));

        List<String> ids = service.resolveAccessibleCorpusIds(
                TENANT_ID, USER_ID, projectId);

        assertThat(ids).containsExactly(shared.getId(), projectPrivate.getId());
    }

    @Test
    void resolveAccessibleCorpusIds_projectScope_excludesUserPrivate() {
        String projectId = "proj-1";
        Corpus shared = new Corpus(TENANT_ID, null, null,
                "Shared", null, CorpusScope.TENANT_SHARED);

        when(corpusRepository.findAllByTenantIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                eq(TENANT_ID), eq(CorpusScope.TENANT_SHARED), any()))
                .thenReturn(new PageImpl<>(List.of(shared)));
        when(corpusRepository.findAllByTenantIdAndProjectIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                eq(TENANT_ID), eq(projectId), eq(CorpusScope.PROJECT_PRIVATE), any()))
                .thenReturn(new PageImpl<>(List.of()));

        List<String> ids = service.resolveAccessibleCorpusIds(
                TENANT_ID, USER_ID, projectId);

        // Only tenant-shared; user-private MUST NOT be included in project scope
        assertThat(ids).containsExactly(shared.getId());
        verify(corpusRepository, never())
                .findAllByTenantIdAndOwnerIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                        any(), any(), eq(CorpusScope.USER_PRIVATE), any());
    }

    @Test
    void resolveAccessibleCorpusIds_deduplicates() {
        // Same corpus ID from two sources should appear once
        Corpus shared = new Corpus(TENANT_ID, null, null,
                "Shared", null, CorpusScope.TENANT_SHARED);

        when(corpusRepository.findAllByTenantIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                eq(TENANT_ID), eq(CorpusScope.TENANT_SHARED), any()))
                .thenReturn(new PageImpl<>(List.of(shared, shared)));
        when(corpusRepository.findAllByTenantIdAndOwnerIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                eq(TENANT_ID), eq(USER_ID), eq(CorpusScope.USER_PRIVATE), any()))
                .thenReturn(new PageImpl<>(List.of()));

        List<String> ids = service.resolveAccessibleCorpusIds(
                TENANT_ID, USER_ID, null);

        assertThat(ids).containsExactly(shared.getId());
    }

    @Test
    void resolveAccessibleCorpora_returnsFullEntities() {
        Corpus shared = new Corpus(TENANT_ID, null, null,
                "Shared KB", null, CorpusScope.TENANT_SHARED);
        Corpus userPrivate = new Corpus(TENANT_ID, USER_ID, null,
                "My Notes", null, CorpusScope.USER_PRIVATE);

        when(corpusRepository.findAllByTenantIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                eq(TENANT_ID), eq(CorpusScope.TENANT_SHARED), any()))
                .thenReturn(new PageImpl<>(List.of(shared)));
        when(corpusRepository.findAllByTenantIdAndOwnerIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                eq(TENANT_ID), eq(USER_ID), eq(CorpusScope.USER_PRIVATE), any()))
                .thenReturn(new PageImpl<>(List.of(userPrivate)));

        List<Corpus> corpora = service.resolveAccessibleCorpora(
                TENANT_ID, USER_ID, null);

        assertThat(corpora).hasSize(2);
        assertThat(corpora.get(0).getName()).isEqualTo("Shared KB");
        assertThat(corpora.get(1).getName()).isEqualTo("My Notes");
    }

    private Corpus createCorpus(String id) {
        return new Corpus(TENANT_ID, USER_ID, null,
                "Test Corpus", null, CorpusScope.USER_PRIVATE);
    }

    private Object[] createResultRow(String id, String fileId, String corpusId,
                                     int chunkIndex, String textContent,
                                     double similarity) {
        return new Object[]{
                id,                          // 0: id
                TENANT_ID,                   // 1: tenant_id
                fileId,                      // 2: file_id
                corpusId,                    // 3: corpus_id
                "ingest-job-1",              // 4: ingest_job_id
                chunkIndex,                  // 5: chunk_index
                textContent,                 // 6: text_content
                0,                           // 7: char_offset
                textContent.length(),        // 8: char_length
                null,                        // 9: embedding
                Instant.now(),               // 10: created_at
                BigDecimal.valueOf(similarity) // 11: similarity
        };
    }
}
