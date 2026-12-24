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
                        || node.asString().length() > 255
                        || !expected.add(node.asString())
                        || !validFunctionCall(call)) {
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

    /**
     * The ID alone is insufficient: the replay must translate to a real
     * function invocation on every supported provider. Accept canonical
     * OpenAI history and the native/legacy shapes our adapters support.
     */
    private static boolean validFunctionCall(JsonNode call) {
        if (call == null || !call.isObject()) return false;
        JsonNode type = call.get("type");
        if (type != null && (!type.isString()
                || !("function".equals(type.asString())
                || "tool_use".equals(type.asString())))) return false;
        if (type != null && "function".equals(type.asString())
                && !call.has("function")) return false;
        JsonNode fn = call.has("function") ? call.get("function") : call;
        if (fn == null || !fn.isObject()) return false;
        JsonNode name = fn.get("name");
        if (name == null || !name.isString() || name.asString().isBlank()
                || name.asString().length() > 256) return false;

        // Gemini uses args, Anthropic input, OpenAI arguments. Missing input
        // denotes {} for legacy no-argument tools; present input must be an
        // object, not a scalar, list, or truncated JSON fragment.
        JsonNode args = fn.get("args");
        if (args == null) args = fn.get("input");
        if (args == null) args = fn.get("arguments");
        if (args == null) return true;
        if (args.isObject()) return true;
        if (!args.isString()) return false;
        if (args.asString().isBlank()) return true;
        try {
            JsonNode decoded = JSON.readTree(args.asString());
            return decoded != null && decoded.isObject();
        } catch (Exception invalid) {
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
                    for (int member = i; member < end; member++) {
                        clean.add(normalizeToolMetadata(history.get(member)));
                    }
                }
                i = end;
                continue;
            }
            clean.add(normalizeToolMetadata(message));
            i++;
        }
        return clean;
    }
    private static MessageEntry normalizeToolMetadata(MessageEntry message) {
        String callId = message.role() == LlmRole.TOOL ? message.toolCallId() : null;
        String calls = message.role() == LlmRole.ASSISTANT && message.toolCalls() != null
                && !message.toolCalls().isBlank() ? message.toolCalls() : null;
        if (java.util.Objects.equals(callId, message.toolCallId())
                && java.util.Objects.equals(calls, message.toolCalls())) {
            return message;
        }
        return new MessageEntry(message.role(), message.content(), callId, calls,
                message.richToolContent(), message.name(), message.evidence(), message.origin());
    }
}
