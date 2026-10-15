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
package ai.evacortex.nyravio.llm;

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
public class ProviderCatalogueService {

    private static final String CONFIG_KEY = "llm.provider.catalogue";

    private final AdminConfigService adminConfigService;
    private final ObjectMapper objectMapper;

    public ProviderCatalogueService(AdminConfigService adminConfigService,
                                    ObjectMapper objectMapper) {
        this.adminConfigService = adminConfigService;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public List<ProviderConnection> getCatalogue() {
        Optional<JsonNode> node = adminConfigService.read(CONFIG_KEY);
        if (node.isEmpty() || !node.get().isArray()) {
            return Collections.emptyList();
        }
        return objectMapper.convertValue(node.get(),
                objectMapper.getTypeFactory()
                        .constructCollectionType(List.class, ProviderConnection.class));
    }

    @Transactional
    public void saveCatalogue(List<ProviderConnection> connections,
                              String updatedBy) {
        ArrayNode arrayNode = objectMapper.valueToTree(connections);
        adminConfigService.write(CONFIG_KEY, arrayNode, updatedBy);
    }

    @Transactional(readOnly = true)
    public Optional<ProviderConnection> findConnection(int connectionIndex,
                                                        ProviderType providerType) {
        return getCatalogue().stream()
                .filter(c -> c.connectionIndex() == connectionIndex
                        && c.providerType() == providerType)
                .findFirst();
    }
}
