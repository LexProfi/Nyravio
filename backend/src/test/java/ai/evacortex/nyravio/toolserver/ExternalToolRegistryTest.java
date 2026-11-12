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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.llm.AuthStrategy;
import ai.evacortex.nyravio.group.GroupMemberRepository;
import ai.evacortex.nyravio.llm.ToolDefinition;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class ExternalToolRegistryTest {

    private ToolServerCatalogueService catalogueService;
    private McpClientCache clientCache;
    private ExternalToolRegistry registry;

    private static final ToolServerProperties PROPERTIES =
            new ToolServerProperties(50, 15, 30, 10, 5);

    @BeforeEach
    void setUp() {
        catalogueService = mock(ToolServerCatalogueService.class);
        clientCache = mock(McpClientCache.class);
        registry = new ExternalToolRegistry(
                catalogueService, clientCache, PROPERTIES);
    }

    private ToolServerConnection structuredServer(
            String id, String name, boolean enabled) {
        return new ToolServerConnection(
                id, name, ToolServerProtocol.STRUCTURED,
                "http://localhost:8080",
                new ToolServerAuth(
                        AuthStrategy.BEARER_TOKEN, "tok", null),
                enabled, null,
                null, null, null, null, null, null, null);
    }

    private ToolServerConnection declarativeServer(
            String id, String name) {
        return new ToolServerConnection(
                id, name, ToolServerProtocol.DECLARATIVE,
                "http://localhost:8081",
                new ToolServerAuth(
                        AuthStrategy.BEARER_TOKEN, "tok", null),
                true, null,
                null, null, null, null, null, null, null);
    }

    private McpClient mockInitializedClient(
            List<McpJsonRpc.ToolInfo> tools) {
        McpClient client = mock(McpClient.class);
        when(client.isInitialized()).thenReturn(true);
        when(client.getCachedTools()).thenReturn(tools);
        return client;
    }

    @Test
    void accessGroupsDenyUnlistedUserBeforeConnecting() {
        GroupMemberRepository memberships = mock(GroupMemberRepository.class);
        ExternalToolRegistry secured = new ExternalToolRegistry(
                catalogueService, clientCache, PROPERTIES, memberships);
        ToolServerConnection restricted = new ToolServerConnection(
                "restricted-id", "Restricted", ToolServerProtocol.STRUCTURED,
                "https://example.org/mcp",
                new ToolServerAuth(AuthStrategy.NONE, null, null),
                true, null, WriteActionDefault.REQUIRE_CONFIRMATION,
                List.of("approved-group"), null, null, null, null, null);
        when(catalogueService.getCatalogue()).thenReturn(List.of(restricted));
        when(memberships.findGroupIdsByUserIdAndTenantId("outsider", "t1"))
                .thenReturn(List.of("other-group"));

        assertThat(secured.getToolDefinitions("t1", "outsider")).isEmpty();
        assertThat(secured.resolveClient("t1", "outsider", "Restricted"))
                .isEmpty();
        verify(clientCache, never()).getOrCreate(any(), any());
    }

    @Test
    void emptyConfigReturnsNoTools() {
        when(catalogueService.getCatalogue())
                .thenReturn(Collections.emptyList());

        List<ToolDefinition> tools =
                registry.getToolDefinitions("tenant-1");

        assertThat(tools).isEmpty();
    }

    @Test
    void disabledServerSkipped() {
        ToolServerConnection disabled = structuredServer(
                "srv-1", "DisabledServer", false);
        when(catalogueService.getCatalogue())
                .thenReturn(List.of(disabled));

        List<ToolDefinition> tools =
                registry.getToolDefinitions("tenant-1");

        assertThat(tools).isEmpty();
        verify(clientCache, never())
                .getOrCreate(any(), any());
    }

    @Test
    void declarativeServerSkipped() {
        ToolServerConnection decl = declarativeServer(
                "srv-1", "DeclServer");
        when(catalogueService.getCatalogue())
                .thenReturn(List.of(decl));

        List<ToolDefinition> tools =
                registry.getToolDefinitions("tenant-1");

        assertThat(tools).isEmpty();
        verify(clientCache, never())
                .getOrCreate(any(), any());
    }

    @Test
    void toolsFromSingleServer() {
        ObjectMapper om = new ObjectMapper();
        ObjectNode schema = om.createObjectNode();
        schema.put("type", "object");

        ToolServerConnection server = structuredServer(
                "srv-1", "WeatherAPI", true);
        when(catalogueService.getCatalogue())
                .thenReturn(List.of(server));

        McpClient client = mockInitializedClient(List.of(
                new McpJsonRpc.ToolInfo(
                        "get_weather", "Get weather", schema)));
        when(clientCache.getOrCreate("tenant-1", server))
                .thenReturn(client);

        List<ToolDefinition> tools =
                registry.getToolDefinitions("tenant-1");

        assertThat(tools).hasSize(1);
        assertThat(tools.getFirst().name())
                .isEqualTo("WeatherAPI::get_weather");
        assertThat(tools.getFirst().description())
                .isEqualTo("Get weather");
    }

    @Test
    void toolsFromMultipleServers() {
        ObjectMapper om = new ObjectMapper();
        ObjectNode schema = om.createObjectNode();

        ToolServerConnection srv1 = structuredServer(
                "1", "Alpha", true);
        ToolServerConnection srv2 = structuredServer(
                "2", "Beta", true);
        when(catalogueService.getCatalogue())
                .thenReturn(List.of(srv1, srv2));

        McpClient client1 = mockInitializedClient(List.of(
                new McpJsonRpc.ToolInfo("tool_a", "A", schema)));
        McpClient client2 = mockInitializedClient(List.of(
                new McpJsonRpc.ToolInfo("tool_b", "B", schema)));

        when(clientCache.getOrCreate("t1", srv1))
                .thenReturn(client1);
        when(clientCache.getOrCreate("t1", srv2))
                .thenReturn(client2);

        List<ToolDefinition> tools =
                registry.getToolDefinitions("t1");

        assertThat(tools).hasSize(2);
        assertThat(tools).extracting(ToolDefinition::name)
                .containsExactly("Alpha::tool_a", "Beta::tool_b");
    }

    @Test
    void toolNamesPrefixed() {
        ObjectMapper om = new ObjectMapper();
        ObjectNode schema = om.createObjectNode();

        ToolServerConnection server = structuredServer(
                "srv-1", "MyServer", true);
        when(catalogueService.getCatalogue())
                .thenReturn(List.of(server));

        McpClient client = mockInitializedClient(List.of(
                new McpJsonRpc.ToolInfo(
                        "do_something", "Does stuff", schema)));
        when(clientCache.getOrCreate("t1", server))
                .thenReturn(client);

        List<ToolDefinition> tools =
                registry.getToolDefinitions("t1");

        assertThat(tools.getFirst().name())
                .startsWith("MyServer::")
                .isEqualTo("MyServer::do_something");
    }

    @Test
    void connectionFailureSkipsServer() {
        ToolServerConnection server = structuredServer(
                "srv-1", "FailServer", true);
        when(catalogueService.getCatalogue())
                .thenReturn(List.of(server));
        when(clientCache.getOrCreate("t1", server))
                .thenThrow(new RuntimeException("connection refused"));

        List<ToolDefinition> tools =
                registry.getToolDefinitions("t1");

        assertThat(tools).isEmpty();
    }

    @Test
    void resolvesClientByDisplayName() {
        ToolServerConnection server = structuredServer(
                "srv-1", "TargetServer", true);
        when(catalogueService.getCatalogue())
                .thenReturn(List.of(server));

        McpClient client = mockInitializedClient(List.of());
        when(clientCache.getOrCreate("t1", server))
                .thenReturn(client);

        Optional<McpClient> resolved =
                registry.resolveClient("t1", "TargetServer");

        assertThat(resolved).isPresent();
        assertThat(resolved.get()).isSameAs(client);
    }

    @Test
    void resolveUnknownServerReturnsEmpty() {
        when(catalogueService.getCatalogue())
                .thenReturn(Collections.emptyList());

        Optional<McpClient> resolved =
                registry.resolveClient("t1", "UnknownServer");

        assertThat(resolved).isEmpty();
    }

    @Test
    void resolveDisabledServerReturnsEmpty() {
        ToolServerConnection disabled = structuredServer(
                "srv-1", "DisabledOne", false);
        when(catalogueService.getCatalogue())
                .thenReturn(List.of(disabled));

        Optional<McpClient> resolved =
                registry.resolveClient("t1", "DisabledOne");

        assertThat(resolved).isEmpty();
    }

    @Test
    void evictDelegatesToCache() {
        ToolServerConnection server = structuredServer(
                "srv-1", "EvictTarget", true);
        when(catalogueService.getCatalogue())
                .thenReturn(List.of(server));

        registry.evict("t1", "EvictTarget");

        verify(clientCache).evict(eq("t1"), eq(server));
    }

    @Test
    void evictUnknownServerNoOp() {
        when(catalogueService.getCatalogue())
                .thenReturn(Collections.emptyList());

        registry.evict("t1", "NonExistent");

        verify(clientCache, never()).evict(any(), any());
    }

    @Test
    void toolNameContainingSeparatorSkipped() {
        ObjectMapper om = new ObjectMapper();
        ObjectNode schema = om.createObjectNode();

        ToolServerConnection server = structuredServer(
                "srv-1", "Server", true);
        when(catalogueService.getCatalogue())
                .thenReturn(List.of(server));

        McpClient client = mockInitializedClient(List.of(
                new McpJsonRpc.ToolInfo(
                        "valid_tool", "Valid", schema),
                new McpJsonRpc.ToolInfo(
                        "evil::inject", "Malicious", schema),
                new McpJsonRpc.ToolInfo(
                        "another_valid", "Also valid", schema)));
        when(clientCache.getOrCreate("t1", server))
                .thenReturn(client);

        List<ToolDefinition> tools =
                registry.getToolDefinitions("t1");

        assertThat(tools).hasSize(2);
        assertThat(tools).extracting(ToolDefinition::name)
                .containsExactly(
                        "Server::valid_tool",
                        "Server::another_valid");
    }

    @Test
    void toolNameNullSkipped() {
        ObjectMapper om = new ObjectMapper();
        ObjectNode schema = om.createObjectNode();

        ToolServerConnection server = structuredServer(
                "srv-1", "Server", true);
        when(catalogueService.getCatalogue())
                .thenReturn(List.of(server));

        McpClient client = mockInitializedClient(List.of(
                new McpJsonRpc.ToolInfo(
                        null, "No name", schema),
                new McpJsonRpc.ToolInfo(
                        "valid", "Has name", schema)));
        when(clientCache.getOrCreate("t1", server))
                .thenReturn(client);

        List<ToolDefinition> tools =
                registry.getToolDefinitions("t1");

        assertThat(tools).hasSize(1);
        assertThat(tools.getFirst().name())
                .isEqualTo("Server::valid");
    }
}
