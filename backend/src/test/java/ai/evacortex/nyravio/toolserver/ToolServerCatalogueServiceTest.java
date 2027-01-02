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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.admin.AdminConfigService;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class ToolServerCatalogueServiceTest {

    private AdminConfigService adminConfigService;
    private ObjectMapper objectMapper;
    private ToolServerProperties properties;
    private ToolServerCatalogueService service;

    @BeforeEach
    void setUp() {
        adminConfigService = mock(AdminConfigService.class);
        objectMapper = mock(ObjectMapper.class);
        properties = new ToolServerProperties(5, 15, 30, 10, 5);
        service = new ToolServerCatalogueService(
                adminConfigService, objectMapper, properties);
    }

    @Test
    void getCatalogueReturnsEmptyWhenNoConfig() {
        when(adminConfigService.read(ToolServerCatalogueService.CONFIG_KEY))
                .thenReturn(Optional.empty());

        List<ToolServerConnection> result = service.getCatalogue();

        assertThat(result).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void getCatalogueDeserializesConnections() {
        ObjectMapper realMapper = new ObjectMapper();
        ArrayNode arrayNode = realMapper.createArrayNode();
        ObjectNode entry = arrayNode.addObject();
        entry.put("id", "srv-1");
        entry.put("displayName", "TestServer");
        entry.put("protocol", "STRUCTURED");
        entry.put("endpoint", "http://localhost:8080");
        entry.put("enabled", true);

        when(adminConfigService.read(ToolServerCatalogueService.CONFIG_KEY))
                .thenReturn(Optional.of(arrayNode));

        ToolServerConnection conn = new ToolServerConnection(
                "srv-1", "TestServer", ToolServerProtocol.STRUCTURED,
                "http://localhost:8080", null, true, null,
                null, null, null, null, null, null, null);

        when(objectMapper.getTypeFactory())
                .thenReturn(realMapper.getTypeFactory());
        when(objectMapper.convertValue(eq(arrayNode), any(
                tools.jackson.databind.type.CollectionType.class)))
                .thenReturn(List.of(conn));

        List<ToolServerConnection> result = service.getCatalogue();

        assertThat(result).hasSize(1);
        assertThat(result.getFirst().displayName()).isEqualTo("TestServer");
    }

    @Test
    void missingCredentialProtectionRejectsTheWriteWithoutStoringSecrets() {
        var catalogue = new ToolServerCatalogueService(adminConfigService, objectMapper, properties,
                new McpCredentialCipher(""), null);
        var auth = new ToolServerAuth(ai.evacortex.nyravio.llm.AuthStrategy.BEARER_TOKEN, "sensitive", null);
        var connection = new ToolServerConnection("id", "Test", ToolServerProtocol.STRUCTURED,
                "https://example.org", auth, false, null, null, null, null, null, null, null, null);
        ai.evacortex.nyravio.tenant.TenantContext.set("tenant");
        try {
            assertThatThrownBy(() -> catalogue.saveCatalogue(List.of(connection), "admin"))
                    .isInstanceOf(ai.evacortex.nyravio.error.ConflictException.class)
                    .hasMessageContaining("credential protection")
                    .hasMessageNotContaining("sensitive");
            org.mockito.Mockito.verifyNoInteractions(adminConfigService);
        } finally {
            ai.evacortex.nyravio.tenant.TenantContext.clear();
        }
    }

    @Test
    void saveCatalogueWritesToAdminConfig() {
        ObjectMapper realMapper = new ObjectMapper();
        ArrayNode mockArray = realMapper.createArrayNode();
        when(objectMapper.valueToTree(any())).thenReturn(mockArray);

        ToolServerConnection conn = new ToolServerConnection(
                "srv-1", "Server", ToolServerProtocol.STRUCTURED,
                "http://localhost", null, true, null,
                null, null, null, null, null, null, null);

        service.saveCatalogue(List.of(conn), "admin-user");

        verify(adminConfigService).write(
                eq(ToolServerCatalogueService.CONFIG_KEY),
                eq(mockArray),
                eq("admin-user"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void findByDisplayNameReturnsMatch() {
        ObjectMapper realMapper = new ObjectMapper();
        ArrayNode arrayNode = realMapper.createArrayNode();

        when(adminConfigService.read(ToolServerCatalogueService.CONFIG_KEY))
                .thenReturn(Optional.of(arrayNode));

        ToolServerConnection conn1 = new ToolServerConnection(
                "srv-1", "Alpha", ToolServerProtocol.STRUCTURED,
                "http://alpha", null, true, null,
                null, null, null, null, null, null, null);
        ToolServerConnection conn2 = new ToolServerConnection(
                "srv-2", "Beta", ToolServerProtocol.STRUCTURED,
                "http://beta", null, true, null,
                null, null, null, null, null, null, null);

        when(objectMapper.getTypeFactory())
                .thenReturn(realMapper.getTypeFactory());
        when(objectMapper.convertValue(eq(arrayNode), any(
                tools.jackson.databind.type.CollectionType.class)))
                .thenReturn(List.of(conn1, conn2));

        Optional<ToolServerConnection> result =
                service.findByDisplayName("Beta");

        assertThat(result).isPresent();
        assertThat(result.get().id()).isEqualTo("srv-2");
    }

    @Test
    void findByDisplayNameReturnsEmptyWhenNotFound() {
        when(adminConfigService.read(ToolServerCatalogueService.CONFIG_KEY))
                .thenReturn(Optional.empty());

        Optional<ToolServerConnection> result =
                service.findByDisplayName("NonExistent");

        assertThat(result).isEmpty();
    }

    @Test
    void saveCatalogueSetsUpdatedBy() {
        ObjectMapper realMapper = new ObjectMapper();
        when(objectMapper.valueToTree(any()))
                .thenReturn(realMapper.createArrayNode());

        ToolServerConnection conn = new ToolServerConnection(
                "srv-1", "Server", ToolServerProtocol.STRUCTURED,
                "http://localhost", null, true, null,
                null, null, null, null, null, null, null);

        service.saveCatalogue(List.of(conn), "operator-x");

        verify(adminConfigService).write(
                eq(ToolServerCatalogueService.CONFIG_KEY),
                any(ArrayNode.class),
                eq("operator-x"));
    }

    @Test
    void maxServersEnforcedOnSave() {
        List<ToolServerConnection> tooMany = List.of(
                new ToolServerConnection("1", "S1", ToolServerProtocol.STRUCTURED, "http://1", null, true, null, null, null, null, null, null, null, null),
                new ToolServerConnection("2", "S2", ToolServerProtocol.STRUCTURED, "http://2", null, true, null, null, null, null, null, null, null, null),
                new ToolServerConnection("3", "S3", ToolServerProtocol.STRUCTURED, "http://3", null, true, null, null, null, null, null, null, null, null),
                new ToolServerConnection("4", "S4", ToolServerProtocol.STRUCTURED, "http://4", null, true, null, null, null, null, null, null, null, null),
                new ToolServerConnection("5", "S5", ToolServerProtocol.STRUCTURED, "http://5", null, true, null, null, null, null, null, null, null, null),
                new ToolServerConnection("6", "S6", ToolServerProtocol.STRUCTURED, "http://6", null, true, null, null, null, null, null, null, null, null)
        );

        assertThatThrownBy(() -> service.saveCatalogue(tooMany, "admin"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Exceeded maximum tool servers");
    }

    @Test
    @SuppressWarnings("unchecked")
    void emptyArrayReturnsEmptyList() {
        ObjectMapper realMapper = new ObjectMapper();
        ArrayNode emptyArray = realMapper.createArrayNode();

        when(adminConfigService.read(ToolServerCatalogueService.CONFIG_KEY))
                .thenReturn(Optional.of(emptyArray));

        when(objectMapper.getTypeFactory())
                .thenReturn(realMapper.getTypeFactory());
        when(objectMapper.convertValue(eq(emptyArray), any(
                tools.jackson.databind.type.CollectionType.class)))
                .thenReturn(List.of());

        List<ToolServerConnection> result = service.getCatalogue();

        assertThat(result).isEmpty();
    }

    @Test
    void configKeyIsCorrect() {
        assertThat(ToolServerCatalogueService.CONFIG_KEY)
                .isEqualTo("toolserver.catalogue");
    }

    @Test
    void getCatalogueReturnsEmptyWhenNotArray() {
        ObjectMapper realMapper = new ObjectMapper();
        ObjectNode objectNode = realMapper.createObjectNode();
        objectNode.put("key", "value");

        when(adminConfigService.read(ToolServerCatalogueService.CONFIG_KEY))
                .thenReturn(Optional.of(objectNode));

        List<ToolServerConnection> result = service.getCatalogue();

        assertThat(result).isEmpty();
    }

    @Test
    void staleCheckCannotReplaceNewerEvidence() {
        var now = java.time.Instant.now();
        var before = new ToolServerConnection("id", "Test", ToolServerProtocol.STRUCTURED,
                "http://localhost", null, true, null, null, null, now, now, "admin", null, null, 7);
        var after = ToolServerCatalogueService.checked(before, before, HealthStatus.HEALTHY, now);
        assertThat(after.credentialVersion()).isEqualTo(7);
        assertThatThrownBy(() -> ToolServerCatalogueService.checked(
                after, before, HealthStatus.UNREACHABLE, now.plusSeconds(1)))
                .isInstanceOf(ai.evacortex.nyravio.error.ConflictException.class);
    }
}
