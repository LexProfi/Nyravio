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

import ai.evacortex.nyravio.llm.AuthStrategy;
import ai.evacortex.nyravio.llm.ToolDefinition;
import ai.evacortex.nyravio.llm.ToolNameRouter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Registry for personal (per-user) tool servers. Parallels
 * {@link ExternalToolRegistry} but scoped to individual users,
 * with tool names qualified under the {@code "personal::"} namespace.
 *
 * <p>Personal tools are qualified as:
 * {@code personal::ServerDisplayName::toolName}
 */
@Service
public class PersonalToolRegistry {

    private static final Logger log =
            LoggerFactory.getLogger(PersonalToolRegistry.class);

    static final String PERSONAL_PREFIX = "personal";
    private static final String EMPTY_JSON_OBJECT = "{}";

    private final PersonalToolServerService serverService;
    private final McpClientCache clientCache;
    private final ToolServerProperties properties;

    public PersonalToolRegistry(
            PersonalToolServerService serverService,
            McpClientCache clientCache,
            ToolServerProperties properties) {
        this.serverService = serverService;
        this.clientCache = clientCache;
        this.properties = properties;
    }

    /**
     * Discovers all tools from a user's enabled personal servers
     * and returns them with qualified names.
     *
     * @return tool definitions qualified as
     *         {@code personal::ServerName::toolName}
     */
    public List<ToolDefinition> getToolDefinitions(
            String tenantId, String userId) {

        List<PersonalToolServer> servers;
        try {
            servers = serverService.listEnabledServers(
                    tenantId, userId);
        } catch (Exception e) {
            log.warn("Failed to list personal tool servers "
                    + "(tenant={}, user={})",
                    tenantId, userId);
            return Collections.emptyList();
        }

        List<ToolDefinition> allTools = new ArrayList<>();

        for (PersonalToolServer server : servers) {
            if (server.getProtocol()
                    != ToolServerProtocol.STRUCTURED) {
                continue;
            }
            if (server.getDisplayName() == null
                    || server.getDisplayName().isBlank()) {
                continue;
            }
            collectToolsFromServer(
                    tenantId, userId, server, allTools);
        }

        return Collections.unmodifiableList(allTools);
    }

    /**
     * Resolves an MCP client for a personal tool server by
     * display name.
     */
    public Optional<McpClient> resolveClient(
            String tenantId, String userId,
            String personalServerName) {

        Optional<PersonalToolServer> serverOpt;
        try {
            List<PersonalToolServer> enabled =
                    serverService.listEnabledServers(
                            tenantId, userId);
            serverOpt = enabled.stream()
                    .filter(s -> personalServerName.equals(
                            s.getDisplayName())
                            && s.getProtocol()
                                    == ToolServerProtocol.STRUCTURED)
                    .findFirst();
        } catch (Exception e) {
            log.warn("Failed to look up personal server '{}' "
                    + "(tenant={}, user={})",
                    personalServerName, tenantId, userId);
            return Optional.empty();
        }

        if (serverOpt.isEmpty()) {
            return Optional.empty();
        }

        try {
            ToolServerConnection conn =
                    serverService.toConnection(serverOpt.get());
            McpClient client =
                    clientCache.getOrCreatePersonal(tenantId, userId, conn);
            ensureReady(client);
            return Optional.of(client);
        } catch (Exception e) {
            log.warn("Failed to resolve personal MCP client "
                    + "for server '{}' (tenant={}, user={})",
                    personalServerName, tenantId, userId);
            return Optional.empty();
        }
    }

    /**
     * The authenticated user's currently discovered tool list is the only
     * authoritative source of names eligible for pre-authorization.
     */
    public boolean isDiscoveredTool(String tenantId, String userId,
                                    String serverName, String localToolName) {
        if (tenantId == null || userId == null
                || serverName == null || localToolName == null
                || localToolName.isBlank()) {
            return false;
        }
        return resolveClient(tenantId, userId, serverName)
                .map(client -> client.getCachedTools().stream()
                        .anyMatch(tool -> localToolName.equals(tool.name())))
                .orElse(false);
    }

