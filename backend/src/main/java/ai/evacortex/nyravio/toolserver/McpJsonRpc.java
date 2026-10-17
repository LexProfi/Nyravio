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

    private McpJsonRpc() {}

    record Request(String jsonrpc, String method,
                   JsonNode params, String id) {}

    record Response(String jsonrpc, JsonNode result,
                    Error error, String id) {}

    record Error(int code, String message, JsonNode data) {}

    record Notification(String jsonrpc, String method,
                        JsonNode params) {}

    record ClientInfo(String name, String version) {}

    record InitializeParams(String protocolVersion,
                            JsonNode capabilities,
                            ClientInfo clientInfo) {}

    record InitializeResult(String protocolVersion,
                            JsonNode capabilities,
                            JsonNode serverInfo) {}

    public record ToolInfo(String name, String description,
                           JsonNode inputSchema) {}

    record ToolListResult(List<ToolInfo> tools,
                          String nextCursor) {}

    record ToolCallParams(String name, JsonNode arguments) {}

    public record ToolCallContent(String type, String text) {}

    public record ToolCallResult(List<ToolCallContent> content,
                                 boolean isError) {}
}
