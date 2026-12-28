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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.ThreadRepository;
import ai.evacortex.nyravio.corpus.VectorSearchService;
import ai.evacortex.nyravio.embedding.EmbeddingAdapterResolver;
import ai.evacortex.nyravio.search.KeywordSearchStrategy.KeywordHit;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class HybridSearchServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String USER_ID = "user-1";
    private static final Instant NOW = Instant.now();

    @Mock
    private KeywordSearchStrategy keywordStrategy;
    @Mock
    private VectorSearchService vectorSearchService;
    @Mock
    private EmbeddingAdapterResolver embeddingAdapterResolver;
    @Mock
    private MessageRepository messageRepository;
    @Mock
    private SnippetGenerator snippetGenerator;
    @Mock
    private ThreadRepository threadRepository;

    private HybridSearchService service;

    @BeforeEach
    void setUp() {
        HybridSearchProperties props = new HybridSearchProperties(
                30, 50, 200, 5, true, 500, 2, 20, 200, 60, 0.25, 2);
        service = new HybridSearchService(
                Executors.newVirtualThreadPerTaskExecutor(),
                keywordStrategy, vectorSearchService,
                embeddingAdapterResolver, messageRepository,
                props, snippetGenerator, threadRepository, false);
    }

    @Test
    void emptyQueryReturnsEmptyList() {
        List<ConversationSearchResult> results =
                service.searchConversations(TENANT_ID, USER_ID, "", null, 30);

        assertThat(results).isEmpty();
        verify(keywordStrategy, never())
                .searchConversations(any(), any(), any(), any(), anyInt());
    }

    @Test
    void nullQueryReturnsEmptyList() {
        List<ConversationSearchResult> results =
                service.searchConversations(TENANT_ID, USER_ID, null, null, 30);

        assertThat(results).isEmpty();
    }

    @Test
    void whitespaceOnlyQueryReturnsEmptyList() {
        List<ConversationSearchResult> results =
                service.searchConversations(TENANT_ID, USER_ID, "   ", null, 30);

        assertThat(results).isEmpty();
        verify(keywordStrategy, never())
                .searchConversations(any(), any(), any(), any(), anyInt());
    }

    @Test
    void singleCharQueryReturnsEmptyList() {
        List<ConversationSearchResult> results =
                service.searchConversations(TENANT_ID, USER_ID, "a", null, 30);

        assertThat(results).isEmpty();
        verify(keywordStrategy, never())
                .searchConversations(any(), any(), any(), any(), anyInt());
    }

    @Test
    void queryTruncatedAtMaxLength() {
        String longQuery = "a".repeat(600);
        when(keywordStrategy.searchConversations(
                eq(TENANT_ID), eq(USER_ID), any(), any(), anyInt()))
                .thenReturn(List.of());

        service.searchConversations(TENANT_ID, USER_ID, longQuery, null, 30);

        verify(keywordStrategy).searchConversations(
                eq(TENANT_ID), eq(USER_ID),
                eq("a".repeat(500)), any(), anyInt());
    }

    @Test
    void limitCappedAtMaxResultCount() {
        when(keywordStrategy.searchConversations(
                any(), any(), any(), any(), anyInt()))
                .thenReturn(List.of());

        service.searchConversations(TENANT_ID, USER_ID, "test query", null, 500);

        verify(keywordStrategy).searchConversations(
                any(), any(), any(), any(), eq(400));
    }

    @Test
    void defaultLimitUsedWhenZero() {
        when(keywordStrategy.searchConversations(
                any(), any(), any(), any(), anyInt()))
                .thenReturn(List.of());

        service.searchConversations(TENANT_ID, USER_ID, "test query", null, 0);

        verify(keywordStrategy).searchConversations(
                any(), any(), any(), any(), eq(60));
    }

    @Test
    void keywordSuccessReturnsResultsWithSnippets() {
        List<KeywordHit> hits = List.of(
                new KeywordHit("t1", "Thread One", "proj-1", NOW, 0.9, "m-t1", "t1"),
                new KeywordHit("t2", "Thread Two", null, NOW, 0.5, "m-t2", "t2"));
        when(keywordStrategy.searchConversations(
                any(), any(), any(), any(), anyInt()))
                .thenReturn(hits);
        when(snippetGenerator.generate(eq("t1"), any(), anyInt()))
                .thenReturn("snippet one");
        when(snippetGenerator.generate(eq("t2"), any(), anyInt()))
                .thenReturn("snippet two");

        List<ConversationSearchResult> results =
                service.searchConversations(TENANT_ID, USER_ID,
                        "test query", null, 30);

        assertThat(results).hasSize(2);
        assertThat(results.getFirst().threadId()).isEqualTo("t1");
        assertThat(results.getFirst().messageId()).isEqualTo("m-t1");
        assertThat(results.getFirst().snippet()).isEqualTo("snippet one");
        assertThat(results.get(1).threadId()).isEqualTo("t2");
    }

    @Test
    void keywordFailureReturnsEmpty() {
        when(keywordStrategy.searchConversations(
                any(), any(), any(), any(), anyInt()))
                .thenThrow(new RuntimeException("db error"));

        List<ConversationSearchResult> results =
                service.searchConversations(TENANT_ID, USER_ID,
                        "test query", null, 30);

        assertThat(results).isEmpty();
    }

    @Test
    void fusedResultsOrderedByScore() {
        List<KeywordHit> hits = List.of(
                new KeywordHit("t1", "First", null, NOW, 0.9, "m-t1", "t1"),
                new KeywordHit("t2", "Second", null, NOW, 0.5, "m-t2", "t2"),
                new KeywordHit("t3", "Third", null, NOW, 0.3, "m-t3", "t3"));
        when(keywordStrategy.searchConversations(
                any(), any(), any(), any(), anyInt()))
                .thenReturn(hits);
        when(snippetGenerator.generate(any(), any(), anyInt()))
                .thenReturn("snippet");

        List<ConversationSearchResult> results =
                service.searchConversations(TENANT_ID, USER_ID,
                        "test query", null, 30);

        assertThat(results).hasSize(3);
        assertThat(results.get(0).score())
                .isGreaterThanOrEqualTo(results.get(1).score());
        assertThat(results.get(1).score())
                .isGreaterThanOrEqualTo(results.get(2).score());
    }

    @Test
    void inThreadSearchDelegatesToKeywordStrategy() {
        ChatThread thread = new ChatThread(
                TENANT_ID, USER_ID, "Title", null, null, null);
        when(threadRepository.findByIdAndTenantIdAndOwnerId(
                "t1", TENANT_ID, USER_ID))
                .thenReturn(Optional.of(thread));

        List<ThreadMessageMatch> matches = List.of(
                new ThreadMessageMatch("m1", "snippet", NOW));
        when(keywordStrategy.searchWithinThread(
                TENANT_ID, USER_ID, "t1", "query", 30))
                .thenReturn(matches);

        List<ThreadMessageMatch> results =
                service.searchWithinThread(TENANT_ID, USER_ID,
                        "t1", "query", 30);

        assertThat(results).hasSize(1);
        assertThat(results.getFirst().messageId()).isEqualTo("m1");
    }

    @Test
    void inThreadSearchReturnsEmptyForUnownedThread() {
        when(threadRepository.findByIdAndTenantIdAndOwnerId(
                "t1", TENANT_ID, USER_ID))
                .thenReturn(Optional.empty());

        List<ThreadMessageMatch> results =
                service.searchWithinThread(TENANT_ID, USER_ID,
                        "t1", "query", 30);

        assertThat(results).isEmpty();
        verify(keywordStrategy, never())
                .searchWithinThread(any(), any(), any(), any(), anyInt());
    }

    @Test
    void keywordResultsSurviveWhenSemanticFails() {
        // Error isolation: keyword results should be returned even if
        // semantic path throws, and vice versa.
        HybridSearchProperties hybridProps = new HybridSearchProperties(
                30, 50, 200, 5, true, 500, 2, 20, 200, 60, 0.25, 2);
        HybridSearchService hybridService = new HybridSearchService(
                Executors.newVirtualThreadPerTaskExecutor(),
                keywordStrategy, vectorSearchService,
                embeddingAdapterResolver, messageRepository,
                hybridProps, snippetGenerator, threadRepository, true);

        List<KeywordHit> keywordHits = List.of(
                new KeywordHit("t1", "Thread One", null, NOW, 0.9, "m-t1", "t1"));
        when(keywordStrategy.searchConversations(
                any(), any(), any(), any(), anyInt()))
                .thenReturn(keywordHits);
        when(snippetGenerator.generate(any(), any(), anyInt()))
                .thenReturn("snippet");
        when(vectorSearchService.isAvailable(TENANT_ID)).thenReturn(true);
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenThrow(new RuntimeException("embedding service down"));

        List<ConversationSearchResult> results =
                hybridService.searchConversations(TENANT_ID, USER_ID,
                        "test query", null, 30);

        assertThat(results).hasSize(1);
        assertThat(results.getFirst().threadId()).isEqualTo("t1");
        assertThat(results.getFirst().messageId()).isEqualTo("m-t1");
    }

    @Test
    void projectIdPassedToKeywordStrategy() {
        when(keywordStrategy.searchConversations(
                any(), any(), any(), eq("proj-1"), anyInt()))
                .thenReturn(List.of());

        service.searchConversations(TENANT_ID, USER_ID,
                "test query", "proj-1", 30);

        verify(keywordStrategy).searchConversations(
                TENANT_ID, USER_ID, "test query", "proj-1", 60);
    }
}
