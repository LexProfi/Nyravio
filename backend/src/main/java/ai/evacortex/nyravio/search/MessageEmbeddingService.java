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

import ai.evacortex.nyravio.chat.ChatMessage;
import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.embedding.EmbeddingAdapter;
import ai.evacortex.nyravio.embedding.EmbeddingAdapterResolver;
import ai.evacortex.nyravio.embedding.VectorSerializer;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

/**
 * Asynchronously embeds chat message content for semantic search.
 *
 * <p>Only user and assistant messages with substantive content are embedded.
 * Tool calls and system messages are excluded. Embedding failures are
 * silently logged — search degrades to keyword-only for unembedded messages.
 *
 * <p>Validates returned vector dimensions against the adapter's declared
 * dimensionality to catch mismatches between the embedding provider and
 * the database column before a cryptic pgvector error occurs.
 */
@Service
public class MessageEmbeddingService {

    private static final Logger log = LoggerFactory.getLogger(MessageEmbeddingService.class);

    static final int MIN_CONTENT_LENGTH = 10;

    private final MessageRepository messageRepository;
    private final EmbeddingAdapterResolver embeddingAdapterResolver;

    MessageEmbeddingService(MessageRepository messageRepository,
                            EmbeddingAdapterResolver embeddingAdapterResolver) {
        this.messageRepository = messageRepository;
        this.embeddingAdapterResolver = embeddingAdapterResolver;
    }

    /**
     * Embeds a new message asynchronously if no embedding is present yet.
     * Uses tenant-scoped lookups and writes to prevent cross-tenant leaks.
     * The external HTTP call to the embedding provider is performed outside
     * the database transaction to avoid holding connections during network I/O.
     */
    @Async
    public void embedAsync(String messageId, String tenantId) {
        try {
            Optional<EmbeddingAdapter> adapterOpt = embeddingAdapterResolver.resolve(tenantId);
            if (adapterOpt.isEmpty()) {
                return;
            }

            Optional<ChatMessage> msgOpt = messageRepository.findByIdAndTenantId(messageId, tenantId);
            if (msgOpt.isEmpty()) {
                return;
            }

            ChatMessage msg = msgOpt.get();
            if (msg.getEmbedding() != null) {
                return;
            }

            embedAndStore(msg, tenantId, adapterOpt.get());
        } catch (Exception e) {
            log.debug("Failed to embed message {}: {}", messageId, e.getMessage());
        }
    }

    /**
     * Clears the existing embedding and re-computes it asynchronously.
     * Called after message content is edited or patched.  Uses optimistic
     * concurrency on {@code updatedAt} to prevent a stale embedding from
     * overwriting a newer edit's embedding.
     */
    @Async
    public void reEmbedAsync(String messageId, String tenantId) {
        try {
            Optional<EmbeddingAdapter> adapterOpt = embeddingAdapterResolver.resolve(tenantId);
            if (adapterOpt.isEmpty()) {
                return;
            }

            Optional<ChatMessage> msgOpt = messageRepository.findByIdAndTenantId(messageId, tenantId);
            if (msgOpt.isEmpty()) {
                return;
            }

            ChatMessage msg = msgOpt.get();

            String content = msg.getContent();
            if (content == null || content.length() < MIN_CONTENT_LENGTH) {
                messageRepository.updateEmbeddingIfCurrent(
                        messageId, tenantId, null, msg.getCreatedAt());
                return;
            }

            embedAndStore(msg, tenantId, adapterOpt.get());
        } catch (Exception e) {
            log.debug("Failed to re-embed message {}: {}", messageId, e.getMessage());
        }
    }

    /**
     * Encodes the message content (network I/O, not transactional) and then
     * writes the result with an optimistic version guard on {@code updatedAt}.
     */
    private void embedAndStore(ChatMessage msg, String tenantId, EmbeddingAdapter adapter) {
        String content = msg.getContent();
        if (content == null || content.length() < MIN_CONTENT_LENGTH) {
            return;
        }

        // Network I/O — intentionally outside any @Transactional boundary.
        float[] vector = adapter.encode(content);
        int expected = adapter.dimensions();
        if (vector.length != expected) {
            log.warn("Embedding dimension mismatch for message {}: "
                    + "got {} but expected {}. Skipping storage.",
                    msg.getId(), vector.length, expected);
            return;
        }

        String serialized = VectorSerializer.serialize(vector);
        int updated = messageRepository.updateEmbeddingIfCurrent(
                msg.getId(), tenantId, serialized, msg.getCreatedAt());
        if (updated == 0) {
            log.debug("Embedding for message {} discarded — message was "
                    + "edited or deleted since embedding started", msg.getId());
        }
    }
}
