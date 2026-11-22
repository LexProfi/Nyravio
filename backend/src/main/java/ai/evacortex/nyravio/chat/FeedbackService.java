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
import java.util.Collection;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FeedbackService {

    private static final Logger log = LoggerFactory.getLogger(FeedbackService.class);

    private final MessageFeedbackRepository feedbackRepository;
    private final MessageRepository messageRepository;
    private final AuditService auditService;

    public FeedbackService(MessageFeedbackRepository feedbackRepository,
                           MessageRepository messageRepository,
                           AuditService auditService) {
        this.feedbackRepository = feedbackRepository;
        this.messageRepository = messageRepository;
        this.auditService = auditService;
    }

    @Transactional
    public FeedbackResponse submitFeedback(String tenantId, String userId,
                                           String messageId, FeedbackRating rating,
                                           String comment) {
        messageRepository.findById(messageId)
                .filter(m -> m.getTenantId().equals(tenantId))
                .orElseThrow(MessageNotFoundException::new);

        MessageFeedback feedback = feedbackRepository
                .findByMessageIdAndUserId(messageId, userId)
                .map(existing -> {
                    existing.setRating(rating);
                    existing.setComment(comment);
                    return existing;
                })
                .orElseGet(() -> new MessageFeedback(
                        messageId, tenantId, userId, rating, comment));

        MessageFeedback saved = feedbackRepository.save(feedback);

        auditService.record(AuditEntry.builder(tenantId,
                        AuditAction.MESSAGE_FEEDBACK_SUBMITTED,
                        AuditResourceType.MESSAGE_FEEDBACK)
                .actorId(userId)
                .resourceId(saved.getId())
                .details("{\"messageId\":\"" + escapeJson(messageId)
                        + "\",\"rating\":\"" + rating.name() + "\"}")
                .build());

        log.info("Feedback submitted (id={}, messageId={}, rating={}, tenant={})",
                saved.getId(), messageId, rating, tenantId);
        return FeedbackResponse.from(saved);
    }

    private static String escapeJson(String value) {
        if (value == null) return "";
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    @Transactional(readOnly = true)
    public Map<String, FeedbackResponse> batchLoadFeedbackForUser(
            Collection<String> messageIds, String userId) {
        if (messageIds.isEmpty()) {
            return Map.of();
        }
        return feedbackRepository.findAllByMessageIdInAndUserId(
                        messageIds, userId, org.springframework.data.domain.PageRequest.of(0, 2_000))
                .stream()
                .collect(Collectors.toMap(
                        MessageFeedback::getMessageId,
                        FeedbackResponse::from,
                        (a, b) -> a));
    }
}
