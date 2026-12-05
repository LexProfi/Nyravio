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
package ai.evacortex.nyravio.memory;

import ai.evacortex.nyravio.chat.ChatMessage;
import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.MessageRole;
import ai.evacortex.nyravio.chat.ThreadRepository;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Validates that a prepared user message is a legitimate authoritative source
 * for grounding a memory fact.
 *
 * <p>Runs in its own short read-only transaction, separate from the write
 * transaction in {@link PersonalMemoryService}. This ensures grounding
 * verification does not hold write locks during validation.</p>
 */
@Service
public class MemoryGroundingService {

    private final MessageRepository messageRepository;
    private final ThreadRepository threadRepository;

    public MemoryGroundingService(MessageRepository messageRepository,
                                   ThreadRepository threadRepository) {
        this.messageRepository = messageRepository;
        this.threadRepository = threadRepository;
    }

    /**
     * Result of grounding verification.
     */
    public record GroundingResult(boolean valid, String reason, String sourceMessageId) {

        public static final GroundingResult SKIPPED =
                new GroundingResult(true, null, null);

        public static GroundingResult valid(String messageId) {
            return new GroundingResult(true, null, messageId);
        }

        public static GroundingResult failed(String reason) {
            return new GroundingResult(false, reason, null);
        }
    }

    /**
     * Verifies that the given prepared user message ID refers to a valid
     * authoritative source for memory fact grounding.
     *
     * @param preparedUserMessageId the message ID to verify (nullable)
     * @param tenantId              tenant isolation key
     * @param userId                the user who should own the conversation
     * @param conversationId        the current conversation thread (nullable)
     * @return grounding result — {@code SKIPPED} if no message ID provided,
     *         {@code valid} if all checks pass, {@code failed} with reason otherwise
     */
    @Transactional(readOnly = true)
    public GroundingResult verifySource(String preparedUserMessageId,
                                         String tenantId,
                                         String userId,
                                         String conversationId) {
        if (preparedUserMessageId == null || preparedUserMessageId.isBlank()) {
            return GroundingResult.SKIPPED;
        }

        Optional<ChatMessage> messageOpt =
                messageRepository.findByIdAndTenantId(preparedUserMessageId, tenantId);
        if (messageOpt.isEmpty()) {
            return GroundingResult.failed("source message not found");
        }

        ChatMessage message = messageOpt.get();

        if (message.getRole() != MessageRole.USER) {
            return GroundingResult.failed("source message is not a user message");
        }

        if (message.isTruncated()) {
            return GroundingResult.failed("source message is on a truncated branch");
        }

        Optional<ChatThread> threadOpt =
                threadRepository.findByIdAndTenantId(message.getThreadId(), tenantId);
        if (threadOpt.isEmpty()) {
            return GroundingResult.failed("source message thread not found");
        }

        ChatThread thread = threadOpt.get();
        if (!thread.getOwnerId().equals(userId)) {
            return GroundingResult.failed(
                    "source message belongs to a different user's conversation");
        }

        if (conversationId != null
                && !message.getThreadId().equals(conversationId)) {
            return GroundingResult.failed(
                    "source message is from a different conversation");
        }

        return GroundingResult.valid(preparedUserMessageId);
    }
}
