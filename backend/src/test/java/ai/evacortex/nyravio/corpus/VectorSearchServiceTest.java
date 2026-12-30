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
import ai.evacortex.nyravio.identity.Role;
import java.util.Set;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

@ExtendWith(MockitoExtension.class)
class VectorSearchServiceTest {

    private static final String TENANT_ID = "test-tenant";
    private static final String USER_ID = "user-1";

    @Mock private EmbeddingAdapterResolver embeddingAdapterResolver;
    @Mock private VectorIndex vectorIndex;
    @Mock private CorpusRepository corpusRepository;
    @Mock private CorpusBindingRepository corpusBindingRepository;
    @Mock private ai.evacortex.nyravio.project.ProjectAccessPolicy projectAccessPolicy;
    @Mock private DocumentChunkRepository documentChunkRepository;
    @Mock private EmbeddingAdapter embeddingAdapter;
    @Mock private PlatformTransactionManager transactionManager;
    @Mock private LexicalDocumentSearch lexicalSearch;
    private static final String SPACE = "space-v1";

    private VectorSearchService service;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.lenient().when(projectAccessPolicy.canAccess(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString())).thenReturn(true);
        org.mockito.Mockito.lenient().when(embeddingAdapter.dimensions()).thenReturn(3);
        org.mockito.Mockito.lenient().when(transactionManager.getTransaction(any()))
                .thenAnswer(invocation -> new SimpleTransactionStatus());
        KnowledgeRetrievalProperties retrievalProps = new KnowledgeRetrievalProperties(
                null, 0, -1.0, 0, 0, null, 0);
        org.mockito.Mockito.lenient().when(embeddingAdapter.encode(any(), org.mockito.ArgumentMatchers.anyLong(), any()))
                .thenAnswer(invocation -> embeddingAdapter.encode(invocation.<String>getArgument(0)));
        org.mockito.Mockito.lenient().when(embeddingAdapter.compatibilityKey()).thenReturn(SPACE);
        org.mockito.Mockito.lenient().when(documentChunkRepository.findCompatibleChunk(any(), anyList(), eq(SPACE), any()))
                .thenReturn(List.of("compatible"));
        org.mockito.Mockito.lenient().when(lexicalSearch.search(any(), anyList(), any(), anyInt(), anyInt()))
                .thenReturn(new LexicalDocumentSearch.Candidates(List.of(), false));
        service = new VectorSearchService(
                java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor(),
                embeddingAdapterResolver, vectorIndex, corpusRepository,
                corpusBindingRepository, projectAccessPolicy, new CorpusAccessPolicy(projectAccessPolicy),
                documentChunkRepository, retrievalProps, transactionManager, lexicalSearch);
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

        when(corpusRepository.findAllByTenantIdAndScopeAndEnabledTrue(
                TENANT_ID, CorpusScope.TENANT_SHARED)).thenReturn(List.of(createCorpus()));
        when(embeddingAdapterResolver.resolve(TENANT_ID)).thenReturn(Optional.empty());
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
        when(corpusRepository.findAllByTenantIdAndScopeAndEnabledTrue(
                TENANT_ID, CorpusScope.TENANT_SHARED))
                .thenReturn(List.of(shared));
        when(corpusRepository.findAllByTenantIdAndOwnerIdAndScopeAndEnabledTrue(
                TENANT_ID, USER_ID, CorpusScope.USER_PRIVATE))
                .thenReturn(List.of());

