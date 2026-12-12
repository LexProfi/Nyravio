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
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.scheduling.annotation.Scheduled;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
public class McpClientCache {

    private static final Logger log =
            LoggerFactory.getLogger(McpClientCache.class);

    private static final String SHA_256 = "SHA-256";
    private static final String NO_CREDENTIAL_HASH = "none";
    static final int MAX_TOTAL_CLIENTS = 128;

    private final ConcurrentHashMap<CacheKey, McpClient> cache =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<CacheKey, Long> lastUsed =
            new ConcurrentHashMap<>();
    private final ReentrantLock capacityLock = new ReentrantLock();
    private static final long IDLE_NANOS = TimeUnit.MINUTES.toNanos(10);
    private final Executor infraExecutor;
    private final ScheduledExecutorService deadlineScheduler;
    private final ToolServerProperties properties;
    private final ObjectMapper objectMapper;
    private final McpOAuthService oauthService;

    @Autowired
    public McpClientCache(@Qualifier("infrastructureTaskExecutor") Executor infraExecutor,
                          ScheduledExecutorService deadlineScheduler,
                          ToolServerProperties properties,
                          ObjectMapper objectMapper,
                          McpOAuthService oauthService) {
        this.infraExecutor = infraExecutor;
        this.deadlineScheduler = deadlineScheduler;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.oauthService = oauthService;
    }

    public McpClientCache(Executor infraExecutor,
                          ScheduledExecutorService deadlineScheduler,
                          ToolServerProperties properties,
                          ObjectMapper objectMapper) {
        this(infraExecutor, deadlineScheduler, properties, objectMapper, null);
    }

    public McpClient getOrCreate(String tenantId,
                                 ToolServerConnection connection) {
        return getOrCreateScoped(tenantId, "SHARED", tenantId, connection);
    }

