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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Validates tool-call result identity and preserves atomic provider-level tool
 * exchanges. This is independent of persistence and provider adapters.
 */
public final class ToolCallIntegrity {
    private static final ObjectMapper JSON = new ObjectMapper();

    private ToolCallIntegrity() {}

    public static boolean complete(MessageEntry assistant, List<MessageEntry> results) {
        if (assistant == null || assistant.role() != LlmRole.ASSISTANT
                || assistant.toolCalls() == null || assistant.toolCalls().isBlank()
                || results == null || results.isEmpty()) {
            return false;
        }
        try {
            JsonNode calls = JSON.readTree(assistant.toolCalls());
            if (calls == null || !calls.isArray() || calls.isEmpty()) {
                return false;
            }
            Set<String> expected = new LinkedHashSet<>();
            for (JsonNode call : calls) {
                JsonNode node = call.get("id");
                if (node == null || !node.isString() || node.asString().isBlank()
                        || !expected.add(node.asString())) {
                    return false;
                }
            }
            Set<String> actual = new LinkedHashSet<>();
            for (MessageEntry result : results) {
                if (result.role() != LlmRole.TOOL || result.toolCallId() == null
                        || !actual.add(result.toolCallId())) {
                    return false;
                }
            }
            return expected.equals(actual);
        } catch (Exception invalidJson) {
            return false;
        }
    }

    public static List<MessageEntry> sanitize(List<MessageEntry> history) {
        List<MessageEntry> clean = new ArrayList<>(history.size());
        for (int i = 0; i < history.size();) {
            MessageEntry message = history.get(i);
            if (message.role() == LlmRole.TOOL) {
                i++;
                continue;
            }
            if (message.role() == LlmRole.ASSISTANT
                    && message.toolCalls() != null && !message.toolCalls().isBlank()) {
                int end = i + 1;
                while (end < history.size()
                        && history.get(end).role() == LlmRole.TOOL) {
                    end++;
                }
                if (complete(message, history.subList(i + 1, end))) {
                    clean.addAll(history.subList(i, end));
                }
                i = end;
                continue;
            }
            clean.add(message);
            i++;
        }
        return clean;
    }
}
