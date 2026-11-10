/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.llm;

import ai.evacortex.nyravio.toolserver.McpJsonRpc;
import java.util.List;

/**
 * Bounds successful MCP tool text before it enters the SSE stream, persisted
 * history, or the next LLM request. This is not an HTTP transport size limit.
 */
final class McpToolOutputLimiter {
    static final int MAX_RESULT_CHARS = 65_536;
    static final String TRUNCATION_NOTICE = "\n[Tool output truncated]";

    private McpToolOutputLimiter() {}

    static String join(List<McpJsonRpc.ToolCallContent> blocks) {
        if (blocks == null || blocks.isEmpty()) {
            return "";
        }
        StringBuilder output = new StringBuilder();
        boolean first = true;
        for (McpJsonRpc.ToolCallContent block : blocks) {
            if (block == null) {
                continue;
            }
            String text = block.text() == null ? "" : block.text();
            int separator = first ? 0 : 1;
            int remaining = MAX_RESULT_CHARS - output.length();
            if (separator > remaining || text.length() > remaining - separator) {
                if (!first && remaining > 0) {
                    output.append('\n');
                    remaining--;
                }
                int copy = Math.min(remaining, text.length());
                // Avoid creating an unpaired UTF-16 high surrogate at the cut.
                if (copy > 0 && copy < text.length()
                        && Character.isHighSurrogate(text.charAt(copy - 1))
                        && Character.isLowSurrogate(text.charAt(copy))) {
                    copy--;
                }
                output.append(text, 0, copy);
                return output.append(TRUNCATION_NOTICE).toString();
            }
            if (!first) {
                output.append('\n');
            }
            output.append(text);
            first = false;
        }
        return output.toString();
    }
}
