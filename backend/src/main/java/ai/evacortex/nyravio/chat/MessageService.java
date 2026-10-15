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
package ai.evacortex.nyravio.chat;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MessageService {

    private static final Logger log = LoggerFactory.getLogger(MessageService.class);
    static final int MAX_CONTENT_LENGTH = 100_000;
    private static final int DEFAULT_PAGE_SIZE = 50;
    private static final int MAX_PAGE_SIZE = 200;
    private static final String DEFAULT_CONTENT_TYPE = "text/plain";

    private final MessageRepository messageRepository;
    private final ThreadService threadService;
    private final AuditService auditService;

    public MessageService(MessageRepository messageRepository,
                          ThreadService threadService,
                          AuditService auditService) {
        this.messageRepository = messageRepository;
        this.threadService = threadService;
        this.auditService = auditService;
    }

    @Transactional
    public ChatMessage createMessage(String threadId, String tenantId, String ownerId,
                                     MessageRole role, String content, String contentType,
                                     String toolCalls, String toolCallId,
                                     String parentMessageId, Integer tokenCount,
                                     String modelId, String finishReason, String metadata) {
        ChatThread thread = threadService.getThreadForOwner(threadId, tenantId, ownerId);

        if (content != null && content.length() > MAX_CONTENT_LENGTH) {
            throw new IllegalArgumentException(
                    "Message content exceeds maximum length of " + MAX_CONTENT_LENGTH);
        }

        String resolvedContentType = contentType != null ? contentType : DEFAULT_CONTENT_TYPE;

        ChatMessage message = new ChatMessage(threadId, tenantId, role,
                content, resolvedContentType);
        message.setToolCalls(toolCalls);
        message.setToolCallId(toolCallId);
        message.setParentMessageId(parentMessageId);
        message.setTokenCount(tokenCount);
        message.setModelId(modelId);
        message.setFinishReason(finishReason);
        message.setMetadata(metadata);

        ChatMessage saved = messageRepository.save(message);

        thread.setUpdatedAt(Instant.now());

        auditService.record(AuditEntry.builder(tenantId, AuditAction.CREATED,
                        AuditResourceType.MESSAGE)
                .actorId(ownerId)
                .resourceId(saved.getId())
                .details("{\"threadId\":\"" + threadId
                        + "\",\"role\":\"" + role.name() + "\"}")
                .build());

        log.info("Message created (id={}, threadId={}, role={}, tenant={})",
                saved.getId(), threadId, role, tenantId);
        return saved;
    }

    @Transactional(readOnly = true)
    public Page<ChatMessage> listMessages(String threadId, String tenantId,
                                          String ownerId, Pageable pageable) {
        threadService.getThreadForOwner(threadId, tenantId, ownerId);

        Pageable capped = capPageSize(pageable, MAX_PAGE_SIZE, DEFAULT_PAGE_SIZE);
        return messageRepository.findAllByThreadIdOrderByCreatedAtAsc(threadId, capped);
    }

    private static Pageable capPageSize(Pageable pageable, int max, int defaultSize) {
        int size = pageable.getPageSize();
        if (size > max) {
            size = defaultSize;
        }
        return PageRequest.of(pageable.getPageNumber(), size);
    }
}
