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

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

@Service
public class ConversationExportService {

    private static final DateTimeFormatter DATE_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.ROOT)
                    .withZone(ZoneOffset.UTC);

    private final MessageRepository messageRepository;
    private final PublicationAccess access;
    private final int maxExportMessages;

    public ConversationExportService(MessageRepository messageRepository,
                                     ChatProperties properties, PublicationAccess access) {
        this.access = access;
        this.messageRepository = messageRepository;
        this.maxExportMessages = properties.maxExportMessages();
    }

    public String exportAsMarkdown(ChatThread thread) {
        String headId = thread.getActiveHeadMessageId();
        List<ChatMessage> messages;
        if (headId != null) {
            messages = messageRepository.findAncestorChain(
                    thread.getId(), headId, maxExportMessages);
        } else {
            messages = messageRepository
                    .findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(
                            thread.getId(), PageRequest.of(0, maxExportMessages))
                    .getContent();
        }

        var dependencies = messages.stream()
                .filter(m -> m.getMetadata() != null && m.getMetadata().contains("\"privateReferences\""))
                .flatMap(m -> access.dependencies(m.getMetadata(), thread.getProjectId()).stream())
                .distinct().limit(501).toList();
        if (dependencies.size() > 500 || !dependencies.isEmpty()
                && !access.permitted(thread.getTenantId(), thread.getOwnerId(), thread.getProjectId(), dependencies)) {
            throw new ThreadNotFoundException();
        }

        StringBuilder sb = new StringBuilder();

        // Header
        String title = thread.getTitle() != null && !thread.getTitle().isBlank()
                ? thread.getTitle() : "Untitled conversation";
        sb.append("# ").append(title).append("\n\n");
        if (thread.getCreatedAt() != null) {
            sb.append("**Date:** ").append(DATE_FMT.format(thread.getCreatedAt())).append("\n");
        }
        if (thread.getModelId() != null) {
            sb.append("**Model:** ").append(thread.getModelId()).append("\n");
        }
        sb.append("\n---\n\n");

        // Messages
        for (ChatMessage msg : messages) {
            if (msg.getRole() == MessageRole.TOOL) {
                continue;
            }
            if (msg.getContent() == null || msg.getContent().isBlank()) {
                continue;
            }

            String roleLabel = formatRole(msg.getRole());
            sb.append("### ").append(roleLabel);
            if (msg.getModelId() != null && msg.getRole() == MessageRole.ASSISTANT) {
                sb.append(" (").append(msg.getModelId()).append(")");
            }
            sb.append("\n\n");
            sb.append(msg.getContent().strip());
            sb.append("\n\n");
        }

        return sb.toString().stripTrailing() + "\n";
    }

    private static String formatRole(MessageRole role) {
        if (role == null) return "Unknown";
        return switch (role) {
            case USER -> "User";
            case ASSISTANT -> "Assistant";
            case SYSTEM -> "System";
            case TOOL -> "Tool";
        };
    }
}