    public McpClient getOrCreatePersonal(String tenantId, String userId,
                                         ToolServerConnection connection) {
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("Personal MCP owner required");
        }
        if (connection.auth() != null
                && connection.auth().strategy() == AuthStrategy.MCP_OAUTH) {
            if (oauthService == null) {
                throw new IllegalStateException("MCP OAuth is unavailable");
            }
            String token = oauthService.accessToken(
                    tenantId, userId, connection.id(), connection.endpoint());
            connection = new ToolServerConnection(
                    connection.id(), connection.displayName(),
                    connection.protocol(), connection.endpoint(),
                    new ToolServerAuth(AuthStrategy.BEARER_TOKEN, token, null),
                    connection.enabled(), connection.description(),
                    connection.writeActionDefault(), connection.accessGroups(),
                    connection.createdAt(), connection.updatedAt(),
                    connection.lastModifiedBy(), connection.healthStatus(),
                    connection.lastHealthCheck(),
                    connection.credentialVersion());
        }
        return getOrCreateScoped(tenantId, "PERSONAL", userId, connection);
    }

    public McpClient createPersonalClient(String tenantId, String userId,
                                          ToolServerConnection connection) {
        if (connection.auth() != null
                && connection.auth().strategy() == AuthStrategy.MCP_OAUTH) {
            if (oauthService == null) {
                throw new IllegalStateException("MCP OAuth is unavailable");
            }
            String token = oauthService.accessToken(
                    tenantId, userId, connection.id(), connection.endpoint());
            connection = new ToolServerConnection(
                    connection.id(), connection.displayName(),
                    connection.protocol(), connection.endpoint(),
                    new ToolServerAuth(AuthStrategy.BEARER_TOKEN, token, null),
                    connection.enabled(), connection.description(),
                    connection.writeActionDefault(), connection.accessGroups(),
                    connection.createdAt(), connection.updatedAt(),
                    connection.lastModifiedBy(), connection.healthStatus(),
                    connection.lastHealthCheck(),
                    connection.credentialVersion());
        }
        return createClient(connection);
    }

    private McpClient getOrCreateScoped(String tenantId, String ownerType,
                                        String ownerId,
                                        ToolServerConnection connection) {
        if (connection.auth() != null
                && connection.auth().strategy() == AuthStrategy.MCP_OAUTH) {
            throw new IllegalStateException("MCP OAuth token was not resolved for this owner");
        }
        CacheKey key = buildKey(tenantId, ownerType, ownerId, connection);
        capacityLock.lock();
        try {
            McpClient existing = cache.get(key);
            if (existing != null) {
                lastUsed.put(key, System.nanoTime());
                return existing;
            }
            if (cache.size() >= MAX_TOTAL_CLIENTS) {
                long now = System.nanoTime();
                CacheKey victim = lastUsed.entrySet().stream()
                        .filter(e -> now - e.getValue() >= IDLE_NANOS)
                        .filter(e -> cache.containsKey(e.getKey())
                                && !cache.get(e.getKey()).hasActiveOperations())
                        .min(Comparator.comparingLong(Map.Entry::getValue))
                        .map(Map.Entry::getKey).orElse(null);
                if (victim != null) {
                    closeEntry(victim);
                }
                if (cache.size() >= MAX_TOTAL_CLIENTS) {
                    throw new IllegalStateException(
                            "MCP client capacity exhausted; retry after an idle connection expires");
                }
            }
            McpClient client = createClient(connection);
            cache.put(key, client);
            lastUsed.put(key, System.nanoTime());
            return client;
        } finally {
            capacityLock.unlock();
        }
    }

    public void evict(String tenantId, ToolServerConnection connection) {
        evictConnection(tenantId, "SHARED", tenantId, connection.id());
    }

    public void evictPersonal(String tenantId, String userId,
                              String connectionId) {
        evictConnection(tenantId, "PERSONAL", userId, connectionId);
    }

    private void evictConnection(String tenantId, String ownerType,
                                 String ownerId, String connectionId) {
        if (connectionId == null) {
            return;
        }
        capacityLock.lock();
        try {
            List<CacheKey> keysToRemove = new ArrayList<>();
            for (CacheKey key : cache.keySet()) {
                if (key.tenantId().equals(tenantId)
                        && key.ownerType().equals(ownerType)
                        && key.ownerId().equals(ownerId)
                        && connectionId.equals(key.connectionId())) {
                    keysToRemove.add(key);
                }
            }
            for (CacheKey key : keysToRemove) {
                closeEntry(key);
            }
        } finally {
            capacityLock.unlock();
        }
    }

    public void evictAll(String tenantId) {
        capacityLock.lock();
        try {
            List<CacheKey> keysToRemove = new ArrayList<>();
            cache.keySet().forEach(key -> {
                if (key.tenantId().equals(tenantId)) {
                    keysToRemove.add(key);
                }
            });
            for (CacheKey key : keysToRemove) {
                closeEntry(key);
            }
            if (!keysToRemove.isEmpty()) {
                log.info("Evicted {} MCP client(s) for tenant={}",
                        keysToRemove.size(), tenantId);
            }
        } finally {
            capacityLock.unlock();
        }
    }

    @PreDestroy
    void shutdown() {
        int count = cache.size();
        cache.values().forEach(McpClient::close);
        cache.clear();
        lastUsed.clear();
        if (count > 0) {
            log.info("Shutdown: closed {} MCP client(s)", count);
        }
    }

    public int size() {
        return cache.size();
    }

    private void closeEntry(CacheKey key) {
        capacityLock.lock();
        try {
            McpClient removed = cache.remove(key);
            lastUsed.remove(key);
            if (removed != null) {
                removed.close();
            }
        } finally {
            capacityLock.unlock();
        }
    }

    @Scheduled(fixedDelay = 60_000)
    void evictIdleClients() {
        long now = System.nanoTime();
        capacityLock.lock();
        try {
            List<CacheKey> keysToEvict = new ArrayList<>();
            for (Map.Entry<CacheKey, Long> entry : lastUsed.entrySet()) {
                McpClient client = cache.get(entry.getKey());
                if (now - entry.getValue() >= IDLE_NANOS
                        && client != null && !client.hasActiveOperations()) {
                    keysToEvict.add(entry.getKey());
                }
            }
            for (CacheKey key : keysToEvict) {
                try {
                    closeEntry(key);
                } catch (Exception e) {
                    log.warn("Failed to close idle MCP client {}", key, e);
                }
            }
        } finally {
            capacityLock.unlock();
        }
    }

    McpClient createClient(
            ToolServerConnection connection) {
        validateEndpoint(connection.endpoint());

        // DNS resolution and filtering happen inside the HTTP connector.
        McpPinnedHttpClient pinned = new McpPinnedHttpClient(
                connection.endpoint(), properties.allowPrivateNetworks(),
                Duration.ofSeconds(properties.connectTimeoutSeconds()));

        McpTransport transport = new McpTransport(
                pinned,
                connection.endpoint(),
                connection.auth(),
                objectMapper,
                Duration.ofSeconds(properties.callTimeoutSeconds()),
                properties.allowPrivateNetworks(),
                infraExecutor,
                deadlineScheduler);

        return new McpClient(infraExecutor, transport, objectMapper,
                Duration.ofSeconds(properties.initTimeoutSeconds()),
                Duration.ofSeconds(
                        properties.discoveryTimeoutSeconds()),
                Duration.ofSeconds(
                        properties.callTimeoutSeconds()));
    }

    private void validateEndpoint(String endpoint) {
        McpEndpointPolicy.validate(endpoint, properties.allowPrivateNetworks());
    }

    private CacheKey buildKey(String tenantId, String ownerType,
                              String ownerId, ToolServerConnection connection) {
        String normalizedEndpoint = normalizeEndpoint(
                connection.endpoint());
        String credentialHash = hashCredential(connection.auth());
        return new CacheKey(tenantId, ownerType, ownerId, connection.id(),
                connection.credentialVersion(),
                normalizedEndpoint, credentialHash,
                connection.auth() == null ? "NONE" : String.valueOf(connection.auth().strategy()),
                connection.auth() == null ? "" : String.valueOf(connection.auth().headerName()));
    }

    static String normalizeEndpoint(String endpoint) {
        if (endpoint == null) {
            return "";
        }
        String stripped = endpoint.strip();
        if (stripped.endsWith("/")) {
            stripped = stripped.substring(
                    0, stripped.length() - 1);
        }
        URI uri = URI.create(stripped);
        String scheme = uri.getScheme() != null
                ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
        String host = uri.getHost() != null
                ? uri.getHost().toLowerCase(Locale.ROOT) : "";
        int port = uri.getPort();
        String path = uri.getRawPath() != null
                ? uri.getRawPath() : "";
        String query = uri.getRawQuery() != null
                ? "?" + uri.getRawQuery() : "";
        String portSuffix = port > 0 ? ":" + port : "";
        return scheme + "://" + host + portSuffix + path + query;
    }

    static String hashCredential(ToolServerAuth auth) {
        if (auth == null || auth.strategy() == null
                || auth.strategy() == AuthStrategy.NONE
                || auth.credential() == null
                || auth.credential().isEmpty()) {
            return NO_CREDENTIAL_HASH;
        }
        try {
            MessageDigest digest =
                    MessageDigest.getInstance(SHA_256);
            byte[] hash = digest.digest(
                    auth.credential()
                            .getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(
                    "SHA-256 not available", e);
        }
    }

    record CacheKey(String tenantId, String ownerType, String ownerId,
                    String connectionId, int credentialVersion,
                    String normalizedEndpoint, String credentialHash,
                    String authStrategy, String authHeaderName) {}
}
