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
package ai.evacortex.nyravio.tool;

import ai.evacortex.nyravio.llm.RichToolContent;
import ai.evacortex.nyravio.llm.RichToolOutput;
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
     * A plain text provider receives a bounded description of each MCP block.
     * Only text/structured JSON and embedded resource text are admitted as
     * payloads; base64 and opaque metadata never enter the model prompt.
     * resource_link is a reference, not an instruction to fetch the URI.
     */
    static String normalize(RichToolOutput result) {
        if (result == null) return "";
        List<RichToolContent> safe = new java.util.ArrayList<>();
        if (result.content() != null) {
            for (RichToolContent block : result.content()) {
                if (block == null) continue;
                String type = block.type() == null ? "unknown" : block.type();
                var raw = block.raw();
                if ("text".equals(type)) {
                    safe.add(new RichToolContent(type,
                            block.text() == null ? "" : block.text()));
                    continue;
                }
                var payload = raw != null && "resource".equals(type)
                        ? raw.path("resource") : raw;
                StringBuilder description = new StringBuilder("[MCP ");
                description.append(type).append(" content");
                if (payload != null) {
                    var mime = payload.get("mimeType");
                    if (mime != null && mime.isString()
                            && mime.asString().length() < 128) {
                        description.append(", MIME=").append(mime.asString());
                    }
                    var uri = payload.get("uri");
                    if (uri != null && uri.isString()
                            && !uri.asString("").isBlank()) {
                        // Do not forward opaque signed URLs, query tokens,
                        // local file paths or fragments into text-only model
                        // context. Rich blocks keep their original reference
                        // for an explicitly authorized consumer.
                        description.append(", URI reference available");
                    }
                }
                description.append(']');
                safe.add(new RichToolContent("metadata",
                        description.toString()));
                if ("resource".equals(type) && payload != null) {
                    var embeddedText = payload.get("text");
                    if (embeddedText != null && embeddedText.isString()) {
                        safe.add(new RichToolContent("resource_text",
                                embeddedText.asString()));
                    }
                }
            }
        }
        if (result.structuredContent() != null
                && !result.structuredContent().isNull()) {
            safe.add(new RichToolContent("structuredContent",
                    "[MCP structuredContent] " + result.structuredContent().toString()));
        }
        return join(safe);
    }

    /** Bound individual blocks AND aggregate JSON material before LLM use. */
    static RichToolOutput boundedRich(
            RichToolOutput result) {
        if (result == null) return null;
        List<RichToolContent> blocks = result.content();
        if (blocks != null && blocks.size() > 64) {
            throw new IllegalArgumentException("MCP content block count exceeded");
        }
        long total = 0;
        if (result.structuredContent() != null) {
            total = result.structuredContent().toString()
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        }
        if (blocks != null) {
            for (RichToolContent block : blocks) {
                if (block == null) continue;
                if (block.raw() != null) {
                    long count = block.raw().toString()
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
                    if (count > 1024 * 1024) {
                        throw new IllegalArgumentException("MCP content block size exceeded");
                    }
                    total += count;
                } else if (block.text() != null) {
                    total += block.text().getBytes(
                            java.nio.charset.StandardCharsets.UTF_8).length;
                }
            }
        }
        if (total > 2L * 1024 * 1024) {
            throw new IllegalArgumentException("MCP total result byte limit exceeded");
        }
        return result;
    }

    static String join(List<RichToolContent> blocks) {
        if (blocks == null || blocks.isEmpty()) {
            return "";
        }
        StringBuilder output = new StringBuilder();
        boolean first = true;
        for (RichToolContent block : blocks) {
            if (block == null) {
                continue;
            }
            String text = block.text() == null ? "" : block.text();
            int separator = first ? 0 : 1;
            int remaining = MAX_RESULT_CHARS - output.length();
            if (separator > remaining || text.length() > remaining - separator) {
                // The truncation marker itself counts toward the public
                // result limit. Never emit more than MAX_RESULT_CHARS.
                int contentLimit = MAX_RESULT_CHARS - TRUNCATION_NOTICE.length();
                if (output.length() > contentLimit) {
                    output.setLength(contentLimit);
                    if (output.length() > 0
                            && Character.isHighSurrogate(
                                    output.charAt(output.length() - 1))) {
                        output.setLength(output.length() - 1);
                    }
                }
                int available = contentLimit - output.length();
                if (!first && available > 0) {
                    output.append('\n');
                    available--;
                }
                int copy = Math.min(available, text.length());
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
