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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.TokenClaims;
import ai.evacortex.nyravio.identity.TokenType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

@ExtendWith(MockitoExtension.class)
class HybridSearchControllerTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String USER_ID = "user-1";
    private static final Instant NOW = Instant.now();

    @Mock
    private HybridSearchService searchService;

    private HybridSearchController controller;

    @BeforeEach
    void setUp() {
        HybridSearchProperties props = new HybridSearchProperties(
                30, 50, 200, 5, true, 500, 2, 20, 200, 60, 0.25, 2);
        controller = new HybridSearchController(searchService, props);
    }

    @Test
    void searchConversationsReturns200() {
        List<ConversationSearchResult> results = List.of(
                new ConversationSearchResult(
                        "t1", "Title", "snippet", 0.5, null, NOW));
        when(searchService.searchConversations(
                any(), any(), any(), any(), anyInt()))
                .thenReturn(results);

        ResponseEntity<HybridSearchController.SearchResponse> response =
                controller.searchConversations(
                        "test", 0, 50, null, authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().results()).hasSize(1);
        assertThat(response.getBody().total()).isEqualTo(1);
    }

    @Test
    void searchConversationsUnauthenticated401() {
        ResponseEntity<HybridSearchController.SearchResponse> response =
                controller.searchConversations(
                        "test", 0, 50, null, unauthenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void defaultLimitAndOffsetApplied() {
        when(searchService.searchConversations(
                any(), any(), any(), any(), anyInt()))
                .thenReturn(List.of());

        controller.searchConversations(
                "test", 0, 0, null, authenticatedRequest());

        verify(searchService).searchConversations(
                TENANT_ID, USER_ID, "test", null, 50);
    }

    @Test
    void paginationSlicing() {
        List<ConversationSearchResult> allResults = List.of(
                new ConversationSearchResult("t1", "T1", "s1", 0.9, null, NOW),
                new ConversationSearchResult("t2", "T2", "s2", 0.8, null, NOW),
                new ConversationSearchResult("t3", "T3", "s3", 0.7, null, NOW));
        when(searchService.searchConversations(
                any(), any(), any(), any(), anyInt()))
                .thenReturn(allResults);

        ResponseEntity<HybridSearchController.SearchResponse> response =
                controller.searchConversations(
                        "test", 1, 1, null, authenticatedRequest());

        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().results()).hasSize(1);
        assertThat(response.getBody().results().getFirst().threadId()).isEqualTo("t2");
        assertThat(response.getBody().offset()).isEqualTo(1);
    }

    @Test
    void projectScopedSearchPassesProjectId() {
        when(searchService.searchConversations(
                any(), any(), any(), eq("proj-1"), anyInt()))
                .thenReturn(List.of());

        controller.searchConversations(
                "test", 0, 50, "proj-1", authenticatedRequest());

        verify(searchService).searchConversations(
                TENANT_ID, USER_ID, "test", "proj-1", 50);
    }

    @Test
    void inThreadSearchReturnsMatches() {
        List<ThreadMessageMatch> matches = List.of(
                new ThreadMessageMatch("m1", "snippet", NOW));
        when(searchService.searchWithinThread(
                any(), any(), any(), any(), anyInt()))
                .thenReturn(matches);

        ResponseEntity<List<ThreadMessageMatch>> response =
                controller.searchWithinThread(
                        "t1", "test", 0, authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).hasSize(1);
    }

    @Test
    void inThreadSearchUnauthenticated401() {
        ResponseEntity<List<ThreadMessageMatch>> response =
                controller.searchWithinThread(
                        "t1", "test", 50, unauthenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void offsetBeyondTotalReturnsEmpty() {
        List<ConversationSearchResult> results = List.of(
                new ConversationSearchResult("t1", "T1", "s1", 0.9, null, NOW));
        when(searchService.searchConversations(
                any(), any(), any(), any(), anyInt()))
                .thenReturn(results);

        ResponseEntity<HybridSearchController.SearchResponse> response =
                controller.searchConversations(
                        "test", 100, 50, null, authenticatedRequest());

        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().results()).isEmpty();
    }

    @Test
    void negativeOffsetClampedToZero() {
        List<ConversationSearchResult> results = List.of(
                new ConversationSearchResult("t1", "T1", "s1", 0.9, null, NOW),
                new ConversationSearchResult("t2", "T2", "s2", 0.8, null, NOW));
        when(searchService.searchConversations(
                any(), any(), any(), any(), anyInt()))
                .thenReturn(results);

        ResponseEntity<HybridSearchController.SearchResponse> response =
                controller.searchConversations(
                        "test", -5, 50, null, authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().offset()).isEqualTo(0);
        assertThat(response.getBody().results()).hasSize(2);
    }

    @Test
    void fetchLimitCappedAtMaxResultCount() {
        when(searchService.searchConversations(
                any(), any(), any(), any(), anyInt()))
                .thenReturn(List.of());

        controller.searchConversations(
                "test", 150, 200, null, authenticatedRequest());

        verify(searchService).searchConversations(
                TENANT_ID, USER_ID, "test", null, 200);
    }

    private MockHttpServletRequest authenticatedRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute("tokenClaims", new TokenClaims(
                USER_ID, TENANT_ID, Role.USER, TokenType.ACCESS,
                UUID.randomUUID().toString(),
                Instant.now().plusSeconds(3600)));
        return request;
    }

    private MockHttpServletRequest unauthenticatedRequest() {
        return new MockHttpServletRequest();
    }
}
