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

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.llm.AuthStrategy;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ToolServerAdminService {

    private static final Logger log =
            LoggerFactory.getLogger(ToolServerAdminService.class);

    private final ToolServerCatalogueService catalogueService;
    private final McpClientCache clientCache;
    private final ToolServerProperties properties;
    private final AuditService auditService;

    public ToolServerAdminService(
            ToolServerCatalogueService catalogueService,
            McpClientCache clientCache,
            ToolServerProperties properties,
            AuditService auditService) {
        this.catalogueService = catalogueService;
        this.clientCache = clientCache;
        this.properties = properties;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<ToolServerConnection> listServers() {
        return catalogueService.getCatalogue();
    }

    @Transactional(readOnly = true)
    public ToolServerConnection getServer(String serverId) {
        return catalogueService.findById(serverId)
                .orElseThrow(ToolServerNotFoundException::new);
    }

    @Transactional
    public ToolServerConnection createServer(
            String tenantId, String userId,
            ToolServerRequest request) {

        List<ToolServerConnection> catalogue =
                new ArrayList<>(catalogueService.getCatalogue());
        String displayName = validatedDisplayName(request.displayName(),
                catalogue, null);
        Instant now = Instant.now();
        ToolServerConnection connection = new ToolServerConnection(
                UUID.randomUUID().toString(),
                displayName,
                request.protocol(),
                request.endpoint(),
                buildAuth(request),
                request.enabled(),
                request.description(),
                request.writeActionDefault(),
                request.accessGroups(),
                now, now, userId,
                HealthStatus.UNKNOWN, null);

        catalogue.add(connection);
        catalogueService.saveCatalogue(catalogue, userId);

        auditService.record(AuditEntry.builder(tenantId,
                        AuditAction.TOOL_SERVER_CREATED,
                        AuditResourceType.TOOL_SERVER)
                .actorId(userId)
                .resourceId(connection.id())
                .build());

        log.info("Tool server created (id={}, name={}, tenant={})",
                connection.id(), connection.displayName(), tenantId);
        return connection;
    }

    @Transactional
    public ToolServerConnection updateServer(
            String tenantId, String userId,
            String serverId, ToolServerRequest request) {

        List<ToolServerConnection> catalogue =
                new ArrayList<>(catalogueService.getCatalogue());
        int index = findIndex(catalogue, serverId);

        ToolServerConnection existing = catalogue.get(index);
        String displayName = validatedDisplayName(
                request.displayName(), catalogue, serverId);
        Instant now = Instant.now();
        // An omitted credential means "keep existing" only when the
        // authentication mode remains unchanged. Switching modes always
        // invalidates the previous secret.
        ToolServerAuth requestedAuth = buildAuth(request);
        ToolServerAuth retainedAuth =
                existing.auth() != null
                        && existing.auth().strategy() == requestedAuth.strategy()
                        && requestedAuth.strategy() != AuthStrategy.NONE
                        && requestedAuth.credential() == null
                    ? existing.auth()
                    : requestedAuth;
        ToolServerConnection updated = new ToolServerConnection(
                existing.id(),
                displayName,
                request.protocol(),
                request.endpoint(),
                retainedAuth,
                request.enabled(),
                request.description(),
                request.writeActionDefault(),
                request.accessGroups(),
                existing.createdAt(),
                now, userId,
                existing.healthStatus(),
                existing.lastHealthCheck());

        catalogue.set(index, updated);
        catalogueService.saveCatalogue(catalogue, userId);

        clientCache.evictAll(tenantId);

        auditService.record(AuditEntry.builder(tenantId,
                        AuditAction.TOOL_SERVER_UPDATED,
                        AuditResourceType.TOOL_SERVER)
                .actorId(userId)
                .resourceId(serverId)
                .build());

        log.info("Tool server updated (id={}, tenant={})",
                serverId, tenantId);
        return updated;
    }

    @Transactional
    public void deleteServer(
            String tenantId, String userId, String serverId) {

        List<ToolServerConnection> catalogue =
                new ArrayList<>(catalogueService.getCatalogue());
        int index = findIndex(catalogue, serverId);

        catalogue.remove(index);
        catalogueService.saveCatalogue(catalogue, userId);

        clientCache.evictAll(tenantId);

        auditService.record(AuditEntry.builder(tenantId,
                        AuditAction.TOOL_SERVER_DELETED,
                        AuditResourceType.TOOL_SERVER)
                .actorId(userId)
                .resourceId(serverId)
                .build());

        log.info("Tool server deleted (id={}, tenant={})",
                serverId, tenantId);
    }

    public ConnectionVerifyResponse verifyConnection(
            String tenantId, String userId, String serverId) {

        ToolServerConnection conn = catalogueService.findById(serverId)
                .orElseThrow(ToolServerNotFoundException::new);

        McpClient client = clientCache.createClient(conn);
        Instant start = Instant.now();
        try {
            client.initialize()
                    .orTimeout(properties.initTimeoutSeconds(),
                            TimeUnit.SECONDS)
                    .join();

            List<McpJsonRpc.ToolInfo> tools = client.listTools()
                    .orTimeout(
                            properties.discoveryTimeoutSeconds(),
                            TimeUnit.SECONDS)
                    .join();

            long responseTimeMs = Duration.between(start,
                    Instant.now()).toMillis();

            List<ToolSummary> summaries = tools.stream()
                    .map(t -> new ToolSummary(
                            t.name(), t.description()))
                    .toList();

            auditVerify(tenantId, userId, serverId);

            return new ConnectionVerifyResponse(
                    true,
                    client.getServerName(),
                    client.getServerVersion(),
                    tools.size(), summaries, null,
                    responseTimeMs);
        } catch (Exception e) {
            long responseTimeMs = Duration.between(start,
                    Instant.now()).toMillis();

            auditVerify(tenantId, userId, serverId);

            return new ConnectionVerifyResponse(
                    false, null, null,
                    0, List.of(),
                    extractMessage(e),
                    responseTimeMs);
        } finally {
            client.close();
        }
    }

    public ToolDiscoveryResponse discoverTools(
            String tenantId, String userId, String serverId) {

        ToolServerConnection conn = catalogueService.findById(serverId)
                .orElseThrow(ToolServerNotFoundException::new);

        McpClient client = clientCache.createClient(conn);
        try {
            client.initialize()
                    .orTimeout(properties.initTimeoutSeconds(),
                            TimeUnit.SECONDS)
                    .join();

            List<McpJsonRpc.ToolInfo> tools = client.listTools()
                    .orTimeout(
                            properties.discoveryTimeoutSeconds(),
                            TimeUnit.SECONDS)
                    .join();

            List<ToolDiscoveryResponse.DiscoveredTool> discovered =
                    tools.stream()
                            .map(t -> new ToolDiscoveryResponse
                                    .DiscoveredTool(
                                    t.name(), t.description(),
                                    t.inputSchema() != null
                                            ? t.inputSchema()
                                                    .toString()
                                            : null))
                            .toList();

            return new ToolDiscoveryResponse(
                    serverId, client.getServerName(), discovered);
        } finally {
            client.close();
        }
    }

    @Transactional
    public HealthCheckResponse checkHealth(
            String tenantId, String userId, String serverId) {

        List<ToolServerConnection> catalogue =
                new ArrayList<>(catalogueService.getCatalogue());
        int index = findIndex(catalogue, serverId);
        ToolServerConnection conn = catalogue.get(index);

        McpClient client = clientCache.createClient(conn);
        Instant start = Instant.now();
        HealthStatus newStatus;
        String errorMessage = null;

        try {
            client.initialize()
                    .orTimeout(properties.initTimeoutSeconds(),
                            TimeUnit.SECONDS)
                    .join();
            newStatus = HealthStatus.HEALTHY;
        } catch (Exception e) {
            newStatus = HealthStatus.UNREACHABLE;
            errorMessage = extractMessage(e);
        } finally {
            client.close();
        }

        long responseTimeMs = Duration.between(start,
                Instant.now()).toMillis();
        Instant checkedAt = Instant.now();

        ToolServerConnection updated = new ToolServerConnection(
                conn.id(), conn.displayName(), conn.protocol(),
                conn.endpoint(), conn.auth(), conn.enabled(),
                conn.description(), conn.writeActionDefault(),
                conn.accessGroups(), conn.createdAt(),
                conn.updatedAt(), conn.lastModifiedBy(),
                newStatus, checkedAt);
        catalogue.set(index, updated);
        catalogueService.saveCatalogue(catalogue, userId);

        auditService.record(AuditEntry.builder(tenantId,
                        AuditAction.TOOL_SERVER_HEALTH_CHECKED,
                        AuditResourceType.TOOL_SERVER)
                .actorId(userId)
                .resourceId(serverId)
                .build());

        return new HealthCheckResponse(
                serverId, newStatus, checkedAt,
                responseTimeMs, errorMessage);
    }

    @Transactional(readOnly = true)
    public HealthCheckResponse getHealth(String serverId) {
        ToolServerConnection conn = catalogueService.findById(serverId)
                .orElseThrow(ToolServerNotFoundException::new);

        return new HealthCheckResponse(
                serverId, conn.healthStatus(),
                conn.lastHealthCheck(), 0, null);
    }

    /**
     * Shared MCP prefixes are identifiers in tool-call routing. A duplicate
     * or a personal-namespace alias would make authorization ambiguous.
     */
    private static String validatedDisplayName(
            String candidate, List<ToolServerConnection> catalogue,
            String replacingId) {
        if (candidate == null || candidate.isBlank()) {
            throw new IllegalArgumentException("MCP server name is required");
        }
        String display = candidate.strip();
        if (display.length() > 100
                || display.equalsIgnoreCase("personal")
                || display.toLowerCase(java.util.Locale.ROOT).startsWith("personal::")
                || display.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid or reserved MCP server name");
        }
        for (ToolServerConnection current : catalogue) {
            if ((replacingId == null || !replacingId.equals(current.id()))
                    && current.displayName() != null
                    && current.displayName().strip().equalsIgnoreCase(display)) {
                throw new IllegalArgumentException("MCP server name already exists");
            }
        }
        return display;
    }

    private int findIndex(List<ToolServerConnection> catalogue,
                          String serverId) {
        for (int i = 0; i < catalogue.size(); i++) {
            if (serverId.equals(catalogue.get(i).id())) {
                return i;
            }
        }
        throw new ToolServerNotFoundException();
    }

    private static ToolServerAuth buildAuth(
            ToolServerRequest request) {
        if (request.authStrategy() == AuthStrategy.MCP_OAUTH) {
            throw new IllegalArgumentException(
                    "OAuth 2.1 authorization is per-user; use a personal MCP connection");
        }
        return new ToolServerAuth(
                request.authStrategy(),
                request.authStrategy() == AuthStrategy.NONE ? null : request.authCredential(),
                request.authHeaderName());
    }

    private void auditVerify(String tenantId, String userId,
                             String serverId) {
        try {
            auditService.record(AuditEntry.builder(tenantId,
                            AuditAction.TOOL_SERVER_VERIFIED,
                            AuditResourceType.TOOL_SERVER)
                    .actorId(userId)
                    .resourceId(serverId)
                    .build());
        } catch (Exception e) {
            log.warn("Failed to audit verify for server {}: {}",
                    serverId, e.getMessage());
        }
    }

    private static String extractMessage(Exception e) {
        // Remote diagnostics can echo bearer tokens, endpoint URLs or stack
        // traces; never reflect them into API responses.
        return "MCP connection failed; inspect server-side diagnostics";
    }
}
