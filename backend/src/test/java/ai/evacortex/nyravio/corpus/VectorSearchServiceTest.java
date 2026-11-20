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
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.embedding.EmbeddingAdapter;
import ai.evacortex.nyravio.embedding.EmbeddingAdapterResolver;
import ai.evacortex.nyravio.embedding.EmbeddingException;
import ai.evacortex.nyravio.upload.FileUploadRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;

@ExtendWith(MockitoExtension.class)
class VectorSearchServiceTest {

    private static final String TENANT_ID = "test-tenant";
    private static final String USER_ID = "user-1";

    @Mock private EmbeddingAdapterResolver embeddingAdapterResolver;
    @Mock private VectorIndex vectorIndex;
    @Mock private CorpusRepository corpusRepository;
    @Mock private CorpusBindingRepository corpusBindingRepository;
    @Mock private ai.evacortex.nyravio.project.ProjectAccessPolicy projectAccessPolicy;
    @Mock private FileUploadRepository fileUploadRepository;
    @Mock private EmbeddingAdapter embeddingAdapter;

    private VectorSearchService service;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.lenient().when(projectAccessPolicy.canAccess(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString())).thenReturn(true);
        org.mockito.Mockito.lenient().when(embeddingAdapter.dimensions()).thenReturn(3);
        KnowledgeRetrievalProperties retrievalProps = new KnowledgeRetrievalProperties(
                null, 0, -1.0, 0, 0, null);
        service = new VectorSearchService(
                embeddingAdapterResolver, vectorIndex, corpusRepository,
                corpusBindingRepository, projectAccessPolicy, fileUploadRepository, retrievalProps);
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