    /**
     * Version-bound owner identity. Display name alone is never a trust grant.
     */
    public Optional<String> fingerprint(String tenantId, String userId,
                                        String serverName) {
        if (tenantId == null || userId == null || serverName == null) {
            return Optional.empty();
        }
        try {
            return serverService.listEnabledServers(tenantId, userId).stream()
                    .filter(server -> serverName.equals(server.getDisplayName()))
                    .filter(server -> server.getProtocol() == ToolServerProtocol.STRUCTURED)
                    .map(this::fingerprintFor)
                    .findFirst();
        } catch (RuntimeException unavailable) {
            return Optional.empty();
        }
    }

    private String fingerprintFor(PersonalToolServer server) {
        try {
            var sha = java.security.MessageDigest.getInstance("SHA-256");
            String material = server.getTenantId() + "\u0000"
                    + server.getUserId() + "\u0000" + server.getId()
                    + "\u0000" + server.getEndpoint()
                    + "\u0000" + server.getAuthStrategy()
                    + "\u0000" + server.getAuthHeaderName()
                    + "\u0000" + server.getCredentialVersion();
            return java.util.HexFormat.of().formatHex(
                    sha.digest(material.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /**
     * Evicts the cached MCP client for a personal tool server.
     */
    public void evict(String tenantId, String userId,
                      String personalServerName) {
        try {
            List<PersonalToolServer> servers =
                    serverService.listEnabledServers(
                            tenantId, userId);
            servers.stream()
                    .filter(s -> personalServerName.equals(
                            s.getDisplayName()))
                    .findFirst()
                    .ifPresent(server ->
                            clientCache.evictPersonal(tenantId, userId, server.getId()));
        } catch (Exception e) {
            log.warn("Failed to evict personal MCP client "
                    + "for server '{}' (tenant={}, user={})",
                    personalServerName, tenantId, userId);
        }
    }

    /**
     * Qualifies a tool name under the personal namespace.
     * Result: {@code personal::ServerName::toolName}
     */
    static String qualifyPersonal(String serverDisplayName,
                                  String toolName) {
        return PERSONAL_PREFIX + ToolNameRouter.SEPARATOR
                + serverDisplayName + ToolNameRouter.SEPARATOR
                + toolName;
    }

    /**
     * Checks if a qualified tool name belongs to the personal
     * namespace.
     */
    public static boolean isPersonalTool(String qualifiedName) {
        return qualifiedName != null
                && qualifiedName.startsWith(
                        PERSONAL_PREFIX + ToolNameRouter.SEPARATOR);
    }

    /**
     * Extracts the server display name from a personal tool's
     * qualified prefix. Given prefix {@code "personal::Gmail"},
     * returns {@code "Gmail"}.
     */
    public static String extractServerName(String serverPrefix) {
        if (serverPrefix == null) {
            return null;
        }
        String prefix =
                PERSONAL_PREFIX + ToolNameRouter.SEPARATOR;
        if (serverPrefix.startsWith(prefix)) {
            return serverPrefix.substring(prefix.length());
        }
        return serverPrefix;
    }

    private void collectToolsFromServer(
            String tenantId, String userId,
            PersonalToolServer server,
            List<ToolDefinition> allTools) {
        try {
            ToolServerConnection conn = serverService.toConnection(server);
            McpClient client =
                    clientCache.getOrCreatePersonal(tenantId, userId, conn);
            ensureReady(client);

            List<McpJsonRpc.ToolInfo> tools =
                    client.getCachedTools();
            for (McpJsonRpc.ToolInfo tool : tools) {
                if (tool.name() == null
                        || tool.name().contains(
                                ToolNameRouter.SEPARATOR)) {
                    log.warn("Skipping personal tool with invalid "
                            + "name '{}' from server '{}' (user={})",
                            tool.name(), server.getDisplayName(),
                            userId);
                    continue;
                }

                String qualifiedName = qualifyPersonal(
                        server.getDisplayName(), tool.name());
                String schema = tool.inputSchema() != null
                        ? tool.inputSchema().toString()
                        : EMPTY_JSON_OBJECT;
                allTools.add(new ToolDefinition(
                        qualifiedName, tool.description(), schema));
            }
        } catch (Exception e) {
            log.warn("Failed to discover personal tools from "
                    + "server '{}' (tenant={}, user={})",
                    server.getDisplayName(), tenantId, userId);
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
