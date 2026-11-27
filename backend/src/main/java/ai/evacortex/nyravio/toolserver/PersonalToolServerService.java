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
import ai.evacortex.nyravio.common.AdvisoryLockService;
import ai.evacortex.nyravio.llm.AuthStrategy;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class PersonalToolServerService {

    private static final Logger log =
            LoggerFactory.getLogger(PersonalToolServerService.class);

    static final int DEFAULT_MAX_SERVERS_PER_USER = 10;

    private final PersonalToolServerRepository repository;
    private final McpClientCache clientCache;
    private final ToolServerProperties properties;
    private final AuditService auditService;
    private final AdvisoryLockService advisoryLockService;
    private final PersonalToolServerConfigService configService;
    private final ToolTrustService trustService;
    private final McpCredentialCipher credentialCipher;
    private final McpOAuthService oauthService;
    private final TransactionTemplate txTemplate;

    @Autowired
    public PersonalToolServerService(
            PersonalToolServerRepository repository,
            McpClientCache clientCache,
            ToolServerProperties properties,
            AuditService auditService,
            AdvisoryLockService advisoryLockService,
            PersonalToolServerConfigService configService,
            ToolTrustService trustService,
            McpCredentialCipher credentialCipher,
            McpOAuthService oauthService,
            TransactionTemplate txTemplate) {
        this.repository = repository;
        this.clientCache = clientCache;
        this.properties = properties;
        this.auditService = auditService;
        this.advisoryLockService = advisoryLockService;
        this.configService = configService;
        this.trustService = trustService;
        this.credentialCipher = credentialCipher;
        this.oauthService = oauthService;
        this.txTemplate = txTemplate;
    }

    public PersonalToolServerService(
            PersonalToolServerRepository repository,
            McpClientCache clientCache,
            ToolServerProperties properties,
            AuditService auditService,
            PersonalToolServerConfigService configService,
            ToolTrustService trustService,
            McpCredentialCipher credentialCipher,
            McpOAuthService oauthService) {
        this(repository, clientCache, properties, auditService, null,
                configService, trustService, credentialCipher, oauthService, null);
    }

    public PersonalToolServerService(
            PersonalToolServerRepository repository,
            McpClientCache clientCache,
            ToolServerProperties properties,
            AuditService auditService,
            PersonalToolServerConfigService configService,
            ToolTrustService trustService,
            McpCredentialCipher credentialCipher) {
        this(repository, clientCache, properties, auditService, null,
                configService, trustService, credentialCipher, null, null);
    }

    public PersonalToolServerService(
            PersonalToolServerRepository repository,
            McpClientCache clientCache,
            ToolServerProperties properties,
            AuditService auditService,
            PersonalToolServerConfigService configService,
            ToolTrustService trustService) {
        this(repository, clientCache, properties, auditService, null,
                configService, trustService, null, null, null);
    }

    public PersonalToolServerService(
            PersonalToolServerRepository repository,
            McpClientCache clientCache,
            ToolServerProperties properties,
            AuditService auditService,
            PersonalToolServerConfigService configService) {
        this(repository, clientCache, properties, auditService, null,
                configService, null, null, null, null);
    }

    @Transactional(readOnly = true)
    public List<PersonalToolServer> listServers(
            String tenantId, String userId) {
        return repository
                .findByTenantIdAndUserIdOrderByCreatedAtAsc(
                        tenantId, userId, PageRequest.of(0, 200));
    }

    @Transactional(readOnly = true)
    public PersonalToolServer getServer(
            String tenantId, String userId, String serverId) {
        return repository
                .findByIdAndTenantIdAndUserId(
                        serverId, tenantId, userId)
                .orElseThrow(ToolServerNotFoundException::new);
    }

    @Transactional
    public PersonalToolServer createServer(
            String tenantId, String userId,
            PersonalToolServerRequest request) {

        int maxServers = configService.getMaxServersPerUser();
        advisoryLockService.acquireLock("tool_server_quota", tenantId, userId);
        long count = repository.countByTenantIdAndUserId(
                tenantId, userId);
        if (count >= maxServers) {
            throw new ToolServerLimitExceededException(
                    count, maxServers);
        }

        PersonalToolServer server = new PersonalToolServer(
                tenantId, userId,
                validatedDisplayName(request.displayName()),
                request.protocol(),
                request.endpoint().strip(),
                request.authStrategy(),
                null,
                request.authHeaderName(),
                request.enabled(),
                request.description() != null
                        ? request.description().strip() : null);

        if (request.authCredential() != null
                && !request.authCredential().isBlank()
                && request.authStrategy() != AuthStrategy.NONE
                && request.authStrategy() != AuthStrategy.MCP_OAUTH) {
            server.setAuthCredential(protectCredential(
                    request.authCredential(), tenantId, userId, server.getId()));
        }
        try {
            server = repository.save(server);
        } catch (DataIntegrityViolationException e) {
            throw new ToolServerNameConflictException(
                    request.displayName());
        }

        auditService.record(AuditEntry.builder(tenantId,
                        AuditAction.PERSONAL_TOOL_SERVER_CREATED,
                        AuditResourceType.PERSONAL_TOOL_SERVER)
                .actorId(userId)
                .resourceId(server.getId())
                .build());

        log.info("Personal tool server created "
                        + "(id={}, name={}, user={}, tenant={})",
                server.getId(), server.getDisplayName(),
                userId, tenantId);
        return server;
    }

    @Transactional
    public PersonalToolServer updateServer(
            String tenantId, String userId,
            String serverId,
            PersonalToolServerRequest request) {

        PersonalToolServer server = repository
                .findByIdAndTenantIdAndUserId(
                        serverId, tenantId, userId)
                .orElseThrow(ToolServerNotFoundException::new);

        if (!request.protocol().equals(server.getProtocol())) {
            throw new IllegalArgumentException(
                    "Protocol cannot be changed after creation");
        }

        String newName = validatedDisplayName(request.displayName());
        if (!server.getDisplayName().equalsIgnoreCase(newName)) {
            boolean nameExists = repository
                    .existsByTenantIdAndUserIdAndDisplayNameIgnoreCase(
                            tenantId, userId, newName);
            if (nameExists) {
                throw new ToolServerNameConflictException(newName);
            }
        }

        String previousName = server.getDisplayName();
        server.setDisplayName(newName);
        server.setEndpoint(request.endpoint().strip());
        AuthStrategy previousStrategy = server.getAuthStrategy();
        server.setAuthStrategy(request.authStrategy());
        if (request.authStrategy() == AuthStrategy.NONE
                || request.authStrategy() == AuthStrategy.MCP_OAUTH) {
            server.setAuthCredential(null);
            server.setAuthHeaderName(null);
        } else {
            boolean switchedStrategy = previousStrategy != request.authStrategy();
            if (request.authCredential() != null
                    && !request.authCredential().isBlank()) {
                server.setAuthCredential(protectCredential(
                        request.authCredential(), tenantId, userId, serverId));
            } else if (switchedStrategy) {
                // A stale bearer must never become a custom-header token.
                server.setAuthCredential(null);
            }
            server.setAuthHeaderName(request.authStrategy() == AuthStrategy.CUSTOM_HEADER
                    ? request.authHeaderName() : null);
        }
        server.setEnabled(request.enabled());
        server.setDescription(request.description() != null
                ? request.description().strip() : null);

        // MCP-02: Increment credential version when credentials change.
        // This allows cross-instance MCP clients to detect stale connections.
        boolean credentialChanged = request.authCredential() != null
                && !request.authCredential().isBlank();
        boolean strategyChanged = previousStrategy != request.authStrategy();
        if (credentialChanged || strategyChanged) {
            server.incrementCredentialVersion();
        }

        try {
            // Flush before OAuth revocation so the DB row lock serializes
            // callback / refresh against this connection revision.
            server = repository.saveAndFlush(server);
        } catch (DataIntegrityViolationException e) {
            throw new ToolServerNameConflictException(newName);
        }

        auditService.record(AuditEntry.builder(tenantId,
                        AuditAction.PERSONAL_TOOL_SERVER_UPDATED,
                        AuditResourceType.PERSONAL_TOOL_SERVER)
                .actorId(userId)
                .resourceId(serverId)
                .build());

        clientCache.evictPersonal(tenantId, userId, serverId);
        if (oauthService != null) {
            oauthService.revoke(tenantId, userId, serverId);
        }
        if (trustService != null) {
            trustService.invalidatePersonalServer(tenantId, userId, previousName);
            if (!previousName.equals(newName)) {
                trustService.invalidatePersonalServer(tenantId, userId, newName);
            }
        }

        log.info("Personal tool server updated "
                        + "(id={}, name={}, user={}, tenant={})",
                serverId, server.getDisplayName(),
                userId, tenantId);
        return server;
    }

    @Transactional
    public void deleteServer(
            String tenantId, String userId,
            String serverId) {

        PersonalToolServer server = repository
                .findByIdAndTenantIdAndUserId(
                        serverId, tenantId, userId)
                .orElseThrow(ToolServerNotFoundException::new);

        repository.delete(server);
        repository.flush();
        clientCache.evictPersonal(tenantId, userId, serverId);
        if (oauthService != null) {
            oauthService.revoke(tenantId, userId, serverId);
        }
        if (trustService != null) {
            trustService.invalidatePersonalServer(
                    tenantId, userId, server.getDisplayName());
        }

        auditService.record(AuditEntry.builder(tenantId,
                        AuditAction.PERSONAL_TOOL_SERVER_DELETED,
                        AuditResourceType.PERSONAL_TOOL_SERVER)
                .actorId(userId)
                .resourceId(serverId)
                .build());

        log.info("Personal tool server deleted "
                        + "(id={}, tenant={})",
                serverId, tenantId);
    }

    public ConnectionVerifyResponse verifyConnection(
            String tenantId, String userId,
            String serverId) {

        PersonalToolServer server = repository
                .findByIdAndTenantIdAndUserId(
                        serverId, tenantId, userId)
                .orElseThrow(ToolServerNotFoundException::new);

        ToolServerConnection conn = toConnection(server);
        McpClient client = clientCache.createPersonalClient(
                tenantId, userId, conn);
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
            String tenantId, String userId,
            String serverId) {

        PersonalToolServer server = repository
                .findByIdAndTenantIdAndUserId(
                        serverId, tenantId, userId)
                .orElseThrow(ToolServerNotFoundException::new);

        ToolServerConnection conn = toConnection(server);
        McpClient client = clientCache.createPersonalClient(
                tenantId, userId, conn);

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

            auditDiscover(tenantId, userId, serverId);

            return new ToolDiscoveryResponse(
                    serverId, client.getServerName(), discovered);
        } catch (Exception e) {
            auditDiscover(tenantId, userId, serverId);
            throw e;
        } finally {
            client.close();
        }
    }

    @Transactional(readOnly = true)
    public List<PersonalToolServer> listEnabledServers(
            String tenantId, String userId) {
        return repository
                .findByTenantIdAndUserIdAndEnabledTrueOrderByCreatedAtAsc(
                        tenantId, userId, PageRequest.of(0, 200));
    }

    ToolServerConnection toConnection(
            PersonalToolServer server) {
        ToolServerAuth auth = new ToolServerAuth(
                server.getAuthStrategy(),
                unprotectCredential(server),
                server.getAuthHeaderName());

        return new ToolServerConnection(
                server.getId(),
                server.getDisplayName(),
                server.getProtocol(),
                server.getEndpoint(),
                auth,
                server.isEnabled(),
                server.getDescription(),
                WriteActionDefault.REQUIRE_CONFIRMATION,
                List.of(),
                server.getCreatedAt(),
                server.getUpdatedAt(),
                server.getUserId(),
                HealthStatus.UNKNOWN, null,
                server.getCredentialVersion());
    }

    private String protectCredential(String secret, String tenant,
                                     String user, String connection) {
        return credentialCipher == null
                ? secret
                : credentialCipher.encrypt(secret, tenant, "PERSONAL", user, connection);
    }

    private String unprotectCredential(PersonalToolServer server) {
        return credentialCipher == null
                ? server.getAuthCredential()
                : credentialCipher.decrypt(server.getAuthCredential(),
                        server.getTenantId(), "PERSONAL",
                        server.getUserId(), server.getId());
    }

    private static final int ROTATION_BATCH_SIZE = 500;

    /**
     * Rotates stored credentials that need re-encryption under the current key.
     *
     * <p>Uses keyset pagination (id > lastId) for stability and per-batch
     * transactions to avoid holding a single giant transaction open across
     * thousands of rows.
     */
    @Scheduled(initialDelay = 30_000, fixedDelay = 3_600_000)
    public void rotateStoredCredentials() {
        if (credentialCipher == null || !credentialCipher.configured()) {
            return;
        }
        String lastId = "";
        List<PersonalToolServer> batch;
        try {
            do {
                final String cursor = lastId;
                batch = repository.findCredentialedAfterId(
                        cursor, PageRequest.of(0, ROTATION_BATCH_SIZE));
                if (batch.isEmpty()) {
                    break;
                }
                lastId = batch.getLast().getId();

                List<PersonalToolServer> needsRotation = batch.stream()
                        .filter(s -> credentialCipher.needsRotation(s.getAuthCredential()))
                        .toList();

                if (!needsRotation.isEmpty()) {
                    try {
                        if (txTemplate != null) {
                            txTemplate.executeWithoutResult(status -> rotateBatch(needsRotation));
                        } else {
                            rotateBatch(needsRotation);
                        }
                    } catch (Exception e) {
                        log.warn("Credential rotation batch failed at cursor={}, skipping batch", cursor, e);
                    }
                }
            } while (batch.size() == ROTATION_BATCH_SIZE);
        } catch (Exception e) {
            log.error("Credential rotation aborted", e);
        }
    }

    private void rotateBatch(List<PersonalToolServer> servers) {
        for (PersonalToolServer server : servers) {
            String plain = unprotectCredential(server);
            server.setAuthCredential(protectCredential(
                    plain, server.getTenantId(), server.getUserId(), server.getId()));
            repository.save(server);
            clientCache.evictPersonal(
                    server.getTenantId(), server.getUserId(), server.getId());
        }
    }

    private void auditVerify(String tenantId, String userId,
                             String serverId) {
        try {
            auditService.record(AuditEntry.builder(tenantId,
                            AuditAction.PERSONAL_TOOL_SERVER_VERIFIED,
                            AuditResourceType.PERSONAL_TOOL_SERVER)
                    .actorId(userId)
                    .resourceId(serverId)
                    .build());
        } catch (Exception e) {
            log.warn("Failed to audit verify for personal server {}",
                    serverId);
        }
    }

    private void auditDiscover(String tenantId, String userId,
                               String serverId) {
        try {
            auditService.record(AuditEntry.builder(tenantId,
                            AuditAction.PERSONAL_TOOL_SERVER_DISCOVERED,
                            AuditResourceType.PERSONAL_TOOL_SERVER)
                    .actorId(userId)
                    .resourceId(serverId)
                    .build());
        } catch (Exception e) {
            log.warn("Failed to audit discover for personal server {}",
                    serverId);
        }
    }

    private static String extractMessage(Exception e) {
        // Untrusted remote error bodies must not reach API consumers.
        return "MCP connection failed; inspect server-side diagnostics";
    }

    private static String validatedDisplayName(String candidate) {
        if (candidate == null || candidate.isBlank()) {
            throw new IllegalArgumentException(
                    "Personal MCP server name is required");
        }
        String name = candidate.strip();
        if (name.length() > 100
                || name.contains("::")
                || name.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException(
                    "Invalid personal MCP server name");
        }
        return name;
    }
}
