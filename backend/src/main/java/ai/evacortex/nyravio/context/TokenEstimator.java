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
package ai.evacortex.nyravio.context;

import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.ProviderType;
import ai.evacortex.nyravio.llm.ToolDefinition;
import java.util.List;
import java.util.Locale;

public final class TokenEstimator {

    static final int MESSAGE_OVERHEAD = 4;
    static final int TOOL_OVERHEAD = 8;
    static final double SAFETY_MARGIN = 1.05;

    static final double CHARS_PER_TOKEN_OPENAI = 3.3;
    static final double CHARS_PER_TOKEN_ANTHROPIC = 3.5;
    static final double CHARS_PER_TOKEN_GOOGLE = 3.7;
    static final double CHARS_PER_TOKEN_LOCAL = 3.0;
    static final double CHARS_PER_TOKEN_DEFAULT = 3.0;

    private TokenEstimator() {}

    public static int estimate(String text) {
        return estimate(text, null);
    }

    public static int estimate(String text, ProviderType provider) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        double ratio = charsPerToken(provider);
        int base = (int) Math.ceil(text.length() / ratio);
        return (int) Math.ceil(base * SAFETY_MARGIN);
    }

    public static int estimateMessage(MessageEntry msg) {
        return estimateMessage(msg, null);
    }

    public static int estimateMessage(MessageEntry msg,
                                      ProviderType provider) {
        if (msg == null) {
            return MESSAGE_OVERHEAD;
        }
        int tokens = estimate(msg.content(), provider) + MESSAGE_OVERHEAD;
        if (msg.toolCalls() != null) {
            tokens += estimate(msg.toolCalls(), provider);
        }
        return tokens;
    }

    public static int estimate(List<MessageEntry> messages) {
        return estimate(messages, null);
    }

    public static int estimate(List<MessageEntry> messages,
                               ProviderType provider) {
        if (messages == null || messages.isEmpty()) {
            return 0;
        }
        int total = 0;
        for (MessageEntry msg : messages) {
            total += estimateMessage(msg, provider);
        }
        return total;
    }

    public static int estimateToolDefinition(ToolDefinition tool) {
        return estimate(tool.name())
                + estimate(tool.description())
                + estimate(tool.parametersSchema())
                + TOOL_OVERHEAD;
    }

    public static int estimateToolDefinitions(
            List<ToolDefinition> tools) {
        if (tools == null || tools.isEmpty()) {
            return 0;
        }
        int total = 0;
        for (ToolDefinition tool : tools) {
            total += estimateToolDefinition(tool);
        }
        return total;
    }

    static double charsPerToken(ProviderType provider) {
        if (provider == null) {
            return CHARS_PER_TOKEN_DEFAULT;
        }
        return switch (provider) {
            case OPENAI_COMPATIBLE -> CHARS_PER_TOKEN_OPENAI;
            case ANTHROPIC -> CHARS_PER_TOKEN_ANTHROPIC;
            case GOOGLE -> CHARS_PER_TOKEN_GOOGLE;
            case LOCAL -> CHARS_PER_TOKEN_LOCAL;
        };
    }

    public static ProviderType detectProvider(String modelName) {
        if (modelName == null) {
            return null;
        }
        String lower = modelName.toLowerCase(Locale.ROOT);
        if (lower.startsWith("claude") || lower.contains("anthropic")) {
            return ProviderType.ANTHROPIC;
        }
        if (lower.startsWith("gpt") || lower.startsWith("o1")
                || lower.startsWith("o3")
                || lower.startsWith("o4")) {
            return ProviderType.OPENAI_COMPATIBLE;
        }
        if (lower.startsWith("gemini") || lower.startsWith("models/")) {
            return ProviderType.GOOGLE;
        }
        if (lower.contains("llama") || lower.contains("mistral")
                || lower.contains("qwen") || lower.contains("phi")) {
            return ProviderType.LOCAL;
        }
        return null;
    }
}
