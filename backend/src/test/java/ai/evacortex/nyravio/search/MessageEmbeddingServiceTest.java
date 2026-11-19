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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.chat.ChatMessage;
import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.MessageRole;
import ai.evacortex.nyravio.embedding.EmbeddingAdapter;
import ai.evacortex.nyravio.embedding.EmbeddingAdapterResolver;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class MessageEmbeddingServiceTest {

    private static final String TENANT = "tenant";

    @Mock private MessageRepository messageRepository;
    @Mock private EmbeddingAdapterResolver embeddingAdapterResolver;
    @Mock private EmbeddingAdapter embeddingAdapter;

    private MessageEmbeddingService service;

    @BeforeEach
    void setUp() {
        service = new MessageEmbeddingService(messageRepository, embeddingAdapterResolver);
    }

    @Test
    void embedsMessageWithSubstantiveContent() {
        ChatMessage msg = new ChatMessage("thread", TENANT,
                MessageRole.USER, "This is a substantive message for testing",
                "text/plain");
        when(embeddingAdapterResolver.resolve(TENANT))
                .thenReturn(Optional.of(embeddingAdapter));
        when(messageRepository.findByIdAndTenantId(msg.getId(), TENANT))
                .thenReturn(Optional.of(msg));
        when(embeddingAdapter.encode(any()))
                .thenReturn(new float[]{0.1f, 0.2f, 0.3f});
        when(embeddingAdapter.dimensions()).thenReturn(3);
        when(messageRepository.updateEmbeddingIfCurrent(
                eq(msg.getId()), eq(TENANT), anyString(), any(Instant.class)))
                .thenReturn(1);

        service.embedAsync(msg.getId(), TENANT);

        verify(messageRepository).updateEmbeddingIfCurrent(
                eq(msg.getId()), eq(TENANT), anyString(), any(Instant.class));
    }

    @Test
    void skipsWhenNoEmbeddingAdapter() {
        when(embeddingAdapterResolver.resolve(TENANT))
                .thenReturn(Optional.empty());

        service.embedAsync("msg-1", TENANT);

        verify(messageRepository, never()).updateEmbeddingIfCurrent(
                any(), any(), any(), any());
    }

    @Test
    void skipsShortContent() {
        ChatMessage msg = new ChatMessage("thread", TENANT,
                MessageRole.USER, "short", "text/plain");
        when(embeddingAdapterResolver.resolve(TENANT))
                .thenReturn(Optional.of(embeddingAdapter));
        when(messageRepository.findByIdAndTenantId(msg.getId(), TENANT))
                .thenReturn(Optional.of(msg));

        service.embedAsync(msg.getId(), TENANT);

        verify(messageRepository, never()).updateEmbeddingIfCurrent(
                any(), any(), any(), any());
    }

    @Test
    void skipsAlreadyEmbeddedMessage() {
        ChatMessage msg = new ChatMessage("thread", TENANT,
                MessageRole.USER, "Already embedded message content here",
                "text/plain");
        msg.setEmbedding("[0.1,0.2,0.3]");
        when(embeddingAdapterResolver.resolve(TENANT))
                .thenReturn(Optional.of(embeddingAdapter));
        when(messageRepository.findByIdAndTenantId(msg.getId(), TENANT))
                .thenReturn(Optional.of(msg));

        service.embedAsync(msg.getId(), TENANT);

        verify(messageRepository, never()).updateEmbeddingIfCurrent(
                any(), any(), any(), any());
    }

    @Test
    void handlesEncodingErrorGracefully() {
        ChatMessage msg = new ChatMessage("thread", TENANT,
                MessageRole.USER, "This message will fail to encode properly",
                "text/plain");
        when(embeddingAdapterResolver.resolve(TENANT))
                .thenReturn(Optional.of(embeddingAdapter));
        when(messageRepository.findByIdAndTenantId(msg.getId(), TENANT))
                .thenReturn(Optional.of(msg));
        when(embeddingAdapter.encode(any()))
                .thenThrow(new RuntimeException("Encoding failed"));

        service.embedAsync(msg.getId(), TENANT);

        verify(messageRepository, never()).updateEmbeddingIfCurrent(
                any(), any(), any(), any());
    }

    @Test
    void rejectsDimensionMismatch() {
        ChatMessage msg = new ChatMessage("thread", TENANT,
                MessageRole.USER, "This is a substantive message for testing",
                "text/plain");
        when(embeddingAdapterResolver.resolve(TENANT))
                .thenReturn(Optional.of(embeddingAdapter));
        when(messageRepository.findByIdAndTenantId(msg.getId(), TENANT))
                .thenReturn(Optional.of(msg));
        when(embeddingAdapter.encode(any()))
                .thenReturn(new float[]{0.1f, 0.2f, 0.3f});
        when(embeddingAdapter.dimensions()).thenReturn(1536);

        service.embedAsync(msg.getId(), TENANT);

        verify(messageRepository, never()).updateEmbeddingIfCurrent(
                any(), any(), any(), any());
    }

    @Test
    void reEmbedAsyncClearsAndRecomputes() {
        ChatMessage msg = new ChatMessage("thread", TENANT,
                MessageRole.USER, "Content that was edited and needs re-embedding",
                "text/plain");
        msg.setEmbedding("[0.1,0.2,0.3]");
        when(embeddingAdapterResolver.resolve(TENANT))
                .thenReturn(Optional.of(embeddingAdapter));
        when(messageRepository.findByIdAndTenantId(msg.getId(), TENANT))
                .thenReturn(Optional.of(msg));
        when(embeddingAdapter.encode(any()))
                .thenReturn(new float[]{0.4f, 0.5f, 0.6f});
        when(embeddingAdapter.dimensions()).thenReturn(3);
        when(messageRepository.updateEmbeddingIfCurrent(
                eq(msg.getId()), eq(TENANT), anyString(), any(Instant.class)))
                .thenReturn(1);

        service.reEmbedAsync(msg.getId(), TENANT);

        verify(messageRepository).updateEmbeddingIfCurrent(
                eq(msg.getId()), eq(TENANT), anyString(), any(Instant.class));
    }

    @Test
    void reEmbedAsyncClearsEmbeddingForShortContent() {
        ChatMessage msg = new ChatMessage("thread", TENANT,
                MessageRole.USER, "short", "text/plain");
        msg.setEmbedding("[0.1,0.2,0.3]");
        when(embeddingAdapterResolver.resolve(TENANT))
                .thenReturn(Optional.of(embeddingAdapter));
        when(messageRepository.findByIdAndTenantId(msg.getId(), TENANT))
                .thenReturn(Optional.of(msg));
        when(messageRepository.updateEmbeddingIfCurrent(
                eq(msg.getId()), eq(TENANT), isNull(), any(Instant.class)))
                .thenReturn(1);

        service.reEmbedAsync(msg.getId(), TENANT);

        verify(messageRepository).updateEmbeddingIfCurrent(
                eq(msg.getId()), eq(TENANT), isNull(), any(Instant.class));
    }
}
