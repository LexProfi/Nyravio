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
package ai.evacortex.nyravio.toolserver;

import java.util.List;
import tools.jackson.databind.JsonNode;

public final class McpJsonRpc {

    static final String VERSION = "2.0";
    static final String MCP_PROTOCOL_VERSION = "2025-03-26";
    static final String HEADER_SESSION_ID = "Mcp-Session-Id";

    static final String FIELD_JSONRPC = "jsonrpc";
    static final String FIELD_METHOD = "method";
    static final String FIELD_ID = "id";
    static final String FIELD_PARAMS = "params";
    static final String FIELD_RESULT = "result";
    static final String FIELD_ERROR = "error";
    static final String FIELD_CODE = "code";
    static final String FIELD_MESSAGE = "message";

    private McpJsonRpc() {}

    public record ToolInfo(String name, String description,
                           JsonNode inputSchema) {}

    /** Preserve raw typed content blocks for provider-native multimodal output. */
    public record ToolCallContent(String type, String text, JsonNode raw) {
        public ToolCallContent(String type, String text) {
            this(type, text, null);
        }
    }

    public record ToolCallResult(List<ToolCallContent> content,
                                 boolean isError,
                                 JsonNode structuredContent,
                                 String resultType) {
        public ToolCallResult(List<ToolCallContent> content, boolean isError) {
            this(content, isError, null, null);
        }
    }
}
