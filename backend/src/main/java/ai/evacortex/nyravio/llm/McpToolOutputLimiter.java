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

    /**
     * Text fallback used for chat history and text-only LLM tool channels.
     * Images, audio and resources are represented by provenance/metadata,
     * never their raw base64 payload or a fetched remote URL.
     */
    static String normalize(McpJsonRpc.ToolCallResult result) {
        if (result == null) {
            return "";
        }
        java.util.List<McpJsonRpc.ToolCallContent> blocks =
                new java.util.ArrayList<>();
        if (result.content() != null) {
            for (McpJsonRpc.ToolCallContent block : result.content()) {
                if (block == null) continue;
                String type = block.type() != null ? block.type() : "text";
                if ("text".equals(type)) {
                    blocks.add(new McpJsonRpc.ToolCallContent(type, block.text()));
                } else {
                    var raw = block.raw();
                    StringBuilder description = new StringBuilder("[MCP ");
                    description.append(type).append(" content");
                    if (raw != null) {
                        var mime = raw.get("mimeType");
                        if (mime != null && mime.isString()) {
                            description.append(", MIME=").append(mime.asString());
                        }
                        var uri = raw.get("uri");
                        if (uri != null && uri.isString()) {
                            String value = uri.asString();
                            if (value.length() <= 512) {
                                description.append(", uri=").append(value);
                            }
                        }
                    }
                    description.append("]");
                    blocks.add(new McpJsonRpc.ToolCallContent(type,
                            description.toString()));
                }
            }
        }
        if (result.structuredContent() != null
                && !result.structuredContent().isNull()) {
            String structured = result.structuredContent().toString();
            // Preserve structured content text when it fits; otherwise make
            // the truncation explicit rather than generating invalid JSON.
            blocks.add(new McpJsonRpc.ToolCallContent("structuredContent",
                    structured));
        }
        return join(blocks);
    }

    /** Provider-native material is retained only within the byte-size cap. */
    static McpJsonRpc.ToolCallResult boundedRich(
            McpJsonRpc.ToolCallResult result) {
        if (result == null) return null;
        if (result.content() == null || result.content().size() > 64) {
            throw new IllegalArgumentException("MCP content block count exceeded");
        }
        for (McpJsonRpc.ToolCallContent block : result.content()) {
            if (block == null || block.raw() == null) continue;
            if (block.raw().toString().length() > 1024 * 1024) {
                throw new IllegalArgumentException("MCP content block size exceeded");
            }
        }
        return result;
    }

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
