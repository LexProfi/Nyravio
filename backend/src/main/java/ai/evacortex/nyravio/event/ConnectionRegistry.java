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
package ai.evacortex.nyravio.event;

import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Sinks;

@Service
public class ConnectionRegistry {

    private static final Logger log = LoggerFactory.getLogger(ConnectionRegistry.class);

    /**
     * Fixed-size striped lock pool. Tenant IDs are hashed to a lock stripe,
     * so locks are never dynamically created or removed. This eliminates the
     * race where unregister() deletes a lock that register() just acquired
     * via computeIfAbsent.
     */
    private static final int STRIPE_COUNT = 64;
    private final ReentrantLock[] stripes;

    private final RealtimeEventProperties properties;
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, ConnectionEntry>> tenants =
            new ConcurrentHashMap<>();

    public ConnectionRegistry(RealtimeEventProperties properties) {
        this.properties = properties;
        this.stripes = new ReentrantLock[STRIPE_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new ReentrantLock();
        }
    }

    private ReentrantLock lockFor(String tenantId) {
        int index = (tenantId.hashCode() & 0x7FFF_FFFF) % STRIPE_COUNT;
        return stripes[index];
    }

    public ConnectionEntry register(String tenantId, String userId, String connectionId,
                                    Sinks.Many<ServerSentEvent<String>> sink) {
        ReentrantLock lock = lockFor(tenantId);
        lock.lock();
        try {
            ConcurrentHashMap<String, ConnectionEntry> connections =
                    tenants.computeIfAbsent(tenantId, k -> new ConcurrentHashMap<>());

            if (connections.size() >= properties.maxConnectionsPerTenant()) {
                throw new ConnectionLimitExceededException(
                        "Tenant connection limit exceeded: " + properties.maxConnectionsPerTenant());
            }

            long userCount = connections.values().stream()
                    .filter(e -> e.userId().equals(userId))
                    .count();
            if (userCount >= properties.maxConnectionsPerUser()) {
                throw new ConnectionLimitExceededException(
                        "Per-user connection limit exceeded: " + properties.maxConnectionsPerUser());
            }

            ConnectionEntry entry = new ConnectionEntry(connectionId, tenantId, userId, sink);
            connections.put(connectionId, entry);

            log.debug("Connection registered: tenant={}, user={}, id={}", tenantId, userId, connectionId);
            return entry;
        } finally {
            lock.unlock();
        }
    }

    public void unregister(String tenantId, String connectionId) {
        ConnectionEntry removed;
        ReentrantLock lock = lockFor(tenantId);
        lock.lock();
        try {
            ConcurrentHashMap<String, ConnectionEntry> connections = tenants.get(tenantId);
            if (connections == null) {
                return;
            }
            removed = connections.remove(connectionId);
            if (connections.isEmpty()) {
                // Conditional remove: only delete if still the same map instance,
                // preventing removal of a concurrently re-created tenant partition.
                tenants.remove(tenantId, connections);
            }
        } finally {
            lock.unlock();
        }
        if (removed != null) {
            removed.sink().tryEmitComplete();
            log.debug("Connection unregistered: tenant={}, user={}, id={}",
                    tenantId, removed.userId(), connectionId);
        }
    }

    public Collection<ConnectionEntry> getByTenant(String tenantId) {
        ConcurrentHashMap<String, ConnectionEntry> connections = tenants.get(tenantId);
        if (connections == null) {
            return Collections.emptyList();
        }
        return Collections.unmodifiableCollection(connections.values());
    }

    public Collection<ConnectionEntry> getByUser(String tenantId, String userId) {
        ConcurrentHashMap<String, ConnectionEntry> connections = tenants.get(tenantId);
        if (connections == null) {
            return Collections.emptyList();
        }
        return connections.values().stream()
                .filter(e -> e.userId().equals(userId))
                .toList();
    }

    public int countByUser(String tenantId, String userId) {
        ConcurrentHashMap<String, ConnectionEntry> connections = tenants.get(tenantId);
        if (connections == null) {
            return 0;
        }
        return (int) connections.values().stream()
                .filter(e -> e.userId().equals(userId))
                .count();
    }

    public int countByTenant(String tenantId) {
        ConcurrentHashMap<String, ConnectionEntry> connections = tenants.get(tenantId);
        return connections == null ? 0 : connections.size();
    }

    /**
     * Terminates all SSE connections for the given user within a tenant.
     * Sends a {@code system.session_revoked} event before closing each
     * connection so the client can react (e.g. redirect to login).
     *
     * @param tenantId   the tenant scope
     * @param userId     the user whose connections should be terminated
     * @param excludeConnectionId optional connection ID to keep alive (e.g.
     *                            the connection that initiated the revocation);
     *                            pass {@code null} to disconnect all
     */
    public void disconnectUser(String tenantId, String userId, String excludeConnectionId) {
        ServerSentEvent<String> revokedEvent = ServerSentEvent.<String>builder()
                .event("system.session_revoked")
                .data("{\"reason\":\"session_revoked\"}")
                .build();

        List<ConnectionEntry> toDisconnect;
        ReentrantLock lock = lockFor(tenantId);
        lock.lock();
        try {
            ConcurrentHashMap<String, ConnectionEntry> connections = tenants.get(tenantId);
            if (connections == null) {
                return;
            }
            toDisconnect = new ArrayList<>();
            for (ConnectionEntry entry : connections.values()) {
                if (entry.userId().equals(userId)
                        && (excludeConnectionId == null
                            || !entry.connectionId().equals(excludeConnectionId))) {
                    toDisconnect.add(entry);
                }
            }
            for (ConnectionEntry entry : toDisconnect) {
                connections.remove(entry.connectionId());
            }
            if (connections.isEmpty()) {
                tenants.remove(tenantId, connections);
            }
        } finally {
            lock.unlock();
        }

        for (ConnectionEntry entry : toDisconnect) {
            try {
                entry.sink().tryEmitNext(revokedEvent);
                entry.sink().tryEmitComplete();
            } catch (Exception e) {
                log.debug("Error sending session_revoked to connection {}: {}",
                        entry.connectionId(), e.getMessage());
            }
        }

        if (!toDisconnect.isEmpty()) {
            log.info("Disconnected {} SSE connection(s) for revoked user: tenant={}, user={}",
                    toDisconnect.size(), tenantId, userId);
        }
    }

    public Set<String> activeTenants() {
        return Collections.unmodifiableSet(tenants.keySet());
    }

    @PreDestroy
    void shutdown() {
        log.info("Shutting down realtime event connections");
        ServerSentEvent<String> shutdownEvent = ServerSentEvent.<String>builder()
                .event("system.shutting_down")
                .data("{\"reason\":\"server_restart\"}")
                .build();

        tenants.values().forEach(connections ->
                connections.values().forEach(entry -> {
                    try {
                        entry.sink().tryEmitNext(shutdownEvent);
                        entry.sink().tryEmitComplete();
                    } catch (Exception e) {
                        log.debug("Error during shutdown event delivery: {}", e.getMessage());
                    }
                }));
        tenants.clear();
    }
}
