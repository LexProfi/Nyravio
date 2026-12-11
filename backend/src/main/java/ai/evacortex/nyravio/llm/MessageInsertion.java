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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class MessageInsertion {

    private MessageInsertion() {}

    public static List<MessageEntry> insertAfterLastSystem(
            List<MessageEntry> messages, MessageEntry entry) {
        return insertAfterLastSystem(messages, List.of(entry));
    }

    public static List<MessageEntry> insertAfterLastSystem(
            List<MessageEntry> messages, List<MessageEntry> entries) {
        if (entries == null || entries.isEmpty()) {
            return messages;
        }
        List<MessageEntry> source = messages != null
                ? messages : List.of();
        int insertionIndex = findInsertionIndex(source);
        List<MessageEntry> result = new ArrayList<>(
                source.size() + entries.size());
        result.addAll(source.subList(0, insertionIndex));
        result.addAll(entries);
        result.addAll(source.subList(insertionIndex, source.size()));
        return Collections.unmodifiableList(result);
    }

    /** Insert before the last genuine USER message (not service-injected),
     *  placing content adjacent to the current user query. */
    public static List<MessageEntry> insertBeforeLastUser(
            List<MessageEntry> messages, MessageEntry entry) {
        return insertBeforeLastUser(messages, List.of(entry));
    }

    public static List<MessageEntry> insertBeforeLastUser(
            List<MessageEntry> messages, List<MessageEntry> entries) {
        if (entries == null || entries.isEmpty()) {
            return messages;
        }
        List<MessageEntry> source = messages != null
                ? messages : List.of();
        int insertionIndex = findLastUserIndex(source);
        List<MessageEntry> result = new ArrayList<>(
                source.size() + entries.size());
        result.addAll(source.subList(0, insertionIndex));
        result.addAll(entries);
        result.addAll(source.subList(insertionIndex, source.size()));
        return Collections.unmodifiableList(result);
    }

    private static int findLastUserIndex(List<MessageEntry> messages) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            MessageEntry msg = messages.get(i);
            if (msg.role() == LlmRole.USER && msg.name() == null) {
                return i;
            }
        }
        // No genuine user message found — fall back to after system
        return findInsertionIndex(messages);
    }

    private static int findInsertionIndex(List<MessageEntry> messages) {
        int lastSystemIndex = -1;
        for (int i = 0; i < messages.size(); i++) {
            LlmRole role = messages.get(i).role();
            if (role == LlmRole.SYSTEM || role == LlmRole.DEVELOPER) {
                lastSystemIndex = i;
            }
        }
        return lastSystemIndex + 1;
    }
}
