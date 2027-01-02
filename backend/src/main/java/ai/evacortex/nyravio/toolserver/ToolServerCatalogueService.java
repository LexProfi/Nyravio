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
import ai.evacortex.nyravio.common.AdvisoryLockService;
import ai.evacortex.nyravio.error.ConflictException;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.time.Instant;
import java.util.ArrayList;
import org.springframework.beans.factory.annotation.Autowired;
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
    private final McpCredentialCipher credentialCipher;

    private final AdvisoryLockService locks;

    @Autowired
    public ToolServerCatalogueService(AdminConfigService adminConfigService,
                                      ObjectMapper objectMapper,
                                      ToolServerProperties properties,
                                      McpCredentialCipher credentialCipher,
                                      AdvisoryLockService locks) {
        this.locks = locks;
        this.adminConfigService = adminConfigService;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.credentialCipher = credentialCipher;
    }

    public ToolServerCatalogueService(AdminConfigService adminConfigService,
                                      ObjectMapper objectMapper,
                                      ToolServerProperties properties) {
        this(adminConfigService, objectMapper, properties, null, null);
    }

    @Transactional
    public List<ToolServerConnection> getCatalogue() {
        Optional<JsonNode> node = adminConfigService.read(CONFIG_KEY);
        if (node.isEmpty() || !node.get().isArray()) {
            return Collections.emptyList();
        }
        List<ToolServerConnection> stored = objectMapper.convertValue(node.get(),
                objectMapper.getTypeFactory()
                        .constructCollectionType(
                                List.class, ToolServerConnection.class));
        if (credentialCipher == null) {
            return stored;
        }
        String tenant = TenantContext.require();
        List<ToolServerConnection> readable = new ArrayList<>(stored.size());
        boolean rotate = false;
        for (ToolServerConnection connection : stored) {
            ToolServerAuth auth = connection.auth();
            if (auth == null || auth.credential() == null
                    || auth.credential().isEmpty()) {
                readable.add(connection);
                continue;
            }
            String plain = credentialCipher.decrypt(auth.credential(),
                    tenant, "SHARED", tenant, connection.id());
            rotate |= credentialCipher.needsRotation(auth.credential());
            readable.add(withAuth(connection,
                    new ToolServerAuth(auth.strategy(), plain, auth.headerName())));
        }
        if (rotate) {
            saveCatalogue(readable, "credential-rotation");
        }
        return List.copyOf(readable);
    }

    /** The caller must hold the transaction through saveCatalogue, including first insert. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public List<ToolServerConnection> lockCatalogue() {
        locks.acquireLock(CONFIG_KEY, TenantContext.require());
        return new ArrayList<>(getCatalogue());
    }

    /** Merge the probe into the latest catalogue only after network I/O has completed. */
    @Transactional
    public void recordHealth(ToolServerConnection probed, HealthStatus status,
                             Instant checkedAt, String actor) {
        var rows = lockCatalogue();
        int index = 0;
        for (var current : rows) {
            if (current.id().equals(probed.id())) {
                rows.set(index, checked(current, probed, status, checkedAt));
                saveCatalogue(rows, actor);
                return;
            }
            index++;
        }
        throw new ToolServerNotFoundException();
    }

    static ToolServerConnection checked(ToolServerConnection current, ToolServerConnection probed,
                                        HealthStatus status, Instant checkedAt) {
        if (!java.util.Objects.equals(current.updatedAt(), probed.updatedAt())
                || current.credentialVersion() != probed.credentialVersion()
                || !current.endpoint().equals(probed.endpoint())
                || !java.util.Objects.equals(current.lastHealthCheck(), probed.lastHealthCheck())) {
            throw new ConflictException("Server changed during health check. Refresh and check again.");
        }
        return new ToolServerConnection(current.id(), current.displayName(), current.protocol(),
                current.endpoint(), current.auth(), current.enabled(), current.description(),
                current.writeActionDefault(), current.accessGroups(), current.createdAt(),
                current.updatedAt(), current.lastModifiedBy(), status, checkedAt, current.credentialVersion());
    }

    @Transactional
    public void saveCatalogue(List<ToolServerConnection> connections,
                              String updatedBy) {
        if (connections.size() > properties.maxServersPerTenant()) {
            throw new IllegalArgumentException(
                    "Exceeded maximum tool servers per tenant ("
                            + properties.maxServersPerTenant() + ")");
        }
        List<ToolServerConnection> stored = new ArrayList<>(connections.size());
        String tenant = credentialCipher != null ? TenantContext.require() : null;
        for (ToolServerConnection connection : connections) {
            ToolServerAuth auth = connection.auth();
            if (auth == null || auth.credential() == null
                    || auth.credential().isEmpty() || credentialCipher == null) {
                stored.add(connection);
                continue;
            }
            if (!credentialCipher.configured()) {
                throw new ai.evacortex.nyravio.error.ConflictException(
                        "Ask the operator to configure MCP credential protection before saving credentials.");
            }
            String encrypted = credentialCipher.encrypt(auth.credential(),
                    tenant, "SHARED", tenant, connection.id());
            stored.add(withAuth(connection,
                    new ToolServerAuth(auth.strategy(), encrypted, auth.headerName())));
        }
        ArrayNode arrayNode = objectMapper.valueToTree(stored);
        adminConfigService.write(CONFIG_KEY, arrayNode, updatedBy);
    }

    private static ToolServerConnection withAuth(ToolServerConnection connection,
                                                 ToolServerAuth auth) {
        return new ToolServerConnection(
                connection.id(), connection.displayName(), connection.protocol(),
                connection.endpoint(), auth, connection.enabled(),
                connection.description(), connection.writeActionDefault(),
                connection.accessGroups(), connection.createdAt(),
                connection.updatedAt(), connection.lastModifiedBy(),
                connection.healthStatus(), connection.lastHealthCheck(),
                connection.credentialVersion());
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