        List<VectorSearchResult> results = service.search(
                TENANT_ID, USER_ID, "test query", null, 10);
        assertThat(results).isEmpty();
    }

    @Test
    void search_returnsEmpty_whenNoAccessibleCorpora() {
        when(corpusRepository.findAllByTenantIdAndScopeAndEnabledTrue(
                TENANT_ID, CorpusScope.TENANT_SHARED))
                .thenReturn(List.of());
        when(corpusRepository.findAllByTenantIdAndOwnerIdAndScopeAndEnabledTrue(
                TENANT_ID, USER_ID, CorpusScope.USER_PRIVATE))
                .thenReturn(List.of());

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
        when(corpusRepository.findAllByTenantIdAndEnabledTrueAndIdIn(TENANT_ID, Set.of(corpus.getId())))
                .thenReturn(List.of(corpus));

        when(vectorIndex.findSimilar(
                eq(TENANT_ID), eq(List.of(corpus.getId())), eq(queryVec), eq(SPACE), eq(31)))
                .thenReturn(List.of(
                        new VectorSearchResult("chunk-1", "file-1", corpus.getId(),
                                0, "relevant text", 0.85)));

        stubLiveChunk("chunk-1", "file-1", corpus.getId(), "relevant text");
        List<VectorSearchResult> results = service.search(
                TENANT_ID, USER_ID, "test query", corpus.getId(), 10);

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
        when(corpusRepository.findAllByTenantIdAndEnabledTrueAndIdIn(TENANT_ID, Set.of(corpus.getId())))
                .thenReturn(List.of(corpus));

        // VectorIndex returns both high and low similarity results
        when(vectorIndex.findSimilar(
                eq(TENANT_ID), eq(List.of(corpus.getId())), eq(queryVec), eq(SPACE), eq(31)))
                .thenReturn(List.of(
                        new VectorSearchResult("c1", "f1", corpus.getId(), 0, "good", 0.8),
                        new VectorSearchResult("c2", "f1", corpus.getId(), 1, "bad", 0.1)));

        stubLiveChunk("c1", "f1", corpus.getId(), "good");
        List<VectorSearchResult> results = service.search(
                TENANT_ID, USER_ID, "test query", corpus.getId(), 10);

        // Service filters out results below minRelevance threshold
        assertThat(results).hasSize(1);
        assertThat(results.get(0).chunkId()).isEqualTo("c1");
    }

    @Test
    void search_returnsEmpty_whenCorpusNotFound() {


        List<VectorSearchResult> results = service.search(
                TENANT_ID, USER_ID, "test query", "nonexistent", 10);
        assertThat(results).isEmpty();
        verify(vectorIndex, never())
                .findSimilar(any(), anyList(), any(), eq(SPACE), anyInt());
    }

    @Test
    void search_capsMaxResultsAt50() {
        float[] queryVec = {0.1f, 0.2f};
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.of(embeddingAdapter));
        when(embeddingAdapter.encode("test query")).thenReturn(queryVec);
        when(embeddingAdapter.dimensions()).thenReturn(2);

        Corpus corpus = createCorpus();
        when(corpusRepository.findAllByTenantIdAndEnabledTrueAndIdIn(TENANT_ID, Set.of(corpus.getId())))
                .thenReturn(List.of(corpus));
        when(vectorIndex.findSimilar(
                eq(TENANT_ID), eq(List.of(corpus.getId())), eq(queryVec), eq(SPACE), eq(31)))
                .thenReturn(List.of());

        service.search(TENANT_ID, USER_ID, "test query", corpus.getId(), 100);

        verify(vectorIndex).findSimilar(
                eq(TENANT_ID), eq(List.of(corpus.getId())), eq(queryVec), eq(SPACE), eq(31));
    }

    // --- Scope resolution ---

    @Test
    void resolveAccessibleCorpusIds_globalScope_tenantSharedPlusUserPrivate() {
        Corpus shared = new Corpus(TENANT_ID, null, null,
                "Shared", null, CorpusScope.TENANT_SHARED);
        Corpus userPrivate = new Corpus(TENANT_ID, USER_ID, null,
                "Private", null, CorpusScope.USER_PRIVATE);

        when(corpusRepository.findAllByTenantIdAndScopeAndEnabledTrue(
                TENANT_ID, CorpusScope.TENANT_SHARED))
                .thenReturn(List.of(shared));
        when(corpusRepository.findAllByTenantIdAndOwnerIdAndScopeAndEnabledTrue(
                TENANT_ID, USER_ID, CorpusScope.USER_PRIVATE))
                .thenReturn(List.of(userPrivate));

        List<String> ids = resolveAccessibleCorpusIds(
                TENANT_ID, USER_ID, null);

        assertThat(ids).containsExactly(shared.getId(), userPrivate.getId());
    }

    @Test
    void deniedProjectLeaksNoKnowledgeSources() {
        org.mockito.Mockito.when(projectAccessPolicy.canAccess(
                TENANT_ID, USER_ID, "forbidden-project")).thenReturn(false);
        assertThat(resolveAccessibleCorpusIds(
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

        when(corpusRepository.findAllByTenantIdAndScopeAndEnabledTrue(
                TENANT_ID, CorpusScope.TENANT_SHARED))
                .thenReturn(List.of(shared));
        when(corpusRepository.findAllByTenantIdAndProjectIdAndScopeAndEnabledTrue(
                TENANT_ID, projectId, CorpusScope.PROJECT_PRIVATE))
                .thenReturn(List.of(projectPrivate));
        when(corpusBindingRepository.findAllByProjectIdAndTenantId(projectId, TENANT_ID))
                .thenReturn(List.of());

        List<String> ids = resolveAccessibleCorpusIds(
                TENANT_ID, USER_ID, projectId);

        assertThat(ids).containsExactly(shared.getId(), projectPrivate.getId());
    }

    @Test
    void resolveAccessibleCorpusIds_projectScope_excludesUserPrivate() {
        String projectId = "proj-1";
        Corpus shared = new Corpus(TENANT_ID, null, null,
                "Shared", null, CorpusScope.TENANT_SHARED);

        when(corpusRepository.findAllByTenantIdAndScopeAndEnabledTrue(
                TENANT_ID, CorpusScope.TENANT_SHARED))
                .thenReturn(List.of(shared));
        when(corpusRepository.findAllByTenantIdAndProjectIdAndScopeAndEnabledTrue(
                TENANT_ID, projectId, CorpusScope.PROJECT_PRIVATE))
                .thenReturn(List.of());
        when(corpusBindingRepository.findAllByProjectIdAndTenantId(projectId, TENANT_ID))
                .thenReturn(List.of());

        List<String> ids = resolveAccessibleCorpusIds(
                TENANT_ID, USER_ID, projectId);

        // Only tenant-shared; user-private MUST NOT be included in project scope
        assertThat(ids).containsExactly(shared.getId());
        verify(corpusRepository, never())
                .findAllByTenantIdAndOwnerIdAndScopeAndEnabledTrue(
                        any(), any(), eq(CorpusScope.USER_PRIVATE));
    }

    @Test
    void resolveAccessibleCorpusIds_deduplicates() {
        // Same corpus ID from two sources should appear once
        Corpus shared = new Corpus(TENANT_ID, null, null,
                "Shared", null, CorpusScope.TENANT_SHARED);

        when(corpusRepository.findAllByTenantIdAndScopeAndEnabledTrue(
                TENANT_ID, CorpusScope.TENANT_SHARED))
                .thenReturn(List.of(shared, shared));
        when(corpusRepository.findAllByTenantIdAndOwnerIdAndScopeAndEnabledTrue(
                TENANT_ID, USER_ID, CorpusScope.USER_PRIVATE))
                .thenReturn(List.of());

        List<String> ids = resolveAccessibleCorpusIds(
                TENANT_ID, USER_ID, null);

        assertThat(ids).containsExactly(shared.getId());
    }

    @Test
    void resolveAccessibleCorpora_returnsFullEntities() {
        Corpus shared = new Corpus(TENANT_ID, null, null,
                "Shared KB", null, CorpusScope.TENANT_SHARED);
        Corpus userPrivate = new Corpus(TENANT_ID, USER_ID, null,
                "My Notes", null, CorpusScope.USER_PRIVATE);

        when(corpusRepository.findAllByTenantIdAndScopeAndEnabledTrue(
                TENANT_ID, CorpusScope.TENANT_SHARED))
                .thenReturn(List.of(shared));
        when(corpusRepository.findAllByTenantIdAndOwnerIdAndScopeAndEnabledTrue(
                TENANT_ID, USER_ID, CorpusScope.USER_PRIVATE))
                .thenReturn(List.of(userPrivate));

        List<Corpus> corpora = service.resolveAccessibleCorpora(
                TENANT_ID, USER_ID, null);

        assertThat(corpora).hasSize(2);
        assertThat(corpora.get(0).getName()).isEqualTo("Shared KB");
        assertThat(corpora.get(1).getName()).isEqualTo("My Notes");
    }

    @Test
    void search_deniedForOtherUsersPrivateCorpus() {

        Corpus otherUserCorpus = new Corpus(TENANT_ID, "other-user", null,
                "Other User Private", null, CorpusScope.USER_PRIVATE);
        when(corpusRepository.findAllByTenantIdAndEnabledTrueAndIdIn(TENANT_ID, Set.of(otherUserCorpus.getId())))
                .thenReturn(List.of(otherUserCorpus));

        List<VectorSearchResult> results = service.search(
                TENANT_ID, USER_ID, null, "query",
                otherUserCorpus.getId(), 10);

        assertThat(results).isEmpty();
        verify(vectorIndex, never()).findSimilar(any(), anyList(), any(), eq(SPACE), anyInt());
    }

    @Test
    void search_deniedForWrongProjectCorpus() {

        Corpus projectCorpus = new Corpus(TENANT_ID, null, "proj-A",
                "Project Docs", null, CorpusScope.PROJECT_PRIVATE);
        when(corpusRepository.findAllByTenantIdAndEnabledTrueAndIdIn(TENANT_ID, Set.of(projectCorpus.getId())))
                .thenReturn(List.of(projectCorpus));

        List<VectorSearchResult> results = service.search(
                TENANT_ID, USER_ID, "proj-B", "query",
                projectCorpus.getId(), 10);

        assertThat(results).isEmpty();
        verify(vectorIndex, never()).findSimilar(any(), anyList(), any(), eq(SPACE), anyInt());
    }

    @Test
    void search_enrichesResultsWithNames() {
        float[] queryVec = {0.1f, 0.2f, 0.3f};
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.of(embeddingAdapter));
        when(embeddingAdapter.encode("test query")).thenReturn(queryVec);

        Corpus corpus = createCorpus();
        when(corpusRepository.findAllByTenantIdAndEnabledTrueAndIdIn(TENANT_ID, Set.of(corpus.getId())))
                .thenReturn(List.of(corpus));

        when(vectorIndex.findSimilar(
                eq(TENANT_ID), eq(List.of(corpus.getId())), eq(queryVec), eq(SPACE), anyInt()))
                .thenReturn(List.of(new VectorSearchResult(
                        "chunk-1", "file-1", corpus.getId(), 0, "text", 0.9)));

        stubLiveChunk("chunk-1", "file-1", corpus.getId(), "text");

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

        when(corpusRepository.findAllByTenantIdAndScopeAndEnabledTrue(
                TENANT_ID, CorpusScope.TENANT_SHARED))
                .thenReturn(List.of(shared));
        when(corpusRepository.findAllByTenantIdAndProjectIdAndScopeAndEnabledTrue(
                TENANT_ID, projectId, CorpusScope.PROJECT_PRIVATE))
                .thenReturn(List.of());

        CorpusBinding binding = new CorpusBinding(
                TENANT_ID, projectId, boundCorpus.getId(), USER_ID);
        when(corpusBindingRepository.findAllByProjectIdAndTenantId(projectId, TENANT_ID))
                .thenReturn(List.of(binding));
        when(corpusRepository.findAllByTenantIdAndEnabledTrueAndIdIn(
                TENANT_ID, Set.of(boundCorpus.getId()))).thenReturn(List.of(boundCorpus));

        List<String> ids = resolveAccessibleCorpusIds(
                TENANT_ID, USER_ID, projectId);

        assertThat(ids).containsExactly(shared.getId(), boundCorpus.getId());
    }

    @Test
    void resolveAccessibleCorpusIds_projectScope_deduplicatesBoundCorpus() {
        String projectId = "proj-1";
        Corpus shared = new Corpus(TENANT_ID, null, null,
                "Shared", null, CorpusScope.TENANT_SHARED);

        when(corpusRepository.findAllByTenantIdAndScopeAndEnabledTrue(
                TENANT_ID, CorpusScope.TENANT_SHARED))
                .thenReturn(List.of(shared));
        when(corpusRepository.findAllByTenantIdAndProjectIdAndScopeAndEnabledTrue(
                TENANT_ID, projectId, CorpusScope.PROJECT_PRIVATE))
                .thenReturn(List.of());

        // Binding points to an already-included shared corpus
        CorpusBinding binding = new CorpusBinding(
                TENANT_ID, projectId, shared.getId(), USER_ID);
        when(corpusBindingRepository.findAllByProjectIdAndTenantId(projectId, TENANT_ID))
                .thenReturn(List.of(binding));

        List<String> ids = resolveAccessibleCorpusIds(
                TENANT_ID, USER_ID, projectId);

        // Should NOT duplicate the shared corpus
        assertThat(ids).containsExactly(shared.getId());
    }

    @Test
    void resolveAccessibleCorpusIds_projectScope_skipsDisabledBoundCorpus() {
        String projectId = "proj-1";

        when(corpusRepository.findAllByTenantIdAndScopeAndEnabledTrue(
                TENANT_ID, CorpusScope.TENANT_SHARED))
                .thenReturn(List.of());
        when(corpusRepository.findAllByTenantIdAndProjectIdAndScopeAndEnabledTrue(
                TENANT_ID, projectId, CorpusScope.PROJECT_PRIVATE))
                .thenReturn(List.of());

        Corpus disabledCorpus = new Corpus(TENANT_ID, USER_ID, null,
                "Disabled", null, CorpusScope.USER_PRIVATE);
        disabledCorpus.setEnabled(false);

        CorpusBinding binding = new CorpusBinding(
                TENANT_ID, projectId, disabledCorpus.getId(), USER_ID);
        when(corpusBindingRepository.findAllByProjectIdAndTenantId(projectId, TENANT_ID))
                .thenReturn(List.of(binding));


        List<String> ids = resolveAccessibleCorpusIds(
                TENANT_ID, USER_ID, projectId);

        assertThat(ids).isEmpty();
    }

    @Test
    void searchWithMeta_returnsScopeComplete() {
        float[] queryVec = {0.1f, 0.2f, 0.3f};
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.of(embeddingAdapter));
        when(embeddingAdapter.encode("test query")).thenReturn(queryVec);

        Corpus corpus = createCorpus();
        when(corpusRepository.findAllByTenantIdAndEnabledTrueAndIdIn(TENANT_ID, Set.of(corpus.getId())))
                .thenReturn(List.of(corpus));
        when(vectorIndex.findSimilar(any(), anyList(), any(), eq(SPACE), anyInt()))
                .thenReturn(List.of(new VectorSearchResult(
                        "c1", "f1", corpus.getId(), 0, "text", 0.9)));

        VectorSearchResponse response = service.searchWithMeta(
                TENANT_ID, USER_ID, null, "test query",
                corpus.getId(), 10);

        assertThat(response.scopeComplete()).isTrue();
        assertThat(response.truncated()).isFalse();
    }

    @Test
    void explicitPrivateCollectionRequiresLiveBindingInProjectContext() {
        Corpus corpus = createCorpus();
        String projectId = "project-1";
        when(corpusRepository.findAllByTenantIdAndEnabledTrueAndIdIn(
                TENANT_ID, Set.of(corpus.getId()))).thenReturn(List.of(corpus));
        var binding = new CorpusBinding(TENANT_ID, projectId, corpus.getId(), USER_ID);
        when(corpusBindingRepository.findAllByProjectIdAndTenantIdAndCorpusIdIn(
                projectId, TENANT_ID, List.of(corpus.getId())))
                .thenReturn(List.of(), List.of(binding), List.of(binding), List.of(binding), List.of());
        when(embeddingAdapterResolver.resolve(TENANT_ID)).thenReturn(Optional.of(embeddingAdapter));
        when(embeddingAdapter.encode("query")).thenReturn(new float[]{0, 0, 1});
        when(vectorIndex.findSimilar(any(), anyList(), any(), eq(SPACE), anyInt()))
                .thenReturn(List.of(new VectorSearchResult(
                        "c1", "f1", corpus.getId(), 0, "cached", 0.9)));
        stubLiveChunk("c1", "f1", corpus.getId(), "authoritative text");

        assertThat(service.search(TENANT_ID, USER_ID, projectId, "query", corpus.getId(), 10)).isEmpty();
        verifyNoInteractions(vectorIndex);
        assertThat(service.search(TENANT_ID, USER_ID, projectId, "query", corpus.getId(), 10))
                .singleElement().extracting(VectorSearchResult::textContent).isEqualTo("authoritative text");
        assertThat(service.search(TENANT_ID, USER_ID, projectId, "query", corpus.getId(), 10)).isEmpty();
    }

    @Test
    void managementSearchReturnsProjectCollectionAndDropsStaleCandidates() {
        var corpus = new Corpus(TENANT_ID, null, "project-1", "Project", null, CorpusScope.PROJECT_PRIVATE);
        when(corpusRepository.findAllByTenantIdAndEnabledTrueAndIdIn(TENANT_ID, Set.of(corpus.getId())))
                .thenReturn(List.of(corpus));
        when(embeddingAdapterResolver.resolve(TENANT_ID)).thenReturn(Optional.of(embeddingAdapter));
        when(embeddingAdapter.encode("query")).thenReturn(new float[]{0, 0, 1});
        when(vectorIndex.findSimilar(any(), anyList(), any(), eq(SPACE), anyInt())).thenReturn(List.of(
                new VectorSearchResult("gone", "old", corpus.getId(), 0, "stale", 0.99),
                new VectorSearchResult("c1", "f1", corpus.getId(), 0, "cached", 0.9)));
        stubLiveChunk("c1", "f1", corpus.getId(), "current");

        when(corpusRepository.findByIdAndTenantId(corpus.getId(), TENANT_ID)).thenReturn(Optional.of(corpus));
        assertThat(service.searchManagedCorpus(TENANT_ID, USER_ID, Role.USER, corpus.getId(), "query", 10).results())
                .singleElement().extracting(VectorSearchResult::chunkId).isEqualTo("c1");
        verify(documentChunkRepository).findLiveChunks(TENANT_ID, Set.of("gone", "c1"));
    }

    @Test
    void slowDenseBranchIsCancelledAndLexicalHitsSurviveTheSharedDeadline() throws Exception {
        Corpus corpus = createCorpus();
        when(corpusRepository.findAllByTenantIdAndEnabledTrueAndIdIn(TENANT_ID, Set.of(corpus.getId())))
                .thenReturn(List.of(corpus));
        when(embeddingAdapterResolver.resolve(TENANT_ID)).thenReturn(Optional.of(embeddingAdapter));
        var cancellation = new java.util.concurrent.CountDownLatch(1);
        when(embeddingAdapter.encode("term")).thenAnswer(invocation -> {
            try {
                Thread.sleep(10_000);
                return new float[]{1, 0, 0};
            } catch (InterruptedException e) {
                cancellation.countDown();
                throw new EmbeddingException("interrupted");
            }
        });
        when(lexicalSearch.search(eq(TENANT_ID), anyList(), eq("term"), anyInt(), anyInt()))
                .thenReturn(new LexicalDocumentSearch.Candidates(List.of(
                        new VectorSearchResult("c1", "f1", corpus.getId(), 0, null, null)), false));
        stubLiveChunk("c1", "f1", corpus.getId(), "technical term");
        var props = new KnowledgeRetrievalProperties(null, 5, 0.65, 1, 3, null, 500);
        try (var workers = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var bounded = new VectorSearchService(workers, embeddingAdapterResolver, vectorIndex, corpusRepository,
                    corpusBindingRepository, projectAccessPolicy, new CorpusAccessPolicy(projectAccessPolicy),
                    documentChunkRepository, props, transactionManager, lexicalSearch);
            var response = bounded.searchWithMeta(TENANT_ID, USER_ID, null, "term", corpus.getId(), 10);
            assertThat(response.status()).isEqualTo(VectorSearchResponse.SearchStatus.PARTIAL);
            assertThat(response.diagnostic()).isEqualTo("dense_timeout");
            assertThat(response.results()).singleElement().satisfies(hit -> {
                assertThat(hit.similarity()).isNull();
                assertThat(hit.lexicalRank()).isEqualTo(1);
            });
            assertThat(cancellation.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void lexicalFailureWithoutAnEncoderIsUnavailable() {
        Corpus corpus = createCorpus();
        when(corpusRepository.findAllByTenantIdAndEnabledTrueAndIdIn(TENANT_ID, Set.of(corpus.getId())))
                .thenReturn(List.of(corpus));
        when(lexicalSearch.search(any(), anyList(), any(), anyInt(), anyInt()))
                .thenThrow(new IllegalStateException("database unavailable"));
        var result = service.searchWithMeta(TENANT_ID, USER_ID, null, "term", corpus.getId(), 10);
        assertThat(result.status()).isEqualTo(VectorSearchResponse.SearchStatus.UNAVAILABLE);
        assertThat(result.diagnostic()).isEqualTo("lexical_failed");
    }

    @Test
    void toolPolicyIsRequiredBeforeLoadingScope() {
        var denied = service.searchForTool(TENANT_ID, USER_ID, null, "term", null, 5,
                () -> KnowledgeRetrievalMode.AUTOMATIC, null);
        var unavailable = service.searchForTool(TENANT_ID, USER_ID, null, "term", null, 5, () -> null, null);
        assertThat(denied.status()).isEqualTo(VectorSearchResponse.SearchStatus.DISABLED);
        assertThat(unavailable.status()).isEqualTo(VectorSearchResponse.SearchStatus.UNAVAILABLE);
        verifyNoInteractions(corpusRepository, embeddingAdapterResolver, lexicalSearch, vectorIndex);
    }

    @Test
    void lexicalOnlyKeepsNativeOrderAndDeduplicatesWithoutFusionScores() {
        Corpus corpus = createCorpus();
        when(corpusRepository.findAllByTenantIdAndEnabledTrueAndIdIn(TENANT_ID, Set.of(corpus.getId())))
                .thenReturn(List.of(corpus));
        var first = new VectorSearchResult("c2", "z-file", corpus.getId(), 0, null, null);
        var second = new VectorSearchResult("c1", "a-file", corpus.getId(), 0, null, null);
        when(lexicalSearch.search(any(), anyList(), any(), anyInt(), anyInt()))
                .thenReturn(new LexicalDocumentSearch.Candidates(List.of(first, first, second), false));
        when(documentChunkRepository.findLiveChunks(eq(TENANT_ID), any())).thenReturn(List.of(
                liveChunk("c1", "a-file", corpus.getId(), "a"),
                liveChunk("c2", "z-file", corpus.getId(), "z")));

        var results = service.search(TENANT_ID, USER_ID, "term", corpus.getId(), 10);
        assertThat(results).extracting(VectorSearchResult::chunkId).containsExactly("c2", "c1");
        assertThat(results).extracting(VectorSearchResult::lexicalRank).containsExactly(1, 2);
        assertThat(results).allMatch(hit -> hit.similarity() == null && hit.fusionScore() == null);
    }

    @Test
    void toolAndAutomaticResultsAreDiscardedIfPolicyChangesDuringRetrieval() {
        Corpus corpus = createCorpus();
        when(corpusRepository.findAllByTenantIdAndEnabledTrueAndIdIn(TENANT_ID, Set.of(corpus.getId())))
                .thenReturn(List.of(corpus));
        when(corpusRepository.findAllByTenantIdAndOwnerIdAndScopeAndEnabledTrue(
                TENANT_ID, USER_ID, CorpusScope.USER_PRIVATE)).thenReturn(List.of(corpus));
        var mode = new java.util.concurrent.atomic.AtomicReference<>(KnowledgeRetrievalMode.BOTH);
        when(lexicalSearch.search(any(), anyList(), any(), anyInt(), anyInt())).thenAnswer(invocation -> {
            mode.set(KnowledgeRetrievalMode.OFF);
            return new LexicalDocumentSearch.Candidates(List.of(new VectorSearchResult(
                    "chunk", "file", corpus.getId(), 0, null, null)), false);
        });
        stubLiveChunk("chunk", "file", corpus.getId(), "text");
        var tool = service.searchForTool(TENANT_ID, USER_ID, null, "term", corpus.getId(), 10, mode::get, null);
        mode.set(KnowledgeRetrievalMode.BOTH);
        var automatic = service.searchAutomatically(TENANT_ID, USER_ID, null, "term", 10, true, mode::get);
        assertThat(List.of(tool, automatic)).allSatisfy(response -> {
            assertThat(response.status()).isEqualTo(VectorSearchResponse.SearchStatus.DISABLED);
            assertThat(response.diagnostic()).isEqualTo("policy_disabled");
            assertThat(response.results()).isEmpty();
            assertThat(response.sourceNames()).isEmpty();
        });
    }

    @Test
    void cancellingToolRequestInterruptsTheRetrievalBranch() throws Exception {
        Corpus corpus = createCorpus();
        when(corpusRepository.findAllByTenantIdAndEnabledTrueAndIdIn(TENANT_ID, Set.of(corpus.getId())))
                .thenReturn(List.of(corpus));
        var started = new java.util.concurrent.CountDownLatch(1);
        var interrupted = new java.util.concurrent.CountDownLatch(1);
        when(lexicalSearch.search(any(), anyList(), any(), anyInt(), anyInt())).thenAnswer(invocation -> {
            started.countDown();
            try {
                Thread.sleep(15_000);
            } catch (InterruptedException e) {
                interrupted.countDown();
                Thread.currentThread().interrupt();
            }
            return new LexicalDocumentSearch.Candidates(List.of(), false);
        });
        var parent = new ai.evacortex.nyravio.llm.ExecutionControl(java.time.Instant.now().plusSeconds(10));
        try (var workers = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var response = workers.submit(() -> service.searchForTool(TENANT_ID, USER_ID, null,
                    "term", corpus.getId(), 10, () -> KnowledgeRetrievalMode.TOOL, parent));
            try {
                assertThat(started.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            } finally {
                parent.cancel();
            }
            assertThat(response.get(2, java.util.concurrent.TimeUnit.SECONDS).diagnostic()).isEqualTo("cancelled");
            assertThat(interrupted.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        }
    }

    private List<String> resolveAccessibleCorpusIds(String tenantId, String userId, String projectId) {
        return service.resolveAccessibleCorpora(tenantId, userId, projectId)
                .stream().map(Corpus::getId).toList();
    }

    private void stubLiveChunk(String chunkId, String fileId, String corpusId, String text) {
        when(documentChunkRepository.findLiveChunks(eq(TENANT_ID), any()))
                .thenReturn(List.of(liveChunk(chunkId, fileId, corpusId, text)));
    }

    private static DocumentChunkRepository.LiveChunk liveChunk(
            String chunkId, String fileId, String corpusId, String text) {
        return new DocumentChunkRepository.LiveChunk() {
            @Override public String getUploader() { return "owner"; }
            @Override public String getExtractionVersion() { return null; }
            @Override public Integer getSourceCodePointOffset() { return null; }
            public String getChunkId() { return chunkId; }
            public String getCorpusId() { return corpusId; }
            public String getFileId() { return fileId; }
            public int getChunkIndex() { return 0; }
            public String getTextContent() { return text; }
            public String getFileName() { return "report.pdf"; }
            public String getEmbeddingSpaceKey() { return SPACE; }
        };
    }

    private Corpus createCorpus() {
        return new Corpus(TENANT_ID, USER_ID, null,
                "Test Corpus", null, CorpusScope.USER_PRIVATE);
    }
}
