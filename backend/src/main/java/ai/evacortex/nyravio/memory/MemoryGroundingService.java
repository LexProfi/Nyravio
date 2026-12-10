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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Structural provenance verification for tool-extracted facts.
 * Confirms that the cited source message exists, belongs to the
 * correct tenant and user, and has not been truncated. Does not
 * perform semantic analysis — the content relevance of a fact
 * relative to its source is the model's responsibility.
 *
 * <p>The structural provenance invariant prevents provenance
 * escalation: an assistant-role source always yields
 * {@link OriginAuthor#ASSISTANT} regardless of the model's hint.
 */
@Service
public class MemoryGroundingService {

    private static final Logger log =
            LoggerFactory.getLogger(MemoryGroundingService.class);

    public record GroundingResult(
            boolean valid,
            String reason,
            String sourceMessageId,
            OriginAuthor resolvedOriginAuthor,
            int sourceMessageRevision
    ) {
        static final GroundingResult SKIPPED =
                new GroundingResult(true, "no_source_reference",
                        null, null, 0);

        static GroundingResult success(String messageId,
                                        OriginAuthor origin,
                                        int revision) {
            return new GroundingResult(true, null,
                    messageId, origin, revision);
        }

        static GroundingResult failure(String reason) {
            return new GroundingResult(false, reason,
                    null, null, 0);
        }
    }

    private final MessageRepository messageRepository;
    private final ThreadRepository threadRepository;

    public MemoryGroundingService(MessageRepository messageRepository,
                                   ThreadRepository threadRepository) {
        this.messageRepository = messageRepository;
        this.threadRepository = threadRepository;
    }

    /**
     * Verifies the source message for a tool-extracted fact by explicit
     * message ID.
     */
    @Transactional(readOnly = true)
    public GroundingResult verifySource(String sourceMessageId,
                                         String tenantId,
                                         String userId,
                                         String conversationId,
                                         String originHint,
                                         Integer expectedRevision) {
        if (sourceMessageId == null || sourceMessageId.isBlank()) {
            return GroundingResult.SKIPPED;
        }

        Optional<ChatMessage> messageOpt =
                messageRepository.findByIdAndTenantId(sourceMessageId, tenantId);
        if (messageOpt.isEmpty()) {
            return GroundingResult.failure("source_message_not_found");
        }

        return verifyMessage(messageOpt.get(), tenantId, userId,
                conversationId, originHint, expectedRevision);
    }

    /**
     * Verifies the extraction basis by finding the most recent user message
     * in the conversation. Used when no explicit source message ID is
     * available in the tool dispatch context.
     *
     * @return grounding result with the resolved user message as source
     */
    @Transactional(readOnly = true)
    public GroundingResult verifyConversationSource(String tenantId,
                                                     String userId,
                                                     String conversationId,
                                                     String originHint) {
        if (conversationId == null || conversationId.isBlank()) {
            return GroundingResult.failure("no_conversation_context");
        }

        // Verify thread ownership first
        Optional<ChatThread> threadOpt =
                threadRepository.findByIdAndTenantId(conversationId, tenantId);
        if (threadOpt.isEmpty()) {
            return GroundingResult.failure("conversation_not_found");
        }
        ChatThread thread = threadOpt.get();
        if (!userId.equals(thread.getOwnerId())) {
            return GroundingResult.failure("conversation_wrong_owner");
        }

        // Find the most recent user message in the conversation
        Optional<ChatMessage> messageOpt = messageRepository
                .findFirstByThreadIdAndRoleAndTruncatedFalseOrderByCreatedAtDescIdDesc(
                        conversationId, MessageRole.USER);
        if (messageOpt.isEmpty()) {
            return GroundingResult.failure("no_user_message_in_conversation");
        }

        ChatMessage message = messageOpt.get();
        // Verify tenant isolation
        if (!tenantId.equals(message.getTenantId())) {
            return GroundingResult.failure("source_message_tenant_mismatch");
        }

        OriginAuthor resolved = resolveOriginAuthor(message.getRole(), originHint);
        return GroundingResult.success(message.getId(), resolved,
                message.getEditCount());
    }

    private GroundingResult verifyMessage(ChatMessage message,
                                           String tenantId,
                                           String userId,
                                           String conversationId,
                                           String originHint,
                                           Integer expectedRevision) {
        if (message.isTruncated()) {
            return GroundingResult.failure("source_message_truncated");
        }

        if (conversationId != null && !conversationId.equals(message.getThreadId())) {
            return GroundingResult.failure("source_message_wrong_conversation");
        }

        Optional<ChatThread> threadOpt =
                threadRepository.findByIdAndTenantId(message.getThreadId(), tenantId);
        if (threadOpt.isEmpty()) {
            return GroundingResult.failure("source_thread_not_found");
        }
        ChatThread thread = threadOpt.get();
        if (!userId.equals(thread.getOwnerId())) {
            return GroundingResult.failure("source_thread_wrong_owner");
        }

        int actualRevision = message.getEditCount();
        if (expectedRevision != null && expectedRevision != actualRevision) {
            return GroundingResult.failure("source_message_revision_mismatch");
        }

        OriginAuthor resolved = resolveOriginAuthor(message.getRole(), originHint);
        return GroundingResult.success(message.getId(), resolved, actualRevision);
    }

    /**
     * Derives the origin author from the source message role.
     * The model's origin hint is only respected for user-role messages.
     * Assistant-role messages always produce ASSISTANT — this prevents
     * provenance escalation where a model restatement is cited as
     * user-origin evidence.
     */
    private OriginAuthor resolveOriginAuthor(MessageRole role,
                                              String originHint) {
        return switch (role) {
            case USER -> {
                if ("inferred".equalsIgnoreCase(originHint)) {
                    yield OriginAuthor.ASSISTANT;
                }
                yield OriginAuthor.USER;
            }
            case ASSISTANT -> OriginAuthor.ASSISTANT;
            default -> OriginAuthor.UNKNOWN;
        };
    }
}
