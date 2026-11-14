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
package ai.evacortex.nyravio.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.ConversationExportService;
import ai.evacortex.nyravio.chat.ThreadController;
import ai.evacortex.nyravio.chat.ThreadNotFoundException;
import ai.evacortex.nyravio.chat.ThreadResponse;
import ai.evacortex.nyravio.chat.ThreadService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.TokenClaims;
import ai.evacortex.nyravio.identity.TokenType;
import java.time.Instant;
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
class TitleGenerationEndpointTest {

    private static final String THREAD_ID = "thread-1";
    private static final String TENANT_ID = "tenant-1";
    private static final String OWNER_ID = "owner-1";
    private static final String MODEL_ID = "gpt-4o";

    @Mock
    private ThreadService threadService;
    @Mock
    private BackgroundTaskService backgroundTaskService;
    @Mock
    private ConversationExportService exportService;

    private ThreadController controller;

    @BeforeEach
    void setUp() {
        controller = new ThreadController(threadService, backgroundTaskService, exportService);
    }

    @Test
    void generateTitleReturns200WithUpdatedThread() {
        ChatThread original = new ChatThread(
                TENANT_ID, OWNER_ID, null, null, MODEL_ID, null);
        ChatThread updated = new ChatThread(
                TENANT_ID, OWNER_ID, "Generated title", null, MODEL_ID, null);
        when(threadService.getThread(THREAD_ID, TENANT_ID, OWNER_ID))
                .thenReturn(original)
                .thenReturn(updated);
        when(backgroundTaskService.generateTitleSync(
                THREAD_ID, TENANT_ID, OWNER_ID, MODEL_ID))
                .thenReturn("Generated title");

        ResponseEntity<ThreadResponse> response =
                controller.generateTitle(THREAD_ID, authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().title()).isEqualTo("Generated title");
    }

    @Test
    void unauthenticatedReturns401() {
        ResponseEntity<ThreadResponse> response =
                controller.generateTitle(THREAD_ID, unauthenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(response.getBody()).isNull();
        verify(threadService, never()).getThread(
                THREAD_ID, TENANT_ID, OWNER_ID);
    }

    @Test
    void nonexistentThreadThrows() {
        when(threadService.getThread(THREAD_ID, TENANT_ID, OWNER_ID))
                .thenThrow(new ThreadNotFoundException());

        assertThatThrownBy(() -> controller.generateTitle(
                THREAD_ID, authenticatedRequest()))
                .isInstanceOf(ThreadNotFoundException.class);
    }

    @Test
    void disabledAutoTitlingReturnsOriginalThread() {
        ChatThread thread = new ChatThread(
                TENANT_ID, OWNER_ID, null, null, MODEL_ID, null);
        when(threadService.getThread(THREAD_ID, TENANT_ID, OWNER_ID))
                .thenReturn(thread);
        when(backgroundTaskService.generateTitleSync(
                THREAD_ID, TENANT_ID, OWNER_ID, MODEL_ID))
                .thenReturn(null);

        ResponseEntity<ThreadResponse> response =
                controller.generateTitle(THREAD_ID, authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().title()).isNull();
    }

    @Test
    void threadModelIdPassedToTitleGeneration() {
        String customModel = "llama-3.2-70b";
        ChatThread thread = new ChatThread(
                TENANT_ID, OWNER_ID, null, null, customModel, null);
        when(threadService.getThread(THREAD_ID, TENANT_ID, OWNER_ID))
                .thenReturn(thread);

        controller.generateTitle(THREAD_ID, authenticatedRequest());

        verify(backgroundTaskService).generateTitleSync(
                THREAD_ID, TENANT_ID, OWNER_ID, customModel);
    }

    private MockHttpServletRequest authenticatedRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute("tokenClaims", new TokenClaims(
                OWNER_ID, TENANT_ID, Role.USER, TokenType.ACCESS,
                UUID.randomUUID().toString(),
                Instant.now().plusSeconds(3600)));
        return request;
    }

    private MockHttpServletRequest unauthenticatedRequest() {
        return new MockHttpServletRequest();
    }
}
