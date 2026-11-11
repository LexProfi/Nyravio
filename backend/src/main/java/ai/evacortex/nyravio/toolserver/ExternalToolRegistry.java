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

import ai.evacortex.nyravio.llm.ToolDefinition;
import ai.evacortex.nyravio.llm.ToolNameRouter;
import ai.evacortex.nyravio.group.GroupMemberRepository;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Autowired;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class ExternalToolRegistry {

    private static final Logger log =
            LoggerFactory.getLogger(ExternalToolRegistry.class);
    private static final String EMPTY_JSON_OBJECT = "{}";

    private final ToolServerCatalogueService catalogueService;
    private final McpClientCache clientCache;
    private final ToolServerProperties properties;
    private final GroupMemberRepository groupMembers;

    @Autowired
    public ExternalToolRegistry(
            ToolServerCatalogueService catalogueService,
            McpClientCache clientCache,
            ToolServerProperties properties,
            GroupMemberRepository groupMembers) {
        this.catalogueService = catalogueService;
        this.clientCache = clientCache;
        this.properties = properties;
        this.groupMembers = groupMembers;
    }

    public ExternalToolRegistry(
            ToolServerCatalogueService catalogueService,
            McpClientCache clientCache,
            ToolServerProperties properties) {
        this(catalogueService, clientCache, properties, null);
    }

    public List<ToolDefinition> getToolDefinitions(String tenantId) {
        return getToolDefinitions(tenantId, null);
    }

    public List<ToolDefinition> getToolDefinitions(
            String tenantId, String userId) {
        List<ToolServerConnection> servers;
        try {
            servers = loadCatalogue(tenantId);
        } catch (Exception e) {
            log.warn("Failed to read tool server catalogue "
                    + "(tenant={}): {}", tenantId, e.getMessage());
            return Collections.emptyList();
        }

        List<ToolDefinition> allTools = new ArrayList<>();

        for (ToolServerConnection server : servers) {
            if (!server.enabled()) {
                continue;
            }
            if (server.protocol() != ToolServerProtocol.STRUCTURED) {
                continue;
            }
            if (!canAccess(server, tenantId, userId)) {
                continue;
            }
            if (server.displayName() == null
                    || server.displayName().isBlank()) {
                continue;
            }
            collectToolsFromServer(tenantId, server, allTools);
        }

        return Collections.unmodifiableList(allTools);
    }

    public Optional<McpClient> resolveClient(String tenantId,
                                             String serverPrefix) {
        return resolveClient(tenantId, null, serverPrefix);
    }

    public Optional<McpClient> resolveClient(String tenantId,
                                             String userId,
                                             String serverPrefix) {
        List<ToolServerConnection> servers;
        try {
            servers = loadCatalogue(tenantId);
        } catch (Exception e) {
            log.warn("Failed to read tool server catalogue "
                    + "for dispatch (tenant={}): {}",
                    tenantId, e.getMessage());
            return Optional.empty();
        }

        Optional<ToolServerConnection> server = servers.stream()
                .filter(s -> s.displayName() != null
                        && s.displayName().equals(serverPrefix)
                        && s.enabled()
                        && canAccess(s, tenantId, userId)
                        && s.protocol()
                                == ToolServerProtocol.STRUCTURED)
                .findFirst();

        if (server.isEmpty()) {
            return Optional.empty();
        }

        try {
            McpClient client = clientCache.getOrCreate(
                    tenantId, server.get());
            ensureReady(client);
            return Optional.of(client);
        } catch (Exception e) {
            log.warn("Failed to resolve MCP client for server "
                            + "'{}' (tenant={}): {}",
                    serverPrefix, tenantId, e.getMessage());
            clientCache.evict(tenantId, server.get());
            return Optional.empty();
        }
    }

    public void evict(String tenantId, String serverPrefix) {
        try {
            List<ToolServerConnection> servers =
                    loadCatalogue(tenantId);
            servers.stream()
                    .filter(s -> s.displayName() != null
                            && s.displayName().equals(serverPrefix))
                    .findFirst()
                    .ifPresent(conn ->
                            clientCache.evict(tenantId, conn));
        } catch (Exception e) {
            log.warn("Failed to evict MCP client for server '{}' "
                            + "(tenant={}): {}",
                    serverPrefix, tenantId, e.getMessage());
        }
    }

    /** Resolves only servers visible to this user at the moment of invocation. */
    public Optional<ToolServerConnection> findAuthorizedServer(
            String tenantId, String userId, String serverPrefix) {
        try {
            return loadCatalogue(tenantId).stream()
                    .filter(server -> server.enabled()
                            && server.protocol() == ToolServerProtocol.STRUCTURED)
                    .filter(server -> serverPrefix.equals(server.displayName()))
                    .filter(server -> canAccess(server, tenantId, userId))
                    .findFirst();
        } catch (RuntimeException e) {
            log.warn("Shared MCP policy lookup failed (tenant={}): {}",
                    tenantId, e.getMessage());
            return Optional.empty();
        }
    }

    private List<ToolServerConnection> loadCatalogue(String tenantId) {
        String previous = TenantContext.get();
        if (previous != null && !previous.equals(tenantId)) {
            throw new IllegalStateException("Cross-tenant catalogue access");
        }
        if (previous == null) {
            TenantContext.set(tenantId);
        }
        try {
            return catalogueService.getCatalogue();
        } finally {
            if (previous == null) {
                TenantContext.clear();
            }
        }
    }

    private boolean canAccess(ToolServerConnection server,
                              String tenantId, String userId) {
        List<String> required = server.accessGroups();
        if (required == null || required.isEmpty()) {
            return true;
        }
        if (userId == null || userId.isBlank() || groupMembers == null) {
            return false;
        }
        try {
            List<String> memberships = groupMembers
                    .findGroupIdsByUserIdAndTenantId(userId, tenantId);
            return memberships != null
                    && memberships.stream().anyMatch(required::contains);
        } catch (RuntimeException accessFailure) {
            log.warn("Unable to verify MCP access groups (tenant={}): {}",
                    tenantId, accessFailure.getMessage());
            return false;
        }
    }

    private void collectToolsFromServer(
            String tenantId,
            ToolServerConnection server,
            List<ToolDefinition> allTools) {
        try {
            McpClient client = clientCache.getOrCreate(
                    tenantId, server);
            ensureReady(client);

            List<McpJsonRpc.ToolInfo> tools =
                    client.getCachedTools();
            for (McpJsonRpc.ToolInfo tool : tools) {
                if (tool.name() == null
                        || tool.name().contains(
                                ToolNameRouter.SEPARATOR)) {
                    log.warn("Skipping tool with invalid name "
                                    + "'{}' from server '{}'",
                            tool.name(), server.displayName());
                    continue;
                }
                String qualifiedName = ToolNameRouter.qualify(
                        server.displayName(), tool.name());
                String schema = tool.inputSchema() != null
                        ? tool.inputSchema().toString()
                        : EMPTY_JSON_OBJECT;
                allTools.add(new ToolDefinition(
                        qualifiedName,
                        tool.description(),
                        schema));
            }
        } catch (Exception e) {
            log.warn("Failed to discover tools from server '{}' "
                            + "(tenant={}): {}",
                    server.displayName(), tenantId,
                    e.getMessage());
            clientCache.evict(tenantId, server);
        }
    }

    private void ensureReady(McpClient client) {
        if (!client.isInitialized()) {
            client.initialize()
                    .orTimeout(properties.initTimeoutSeconds(),
                            TimeUnit.SECONDS)
                    .join();
        }
        client.listTools()
                .orTimeout(properties.discoveryTimeoutSeconds(),
                        TimeUnit.SECONDS)
                .join();
    }
}
