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
import ai.evacortex.nyravio.chat.MessageRole;
import java.util.List;
import java.util.Locale;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

@Component
class SnippetGenerator {

    private final MessageRepository messageRepository;

    SnippetGenerator(MessageRepository messageRepository) {
        this.messageRepository = messageRepository;
    }

    String generate(String threadId, String query,
                    int messageFetchLimit, int snippetMaxLength) {
        List<ChatMessage> messages = messageRepository
                .findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(
                        threadId, PageRequest.of(0, messageFetchLimit))
                .getContent();

        List<ChatMessage> candidates = messages.stream()
                .filter(m -> m.getRole() != MessageRole.SYSTEM)
                .filter(m -> m.getContent() != null && !m.getContent().isBlank())
                .toList();

        if (candidates.isEmpty()) {
            return "";
        }

        String[] terms = query.strip().split("\\s+");

        ChatMessage bestMatch = null;
        int bestCount = 0;

        for (ChatMessage msg : candidates) {
            String lower = msg.getContent().toLowerCase(Locale.ROOT);
            int count = 0;
            for (String term : terms) {
                if (lower.contains(term.toLowerCase(Locale.ROOT))) {
                    count++;
                }
            }
            if (count > bestCount) {
                bestCount = count;
                bestMatch = msg;
            }
        }

        if (bestMatch == null || bestCount == 0) {
            return fallbackSnippet(candidates.getFirst().getContent(), snippetMaxLength);
        }

        return extractWindow(bestMatch.getContent(), terms, snippetMaxLength);
    }

    private String extractWindow(String content, String[] terms, int maxLength) {
        if (content.length() <= maxLength) {
            return content;
        }

        String lower = content.toLowerCase(Locale.ROOT);
        int matchIndex = -1;
        for (String term : terms) {
            int idx = lower.indexOf(term.toLowerCase(Locale.ROOT));
            if (idx >= 0) {
                matchIndex = idx;
                break;
            }
        }

        if (matchIndex < 0) {
            return fallbackSnippet(content, maxLength);
        }

        int beforeChars = 80;
        int start = Math.max(0, matchIndex - beforeChars);
        int end = Math.min(content.length(), start + maxLength);

        if (end - start < maxLength && start > 0) {
            start = Math.max(0, end - maxLength);
        }

        StringBuilder sb = new StringBuilder();
        if (start > 0) {
            sb.append("\u2026");
        }
        sb.append(content, start, end);
        if (end < content.length()) {
            sb.append("\u2026");
        }
        return sb.toString();
    }

    private String fallbackSnippet(String content, int maxLength) {
        if (content.length() <= maxLength) {
            return content;
        }
        return content.substring(0, maxLength) + "\u2026";
    }
}
