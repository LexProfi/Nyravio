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
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReactionService {

    private static final Logger log = LoggerFactory.getLogger(ReactionService.class);

    private final MessageReactionRepository reactionRepository;
    private final MessageRepository messageRepository;
    private final ChatProperties chatProperties;
    private final AuditService auditService;

    public ReactionService(MessageReactionRepository reactionRepository,
                           MessageRepository messageRepository,
                           ChatProperties chatProperties,
                           AuditService auditService) {
        this.reactionRepository = reactionRepository;
        this.messageRepository = messageRepository;
        this.chatProperties = chatProperties;
        this.auditService = auditService;
    }

    @Transactional
    public ReactionResponse addReaction(String tenantId, String userId,
                                        String messageId, String emoji) {
        ChatMessage message = messageRepository.findById(messageId)
                .filter(m -> m.getTenantId().equals(tenantId))
                .orElseThrow(MessageNotFoundException::new);

        long count = reactionRepository.countByMessageId(messageId);
        if (count >= chatProperties.maxReactionsPerMessage()) {
            throw new IllegalArgumentException(
                    "Maximum reactions per message reached");
        }

        MessageReaction reaction = new MessageReaction(messageId, tenantId, userId, emoji);
        try {
            MessageReaction saved = reactionRepository.save(reaction);

            auditService.record(AuditEntry.builder(tenantId,
                            AuditAction.MESSAGE_REACTION_ADDED,
                            AuditResourceType.MESSAGE_REACTION)
                    .actorId(userId)
                    .resourceId(saved.getId())
                    .details("{\"messageId\":\"" + messageId
                            + "\",\"emoji\":\"" + emoji + "\"}")
                    .build());

            log.info("Reaction added (id={}, messageId={}, emoji={}, tenant={})",
                    saved.getId(), messageId, emoji, tenantId);
            return ReactionResponse.from(saved);
        } catch (DataIntegrityViolationException e) {
            return reactionRepository
                    .findByMessageIdAndUserIdAndEmoji(messageId, userId, emoji)
                    .map(ReactionResponse::from)
                    .orElseThrow(() -> e);
        }
    }

    @Transactional
    public void removeReaction(String tenantId, String userId,
                               String messageId, String emoji) {
        reactionRepository.findByMessageIdAndUserIdAndEmoji(messageId, userId, emoji)
                .ifPresent(reaction -> {
                    if (!reaction.getTenantId().equals(tenantId)) {
                        return;
                    }
                    reactionRepository.delete(reaction);

                    auditService.record(AuditEntry.builder(tenantId,
                                    AuditAction.MESSAGE_REACTION_REMOVED,
                                    AuditResourceType.MESSAGE_REACTION)
                            .actorId(userId)
                            .resourceId(reaction.getId())
                            .details("{\"messageId\":\"" + messageId
                                    + "\",\"emoji\":\"" + emoji + "\"}")
                            .build());

                    log.info("Reaction removed (messageId={}, emoji={}, tenant={})",
                            messageId, emoji, tenantId);
                });
    }

    @Transactional(readOnly = true)
    public Map<String, List<ReactionResponse>> getReactionsForMessages(
            Collection<String> messageIds) {
        if (messageIds.isEmpty()) {
            return Map.of();
        }
        return reactionRepository.findAllByMessageIdIn(messageIds).stream()
                .map(ReactionResponse::from)
                .collect(Collectors.groupingBy(r ->
                        reactionRepository.findById(r.id())
                                .map(MessageReaction::getMessageId)
                                .orElse("")));
    }

    @Transactional(readOnly = true)
    public Map<String, List<ReactionResponse>> batchLoadReactions(
            Collection<String> messageIds) {
        if (messageIds.isEmpty()) {
            return Map.of();
        }
        List<MessageReaction> reactions = reactionRepository.findAllByMessageIdIn(messageIds);
        return reactions.stream()
                .collect(Collectors.groupingBy(
                        MessageReaction::getMessageId,
                        Collectors.mapping(ReactionResponse::from, Collectors.toList())));
    }
}
