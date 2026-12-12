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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.TokenClaims;
import ai.evacortex.nyravio.identity.TokenType;
import ai.evacortex.nyravio.upload.FileUploadService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

@ExtendWith(MockitoExtension.class)
class CorpusControllerSearchTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String USER_ID = "user-1";
    private static final String CORPUS_ID = "corpus-1";
    private static final String FILE_ID = "file-1";

    @Mock private CorpusService corpusService;
    @Mock private FileUploadService fileUploadService;
    @Mock private VectorSearchService vectorSearchService;

    private CorpusController controller;

    @BeforeEach
    void setUp() {
        controller = new CorpusController(corpusService, fileUploadService, vectorSearchService);
    }

    // --- Semantic search endpoint ---

    @Test
    void searchCorpus_returnsHits() {
        Corpus corpus = new Corpus(TENANT_ID, USER_ID, "project-1", "Test", null,
                CorpusScope.PROJECT_PRIVATE);
        when(corpusService.getCorpus(TENANT_ID, USER_ID, Role.USER, CORPUS_ID))
                .thenReturn(corpus);
        when(vectorSearchService.searchManagedCorpus(TENANT_ID, USER_ID, Role.USER, corpus, "hello", 10))
                .thenReturn(List.of(
                        new VectorSearchResult("chunk-1", FILE_ID, CORPUS_ID,
                                0, "Hello world content", 0.85, "Test Corpus", "doc.txt")));

        ResponseEntity<SemanticSearchResponse> response = controller.searchCorpus(
                CORPUS_ID, "hello", 10, authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().hits()).hasSize(1);
        assertThat(response.getBody().total()).isEqualTo(1);
        assertThat(response.getBody().query()).isEqualTo("hello");
        assertThat(response.getBody().hits().get(0).similarity()).isEqualTo(0.85);
    }

    @Test
    void searchCorpus_returnsEmptyForNoMatches() {
        Corpus corpus = new Corpus(TENANT_ID, USER_ID, null, "Test", null,
                CorpusScope.USER_PRIVATE);
        when(corpusService.getCorpus(TENANT_ID, USER_ID, Role.USER, CORPUS_ID))
                .thenReturn(corpus);
        when(vectorSearchService.searchManagedCorpus(any(), any(), any(), any(), any(), eq(10)))
                .thenReturn(List.of());

        ResponseEntity<SemanticSearchResponse> response = controller.searchCorpus(
                CORPUS_ID, "nonexistent", 10, authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().hits()).isEmpty();
        assertThat(response.getBody().total()).isEqualTo(0);
    }

    @Test
    void searchCorpus_capsMaxResultsAt50() {
        Corpus corpus = new Corpus(TENANT_ID, USER_ID, null, "Test", null,
                CorpusScope.USER_PRIVATE);
        when(corpusService.getCorpus(TENANT_ID, USER_ID, Role.USER, CORPUS_ID))
                .thenReturn(corpus);
        when(vectorSearchService.searchManagedCorpus(TENANT_ID, USER_ID, Role.USER, corpus, "test", 50))
                .thenReturn(List.of());

        controller.searchCorpus(CORPUS_ID, "test", 100, authenticatedRequest());

        // Verified by the eq(50) matcher above — if 100 were passed, the mock wouldn't match
    }

    @Test
    void searchCorpus_unauthenticatedReturns401() {
        ResponseEntity<SemanticSearchResponse> response = controller.searchCorpus(
                CORPUS_ID, "test", 10, unauthenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    // --- File chunks endpoint ---

    @Test
    void listFileChunks_returnsPaginatedChunks() {
        DocumentChunk chunk = new DocumentChunk(
                TENANT_ID, FILE_ID, CORPUS_ID, "job-1",
                0, "First paragraph of the document.", 0, 33);
        Page<DocumentChunk> chunkPage = new PageImpl<>(
                List.of(chunk), PageRequest.of(0, 20), 1);
        when(corpusService.listFileChunks(
                eq(TENANT_ID), eq(USER_ID), eq(Role.USER),
                eq(CORPUS_ID), eq(FILE_ID), any()))
                .thenReturn(chunkPage);

        ResponseEntity<Page<DocumentChunkResponse>> response = controller.listFileChunks(
                CORPUS_ID, FILE_ID, PageRequest.of(0, 20), authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getContent()).hasSize(1);

        DocumentChunkResponse dto = response.getBody().getContent().get(0);
        assertThat(dto.chunkIndex()).isEqualTo(0);
        assertThat(dto.textContent()).isEqualTo("First paragraph of the document.");
        assertThat(dto.charLength()).isEqualTo(33);
    }

    @Test
    void listFileChunks_handlesNullTextContent() {
        DocumentChunk chunk = new DocumentChunk(
                TENANT_ID, FILE_ID, CORPUS_ID, "job-1",
                0, null, 0, 0);
        Page<DocumentChunk> chunkPage = new PageImpl<>(
                List.of(chunk), PageRequest.of(0, 20), 1);
        when(corpusService.listFileChunks(any(), any(), any(), any(), any(), any()))
                .thenReturn(chunkPage);

        ResponseEntity<Page<DocumentChunkResponse>> response = controller.listFileChunks(
                CORPUS_ID, FILE_ID, PageRequest.of(0, 20), authenticatedRequest());

        assertThat(response.getBody()).isNotNull();
        DocumentChunkResponse dto = response.getBody().getContent().get(0);
        assertThat(dto.charLength()).isEqualTo(0);
    }

    @Test
    void listFileChunks_unauthenticatedReturns401() {
        ResponseEntity<Page<DocumentChunkResponse>> response = controller.listFileChunks(
                CORPUS_ID, FILE_ID, PageRequest.of(0, 20), unauthenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    // --- Helpers ---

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