        Corpus shared = new Corpus(TENANT_ID, null, null,
                "Shared", null, CorpusScope.TENANT_SHARED);
        when(corpusRepository.findAllByTenantIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                eq(TENANT_ID), eq(CorpusScope.TENANT_SHARED), any()))
                .thenReturn(new PageImpl<>(List.of(shared)));
        when(corpusRepository.findAllByTenantIdAndOwnerIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                eq(TENANT_ID), eq(USER_ID), eq(CorpusScope.USER_PRIVATE), any()))
                .thenReturn(new PageImpl<>(List.of()));

        List<VectorSearchResult> results = service.search(
                TENANT_ID, USER_ID, "test query", null, 10);
        assertThat(results).isEmpty();
    }

    @Test
    void search_returnsEmpty_whenNoAccessibleCorpora() {
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.of(embeddingAdapter));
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

        Corpus corpus = createCorpus();
        when(corpusRepository.findByIdAndTenantId("corpus-1", TENANT_ID))
                .thenReturn(Optional.of(corpus));

        when(vectorIndex.findSimilar(
                eq(TENANT_ID), eq(List.of("corpus-1")), eq(queryVec), eq(10)))
                .thenReturn(List.of(
                        new VectorSearchResult("chunk-1", "file-1", "corpus-1",
                                0, "relevant text", 0.85)));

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

        Corpus corpus = createCorpus();
        when(corpusRepository.findByIdAndTenantId("corpus-1", TENANT_ID))
                .thenReturn(Optional.of(corpus));

        // VectorIndex returns both high and low similarity results
        when(vectorIndex.findSimilar(
                eq(TENANT_ID), eq(List.of("corpus-1")), eq(queryVec), eq(10)))
                .thenReturn(List.of(
                        new VectorSearchResult("c1", "f1", "corpus-1", 0, "good", 0.8),
                        new VectorSearchResult("c2", "f1", "corpus-1", 1, "bad", 0.1)));

        List<VectorSearchResult> results = service.search(
                TENANT_ID, USER_ID, "test query", "corpus-1", 10);

        // Service filters out results below minRelevance threshold
        assertThat(results).hasSize(1);
        assertThat(results.get(0).chunkId()).isEqualTo("c1");
    }

    @Test
    void search_returnsEmpty_whenCorpusNotFound() {
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.of(embeddingAdapter));
        when(corpusRepository.findByIdAndTenantId("nonexistent", TENANT_ID))
                .thenReturn(Optional.empty());

        List<VectorSearchResult> results = service.search(
                TENANT_ID, USER_ID, "test query", "nonexistent", 10);
        assertThat(results).isEmpty();
        verify(vectorIndex, never())
                .findSimilar(any(), anyList(), any(), anyInt());
    }

    @Test
    void search_capsMaxResultsAt50() {
        float[] queryVec = {0.1f, 0.2f};
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.of(embeddingAdapter));
        when(embeddingAdapter.encode("test query")).thenReturn(queryVec);
        when(embeddingAdapter.dimensions()).thenReturn(2);

        Corpus corpus = createCorpus();
        when(corpusRepository.findByIdAndTenantId("corpus-1", TENANT_ID))
                .thenReturn(Optional.of(corpus));
        when(vectorIndex.findSimilar(
                eq(TENANT_ID), eq(List.of("corpus-1")), eq(queryVec), eq(50)))
                .thenReturn(List.of());

        service.search(TENANT_ID, USER_ID, "test query", "corpus-1", 100);

        verify(vectorIndex).findSimilar(
                eq(TENANT_ID), eq(List.of("corpus-1")), eq(queryVec), eq(50));
    }

    // --- Project scope ---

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
    void deniedProjectLeaksNoKnowledgeSources() {
        org.mockito.Mockito.when(projectAccessPolicy.canAccess(
                TENANT_ID, USER_ID, "forbidden-project")).thenReturn(false);
        assertThat(service.resolveAccessibleCorpusIds(
                TENANT_ID, USER_ID, "forbidden-project")).isEmpty();
        verifyNoInteractions(corpusRepository, corpusBindingRepository);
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
        when(corpusBindingRepository.findAllByProjectIdAndTenantId(projectId, TENANT_ID))
                .thenReturn(List.of());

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
        when(corpusBindingRepository.findAllByProjectIdAndTenantId(projectId, TENANT_ID))
                .thenReturn(List.of());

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

    @Test
    void search_deniedForOtherUsersPrivateCorpus() {
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.of(embeddingAdapter));

        Corpus otherUserCorpus = new Corpus(TENANT_ID, "other-user", null,
                "Other User Private", null, CorpusScope.USER_PRIVATE);
        when(corpusRepository.findByIdAndTenantId(otherUserCorpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(otherUserCorpus));

        List<VectorSearchResult> results = service.search(
                TENANT_ID, USER_ID, null, "query",
                otherUserCorpus.getId(), 10);

        assertThat(results).isEmpty();
        verify(vectorIndex, never()).findSimilar(any(), anyList(), any(), anyInt());
    }

    @Test
    void search_deniedForWrongProjectCorpus() {
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.of(embeddingAdapter));

        Corpus projectCorpus = new Corpus(TENANT_ID, null, "proj-A",
                "Project Docs", null, CorpusScope.PROJECT_PRIVATE);
        when(corpusRepository.findByIdAndTenantId(projectCorpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(projectCorpus));

        List<VectorSearchResult> results = service.search(
                TENANT_ID, USER_ID, "proj-B", "query",
                projectCorpus.getId(), 10);

        assertThat(results).isEmpty();
        verify(vectorIndex, never()).findSimilar(any(), anyList(), any(), anyInt());
    }

    @Test
    void search_enrichesResultsWithNames() {
        float[] queryVec = {0.1f, 0.2f, 0.3f};
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.of(embeddingAdapter));
        when(embeddingAdapter.encode("test query")).thenReturn(queryVec);

        Corpus corpus = createCorpus();
        when(corpusRepository.findByIdAndTenantId(corpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(corpus));

        when(vectorIndex.findSimilar(
                eq(TENANT_ID), eq(List.of(corpus.getId())), eq(queryVec), anyInt()))
                .thenReturn(List.of(new VectorSearchResult(
                        "chunk-1", "file-1", corpus.getId(), 0, "text", 0.9)));

        when(corpusRepository.findAllById(any()))
                .thenReturn(List.of(corpus));
        var file = new ai.evacortex.nyravio.upload.FileUpload(
                "file-1", TENANT_ID, USER_ID,
                "report.pdf", "/path/report.pdf", 100L, "application/pdf");
        when(fileUploadRepository.findAllById(any()))
                .thenReturn(List.of(file));

        List<VectorSearchResult> results = service.search(
                TENANT_ID, USER_ID, null, "test query",
                corpus.getId(), 10);

        assertThat(results).hasSize(1);
        assertThat(results.get(0).corpusName()).isEqualTo("Test Corpus");
        assertThat(results.get(0).fileName()).isEqualTo("report.pdf");
    }

    @Test
    void resolveAccessibleCorpusIds_projectScope_includesBoundCorpora() {
        String projectId = "proj-1";
        Corpus shared = new Corpus(TENANT_ID, null, null,
                "Shared", null, CorpusScope.TENANT_SHARED);
        Corpus boundCorpus = new Corpus(TENANT_ID, USER_ID, null,
                "Bound External", null, CorpusScope.USER_PRIVATE);

        when(corpusRepository.findAllByTenantIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                eq(TENANT_ID), eq(CorpusScope.TENANT_SHARED), any()))
                .thenReturn(new PageImpl<>(List.of(shared)));
        when(corpusRepository.findAllByTenantIdAndProjectIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                eq(TENANT_ID), eq(projectId), eq(CorpusScope.PROJECT_PRIVATE), any()))
                .thenReturn(new PageImpl<>(List.of()));

        CorpusBinding binding = new CorpusBinding(
                TENANT_ID, projectId, boundCorpus.getId(), USER_ID);
        when(corpusBindingRepository.findAllByProjectIdAndTenantId(projectId, TENANT_ID))
                .thenReturn(List.of(binding));
        when(corpusRepository.findByIdAndTenantId(boundCorpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(boundCorpus));

        List<String> ids = service.resolveAccessibleCorpusIds(
                TENANT_ID, USER_ID, projectId);

        assertThat(ids).containsExactly(shared.getId(), boundCorpus.getId());
    }

    @Test
    void resolveAccessibleCorpusIds_projectScope_deduplicatesBoundCorpus() {
        String projectId = "proj-1";
        Corpus shared = new Corpus(TENANT_ID, null, null,
                "Shared", null, CorpusScope.TENANT_SHARED);

        when(corpusRepository.findAllByTenantIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                eq(TENANT_ID), eq(CorpusScope.TENANT_SHARED), any()))
                .thenReturn(new PageImpl<>(List.of(shared)));
        when(corpusRepository.findAllByTenantIdAndProjectIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                eq(TENANT_ID), eq(projectId), eq(CorpusScope.PROJECT_PRIVATE), any()))
                .thenReturn(new PageImpl<>(List.of()));

        // Binding points to an already-included shared corpus
        CorpusBinding binding = new CorpusBinding(
                TENANT_ID, projectId, shared.getId(), USER_ID);
        when(corpusBindingRepository.findAllByProjectIdAndTenantId(projectId, TENANT_ID))
                .thenReturn(List.of(binding));

        List<String> ids = service.resolveAccessibleCorpusIds(
                TENANT_ID, USER_ID, projectId);

        // Should NOT duplicate the shared corpus
        assertThat(ids).containsExactly(shared.getId());
    }

    @Test
    void resolveAccessibleCorpusIds_projectScope_skipsDisabledBoundCorpus() {
        String projectId = "proj-1";

        when(corpusRepository.findAllByTenantIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                eq(TENANT_ID), eq(CorpusScope.TENANT_SHARED), any()))
                .thenReturn(new PageImpl<>(List.of()));
        when(corpusRepository.findAllByTenantIdAndProjectIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                eq(TENANT_ID), eq(projectId), eq(CorpusScope.PROJECT_PRIVATE), any()))
                .thenReturn(new PageImpl<>(List.of()));

        Corpus disabledCorpus = new Corpus(TENANT_ID, USER_ID, null,
                "Disabled", null, CorpusScope.USER_PRIVATE);
        disabledCorpus.setEnabled(false);

        CorpusBinding binding = new CorpusBinding(
                TENANT_ID, projectId, disabledCorpus.getId(), USER_ID);
        when(corpusBindingRepository.findAllByProjectIdAndTenantId(projectId, TENANT_ID))
                .thenReturn(List.of(binding));
        when(corpusRepository.findByIdAndTenantId(disabledCorpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(disabledCorpus));

        List<String> ids = service.resolveAccessibleCorpusIds(
                TENANT_ID, USER_ID, projectId);

        assertThat(ids).isEmpty();
    }

    private Corpus createCorpus() {
        return new Corpus(TENANT_ID, USER_ID, null,
                "Test Corpus", null, CorpusScope.USER_PRIVATE);
    }
}
