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
package ai.evacortex.nyravio.llm;

import ai.evacortex.nyravio.chat.ChatMessage;
import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.ThreadService;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The server, not the browser cache, owns the conversation transcript sent to
 * the model. Only the latest user message is accepted from the client.
 */
@Service
public class ManagedConversationHistoryService {

    private static final int MAX_HISTORY_MESSAGES = 1000;

    private final ThreadService threadService;
    private final MessageRepository messageRepository;

    public ManagedConversationHistoryService(ThreadService threadService,
                                             MessageRepository messageRepository) {
        this.threadService = threadService;
        this.messageRepository = messageRepository;
    }

    @Transactional(readOnly = true)
    public List<MessageEntry> forNewUserMessage(String threadId,
                                                String tenantId,
                                                String userId,
                                                String newContent) {
        if (newContent == null || newContent.isBlank()) {
            throw new IllegalArgumentException("A new user message is required");
        }
        // Enforce tenant AND owner before accessing messages by thread ID.
        threadService.getThread(threadId, tenantId, userId);

        var page = messageRepository.findAllByThreadIdOrderByCreatedAtDesc(
                threadId, PageRequest.of(0, MAX_HISTORY_MESSAGES));
        List<ChatMessage> persisted = new ArrayList<>(page.getContent());
        Collections.reverse(persisted);

        List<MessageEntry> history = new ArrayList<>(persisted.size() + 1);
        boolean completeFromTurnStart = !page.hasNext();
        for (ChatMessage message : persisted) {
            if (message.isTruncated()) {
                continue;
            }
            // When a long history is paged, discard the incomplete leading
            // assistant/tool chain rather than creating orphan tool messages.
            if (!completeFromTurnStart) {
                if (message.getRole() != ai.evacortex.nyravio.chat.MessageRole.USER) {
                    continue;
                }
                completeFromTurnStart = true;
            }
            history.add(new MessageEntry(
                    LlmRole.valueOf(message.getRole().name()),
                    message.getContent(),
                    message.getToolCallId(),
                    message.getToolCalls()));
        }
        List<MessageEntry> safeHistory = sanitizeToolHistory(history);
        safeHistory.add(new MessageEntry(LlmRole.USER, newContent, null, null));
        return List.copyOf(safeHistory);
    }

    /**
     * A persisted conversation may contain an incomplete tool execution after
     * cancellation or a process crash. Never send unmatched tool results or
     * tool-call declarations to providers that require exact pairing.
     */
    /**
     * Compatibility path for regeneration clients that still send a truncated
     * visible transcript. It must correspond to a contiguous sequence of
     * actual persisted messages. Never trust roles, text or tool metadata
     * supplied in a request as the authoritative source of chat history.
     */
    @Transactional(readOnly = true)
    public List<MessageEntry> forVerifiedLegacyPrefix(
            String threadId, String tenantId, String userId,
            List<MessageEntry> supplied) {
        if (supplied == null || supplied.isEmpty()
                || supplied.getLast().role() != LlmRole.USER) {
            throw new IllegalArgumentException(
                    "Legacy regeneration requires a persisted user question");
        }
        threadService.getThread(threadId, tenantId, userId);
        var page = messageRepository.findAllByThreadIdOrderByCreatedAtDesc(
                threadId, PageRequest.of(0, MAX_HISTORY_MESSAGES));
        List<ChatMessage> stored = new ArrayList<>(page.getContent());
        Collections.reverse(stored);

        List<Integer> visible = new ArrayList<>();
        for (int i = 0; i < stored.size(); i++) {
            ChatMessage message = stored.get(i);
            if (message.isTruncated()
                    || message.getRole() == ai.evacortex.nyravio.chat.MessageRole.TOOL
                    || (message.getRole() == ai.evacortex.nyravio.chat.MessageRole.ASSISTANT
                        && message.getToolCalls() != null
                        && !message.getToolCalls().isBlank())) {
                continue;
            }
            visible.add(i);
        }

        int end = -1;
        for (int start = 0; start + supplied.size() <= visible.size(); start++) {
            boolean match = true;
            for (int j = 0; j < supplied.size(); j++) {
                ChatMessage original = stored.get(visible.get(start + j));
                MessageEntry incoming = supplied.get(j);
                if (incoming.role() != LlmRole.valueOf(original.getRole().name())
                        || !java.util.Objects.equals(incoming.content(),
                                original.getContent())
                        || incoming.toolCalls() != null
                        || incoming.toolCallId() != null) {
                    match = false;
                    break;
                }
            }
            if (match) {
                end = visible.get(start + supplied.size() - 1) + 1;
            }
        }
        if (end < 0) {
            throw new IllegalArgumentException(
                    "Client transcript does not match stored conversation history");
        }

        List<MessageEntry> prefix = new ArrayList<>();
        boolean started = !page.hasNext();
        for (ChatMessage message : stored.subList(0, end)) {
            if (message.isTruncated()) {
                continue;
            }
            if (!started) {
                if (message.getRole() != ai.evacortex.nyravio.chat.MessageRole.USER) {
                    continue;
                }
                started = true;
            }
            prefix.add(new MessageEntry(LlmRole.valueOf(message.getRole().name()),
                    message.getContent(), message.getToolCallId(), message.getToolCalls()));
        }
        return List.copyOf(sanitizeToolHistory(prefix));
    }

    static List<MessageEntry> sanitizeToolHistory(List<MessageEntry> history) {
        return ToolCallIntegrity.sanitize(history);
    }

}
