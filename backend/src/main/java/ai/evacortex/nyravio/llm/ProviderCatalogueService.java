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

import ai.evacortex.nyravio.admin.AdminConfigEncryption;
import ai.evacortex.nyravio.admin.AdminConfigService;
import ai.evacortex.nyravio.net.OutboundEndpointValidator;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;

@Service
public class ProviderCatalogueService {

    private static final Logger log =
            LoggerFactory.getLogger(ProviderCatalogueService.class);

    private static final String CONFIG_KEY = "llm.provider.catalogue";

    private final AdminConfigService adminConfigService;
    private final ObjectMapper objectMapper;
    private final OutboundEndpointValidator endpointValidator;
    private final AdminConfigEncryption encryption;

    public ProviderCatalogueService(AdminConfigService adminConfigService,
                                    ObjectMapper objectMapper,
                                    OutboundEndpointValidator endpointValidator,
                                    AdminConfigEncryption encryption) {
        this.adminConfigService = adminConfigService;
        this.objectMapper = objectMapper;
        this.endpointValidator = endpointValidator;
        this.encryption = encryption;
    }

    @Transactional(readOnly = true)
    public List<ProviderConnection> getCatalogue() {
        Optional<JsonNode> node = adminConfigService.read(CONFIG_KEY);
        if (node.isEmpty() || !node.get().isArray()) {
            return Collections.emptyList();
        }
        List<ProviderConnection> raw = objectMapper.convertValue(node.get(),
                objectMapper.getTypeFactory()
                        .constructCollectionType(List.class, ProviderConnection.class));
        return raw.stream()
                .map(conn -> conn.credential() != null
                        ? conn.withCredential(encryption.decrypt(conn.credential()))
                        : conn)
                .toList();
    }

    @Transactional
    public void saveCatalogue(List<ProviderConnection> connections,
                              String updatedBy) {
        for (ProviderConnection conn : connections) {
            if (conn.baseUrl() != null && !conn.baseUrl().isBlank()) {
                boolean allowPrivate =
                        conn.providerType() == ProviderType.LOCAL;
                endpointValidator.validate(conn.baseUrl(), allowPrivate);
            }
        }
        List<ProviderConnection> encrypted = connections.stream()
                .map(conn -> conn.credential() != null
                                && !conn.credential().isBlank()
                                && !encryption.isEncrypted(conn.credential())
                        ? conn.withCredential(
                                encryption.encrypt(conn.credential()))
                        : conn)
                .toList();
        ArrayNode arrayNode = objectMapper.valueToTree(encrypted);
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
