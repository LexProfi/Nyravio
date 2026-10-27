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
import ai.evacortex.nyravio.llm.ToolDefinition;
import java.util.List;

public final class TokenEstimator {

    static final int CHARS_PER_TOKEN = 4;
    static final int MESSAGE_OVERHEAD = 4;
    static final int TOOL_OVERHEAD = 8;

    private TokenEstimator() {}

    public static int estimate(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        return (text.length() + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN;
    }

    public static int estimateMessage(MessageEntry msg) {
        if (msg == null) {
            return MESSAGE_OVERHEAD;
        }
        int tokens = estimate(msg.content()) + MESSAGE_OVERHEAD;
        if (msg.toolCalls() != null) {
            tokens += estimate(msg.toolCalls());
        }
        return tokens;
    }

    public static int estimate(List<MessageEntry> messages) {
        if (messages == null || messages.isEmpty()) {
            return 0;
        }
        int total = 0;
        for (MessageEntry msg : messages) {
            total += estimateMessage(msg);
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
}
