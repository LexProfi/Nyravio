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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.chat.ChatMessage;
import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.MessageRole;
import ai.evacortex.nyravio.chat.ThreadService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.TokenClaims;
import ai.evacortex.nyravio.identity.TokenType;
import java.time.Instant;
import java.util.Optional;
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
class BackgroundTaskControllerTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String OWNER_ID = "owner-1";
    private static final String MESSAGE_ID = "msg-1";
    private static final String THREAD_ID = "thread-1";
    private static final String MODEL_ID = "gpt-4o";

    @Mock
    private BackgroundTaskService backgroundTaskService;
    @Mock
    private MessageRepository messageRepository;
    @Mock
    private ThreadService threadService;

    private BackgroundTaskController controller;

    @BeforeEach
    void setUp() {
        controller = new BackgroundTaskController(
                backgroundTaskService, messageRepository, threadService);
    }

    @Test
    void emojiReactionReturns200() {
        ChatMessage message = new ChatMessage(
                THREAD_ID, TENANT_ID,
                MessageRole.ASSISTANT, "Great job!", "text/plain");
        when(messageRepository.findById(MESSAGE_ID))
                .thenReturn(Optional.of(message));
        ChatThread thread = new ChatThread(
                TENANT_ID, OWNER_ID, "Title", null, MODEL_ID, null);
        when(threadService.getThread(THREAD_ID, TENANT_ID, OWNER_ID))
                .thenReturn(thread);
        when(backgroundTaskService.generateEmojiReaction(
                "Great job!", TENANT_ID, MODEL_ID))
                .thenReturn("\uD83D\uDE80");

        ResponseEntity<EmojiReactionResponse> response =
                controller.generateEmojiReaction(
                        new EmojiReactionRequest(MESSAGE_ID),
                        authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().emoji()).isEqualTo("\uD83D\uDE80");
    }

    @Test
    void emojiReactionUnauthenticated401() {
        ResponseEntity<EmojiReactionResponse> response =
                controller.generateEmojiReaction(
                        new EmojiReactionRequest(MESSAGE_ID),
                        unauthenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void emojiReactionMessageNotFound404() {
        when(messageRepository.findById(MESSAGE_ID))
                .thenReturn(Optional.empty());

        ResponseEntity<EmojiReactionResponse> response =
                controller.generateEmojiReaction(
                        new EmojiReactionRequest(MESSAGE_ID),
                        authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        verify(backgroundTaskService, never())
                .generateEmojiReaction(any(), any(), any());
    }

    @Test
    void emojiReactionWrongTenant404() {
        ChatMessage message = new ChatMessage(
                THREAD_ID, "other-tenant",
                MessageRole.ASSISTANT, "Hello", "text/plain");
        when(messageRepository.findById(MESSAGE_ID))
                .thenReturn(Optional.of(message));

        ResponseEntity<EmojiReactionResponse> response =
                controller.generateEmojiReaction(
                        new EmojiReactionRequest(MESSAGE_ID),
                        authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void autocompleteReturns200() {
        when(backgroundTaskService.generateAutocomplete(
                "Hello wor", TENANT_ID, null))
                .thenReturn("ld, how are you?");

        ResponseEntity<AutocompleteResponse> response =
                controller.generateAutocomplete(
                        new AutocompleteRequest("Hello wor"),
                        authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().continuation())
                .isEqualTo("ld, how are you?");
    }

    @Test
    void autocompleteUnauthenticated401() {
        ResponseEntity<AutocompleteResponse> response =
                controller.generateAutocomplete(
                        new AutocompleteRequest("Hello"),
                        unauthenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void autocompleteDisabledReturnsNullContinuation() {
        when(backgroundTaskService.generateAutocomplete(
                eq("Hello"), eq(TENANT_ID), any()))
                .thenReturn(null);

        ResponseEntity<AutocompleteResponse> response =
                controller.generateAutocomplete(
                        new AutocompleteRequest("Hello"),
                        authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().continuation()).isNull();
    }

    @Test
    void autocompleteEnabledReturnsTrue() {
        when(backgroundTaskService.isAutocompleteEnabled()).thenReturn(true);

        ResponseEntity<AutocompleteEnabledResponse> response =
                controller.isAutocompleteEnabled(authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().enabled()).isTrue();
    }

    @Test
    void autocompleteEnabledReturnsFalse() {
        when(backgroundTaskService.isAutocompleteEnabled()).thenReturn(false);

        ResponseEntity<AutocompleteEnabledResponse> response =
                controller.isAutocompleteEnabled(authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().enabled()).isFalse();
    }

    @Test
    void autocompleteEnabledUnauthenticated401() {
        ResponseEntity<AutocompleteEnabledResponse> response =
                controller.isAutocompleteEnabled(unauthenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void imagePromptReturns200() {
        when(backgroundTaskService.generateImagePrompt(
                "a cat sitting on a rainbow", TENANT_ID, null))
                .thenReturn("A fluffy cat perched on a vibrant rainbow");

        ResponseEntity<ImagePromptResponse> response =
                controller.generateImagePrompt(
                        new ImagePromptRequest("a cat sitting on a rainbow"),
                        authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().prompt())
                .isEqualTo("A fluffy cat perched on a vibrant rainbow");
    }

    @Test
    void imagePromptUnauthenticated401() {
        ResponseEntity<ImagePromptResponse> response =
                controller.generateImagePrompt(
                        new ImagePromptRequest("a cat"),
                        unauthenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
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
