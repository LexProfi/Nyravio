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

import ai.evacortex.nyravio.admin.AdminConfigService;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;

@Service
public class ToolServerCatalogueService {

    static final String CONFIG_KEY = "toolserver.catalogue";

    private final AdminConfigService adminConfigService;
    private final ObjectMapper objectMapper;
    private final ToolServerProperties properties;

    public ToolServerCatalogueService(AdminConfigService adminConfigService,
                                      ObjectMapper objectMapper,
                                      ToolServerProperties properties) {
        this.adminConfigService = adminConfigService;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    @Transactional(readOnly = true)
    public List<ToolServerConnection> getCatalogue() {
        Optional<JsonNode> node = adminConfigService.read(CONFIG_KEY);
        if (node.isEmpty() || !node.get().isArray()) {
            return Collections.emptyList();
        }
        return objectMapper.convertValue(node.get(),
                objectMapper.getTypeFactory()
                        .constructCollectionType(
                                List.class, ToolServerConnection.class));
    }

    @Transactional
    public void saveCatalogue(List<ToolServerConnection> connections,
                              String updatedBy) {
        if (connections.size() > properties.maxServersPerTenant()) {
            throw new IllegalArgumentException(
                    "Exceeded maximum tool servers per tenant ("
                            + properties.maxServersPerTenant() + ")");
        }
        ArrayNode arrayNode = objectMapper.valueToTree(connections);
        adminConfigService.write(CONFIG_KEY, arrayNode, updatedBy);
    }

    @Transactional(readOnly = true)
    public Optional<ToolServerConnection> findById(String id) {
        return getCatalogue().stream()
                .filter(c -> c.id() != null && c.id().equals(id))
                .findFirst();
    }

    @Transactional(readOnly = true)
    public Optional<ToolServerConnection> findByDisplayName(
            String displayName) {
        return getCatalogue().stream()
                .filter(c -> c.displayName() != null
                        && c.displayName().equals(displayName))
                .findFirst();
    }
}
