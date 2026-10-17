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

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class McpJsonRpcTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void requestHasCorrectFields() {
        ObjectNode params = objectMapper.createObjectNode();
        params.put("key", "value");

        McpJsonRpc.Request request = new McpJsonRpc.Request(
                "2.0", "tools/list", params, "req-1");

        assertThat(request.jsonrpc()).isEqualTo("2.0");
        assertThat(request.method()).isEqualTo("tools/list");
        assertThat(request.params().get("key").asString())
                .isEqualTo("value");
        assertThat(request.id()).isEqualTo("req-1");
    }

    @Test
    void responseWithResult() {
        ObjectNode result = objectMapper.createObjectNode();
        result.put("status", "ok");

        McpJsonRpc.Response response = new McpJsonRpc.Response(
                "2.0", result, null, "resp-1");

        assertThat(response.jsonrpc()).isEqualTo("2.0");
        assertThat(response.result().get("status").asString())
                .isEqualTo("ok");
        assertThat(response.error()).isNull();
        assertThat(response.id()).isEqualTo("resp-1");
    }

    @Test
    void responseWithError() {
        McpJsonRpc.Error error = new McpJsonRpc.Error(
                -32600, "Invalid Request", null);

        McpJsonRpc.Response response = new McpJsonRpc.Response(
                "2.0", null, error, "err-1");

        assertThat(response.result()).isNull();
        assertThat(response.error()).isNotNull();
        assertThat(response.error().code()).isEqualTo(-32600);
        assertThat(response.error().message())
                .isEqualTo("Invalid Request");
        assertThat(response.error().data()).isNull();
    }

    @Test
    void notificationHasNoId() {
        ObjectNode params = objectMapper.createObjectNode();

        McpJsonRpc.Notification notification =
                new McpJsonRpc.Notification(
                        "2.0", "notifications/initialized", params);

        assertThat(notification.jsonrpc()).isEqualTo("2.0");
        assertThat(notification.method())
                .isEqualTo("notifications/initialized");
        assertThat(notification.params()).isNotNull();
    }

    @Test
    void toolInfoFields() {
        ObjectNode schema = objectMapper.createObjectNode();
        schema.put("type", "object");

        McpJsonRpc.ToolInfo toolInfo = new McpJsonRpc.ToolInfo(
                "get_weather", "Get weather info", schema);

        assertThat(toolInfo.name()).isEqualTo("get_weather");
        assertThat(toolInfo.description()).isEqualTo("Get weather info");
        assertThat(toolInfo.inputSchema().get("type").asString())
                .isEqualTo("object");
    }

    @Test
    void toolCallResultFields() {
        McpJsonRpc.ToolCallContent content =
                new McpJsonRpc.ToolCallContent("text", "Hello");

        McpJsonRpc.ToolCallResult result =
                new McpJsonRpc.ToolCallResult(
                        List.of(content), false);

        assertThat(result.content()).hasSize(1);
        assertThat(result.content().getFirst().text())
                .isEqualTo("Hello");
        assertThat(result.isError()).isFalse();
    }

    @Test
    void toolCallContentFields() {
        McpJsonRpc.ToolCallContent content =
                new McpJsonRpc.ToolCallContent("text", "result data");

        assertThat(content.type()).isEqualTo("text");
        assertThat(content.text()).isEqualTo("result data");
    }

    @Test
    void protocolVersion() {
        assertThat(McpJsonRpc.MCP_PROTOCOL_VERSION)
                .isEqualTo("2025-03-26");
    }

    @Test
    void jsonRpcVersion() {
        assertThat(McpJsonRpc.VERSION).isEqualTo("2.0");
    }
}
