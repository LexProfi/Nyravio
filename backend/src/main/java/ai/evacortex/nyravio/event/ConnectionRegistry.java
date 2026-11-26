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
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Sinks;

@Service
public class ConnectionRegistry {

    private static final Logger log = LoggerFactory.getLogger(ConnectionRegistry.class);

    private static final int STRIPE_COUNT = 64;
    private static final int MAX_REVOKED_SESSIONS = 10_000;
    private static final long REVOKED_SESSION_TTL_SECONDS = 900;
    private final ReentrantLock[] stripes;

    private final RealtimeEventProperties properties;
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, ConnectionEntry>> tenants =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, Set<String>>> sessionIndex =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Instant> revokedSessions = new ConcurrentHashMap<>();
    private final AtomicBoolean shuttingDown = new AtomicBoolean(false);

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
                                    String sessionId,
                                    Sinks.Many<ServerSentEvent<String>> sink) {
        ReentrantLock lock = lockFor(tenantId);
        lock.lock();
        try {
            if (sessionId != null && revokedSessions.containsKey(sessionId)) {
                throw new SessionRevokedException(
                        "Session was revoked: " + sessionId);
            }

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

            ConnectionEntry entry = new ConnectionEntry(connectionId, tenantId, userId, sessionId, sink);
            connections.put(connectionId, entry);
            addToSessionIndex(tenantId, sessionId, connectionId);

            log.debug("Connection registered: tenant={}, user={}, session={}, id={}",
                    tenantId, userId, sessionId, connectionId);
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
            if (removed != null) {
                removeFromSessionIndex(tenantId, removed.sessionId(), connectionId);
            }
            if (connections.isEmpty()) {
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
     * Disconnect all connections for a specific session using O(1) index lookup.
     *
     * <p>Note: revokedSessions is JVM-local. In a multi-instance deployment,
     * cross-instance revocation requires a pub/sub or database-polling mechanism.
     * Currently Nyravio targets single-instance self-hosted deployment.
     */
    public void disconnectBySession(String tenantId, String sessionId) {
        if (sessionId == null) return;
        markSessionRevoked(sessionId);

        ServerSentEvent<String> revokedEvent = ServerSentEvent.<String>builder()
                .event("system.session_revoked")
                .data("{\"reason\":\"session_revoked\"}")
                .build();

        List<ConnectionEntry> toDisconnect;
        ReentrantLock lock = lockFor(tenantId);
        lock.lock();
        try {
            ConcurrentHashMap<String, ConnectionEntry> connections = tenants.get(tenantId);
            if (connections == null) return;

            ConcurrentHashMap<String, Set<String>> tenantSessions = sessionIndex.get(tenantId);
            Set<String> connectionIds = tenantSessions != null ? tenantSessions.get(sessionId) : null;
            if (connectionIds == null || connectionIds.isEmpty()) return;

            toDisconnect = new ArrayList<>();
            for (String connId : new ArrayList<>(connectionIds)) {
                ConnectionEntry entry = connections.remove(connId);
                if (entry != null) {
                    toDisconnect.add(entry);
                }
            }
            if (tenantSessions != null) {
                tenantSessions.remove(sessionId);
                if (tenantSessions.isEmpty()) {
                    sessionIndex.remove(tenantId, tenantSessions);
                }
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
                log.debug("Error sending session_revoked to {}: {}",
                        entry.connectionId(), e.getMessage());
            }
        }

        if (!toDisconnect.isEmpty()) {
            log.info("Disconnected {} SSE connection(s) for session: tenant={}, session={}",
                    toDisconnect.size(), tenantId, sessionId);
        }
    }

    public void disconnectUserExceptSession(String tenantId, String userId, String keepSessionId) {
        disconnectMatching(tenantId,
                entry -> entry.userId().equals(userId)
                        && (keepSessionId == null || !keepSessionId.equals(entry.sessionId())),
                "session_revoked",
                true);
    }

    public void disconnectUser(String tenantId, String userId, String excludeConnectionId) {
        disconnectMatching(tenantId,
                entry -> entry.userId().equals(userId)
                        && (excludeConnectionId == null
                            || !entry.connectionId().equals(excludeConnectionId)),
                "session_revoked",
                true);
    }

    public Set<String> activeTenants() {
        return Collections.unmodifiableSet(tenants.keySet());
    }

    /**
     * Returns a snapshot of all session IDs with active SSE connections,
     * grouped by tenant. Used by the cross-instance revocation poller.
     */
    public Map<String, Set<String>> activeSessionsByTenant() {
        Map<String, Set<String>> result = new java.util.HashMap<>();
        for (var entry : sessionIndex.entrySet()) {
            var sessions = entry.getValue();
            if (sessions != null && !sessions.isEmpty()) {
                result.put(entry.getKey(), new HashSet<>(sessions.keySet()));
            }
        }
        return result;
    }

    public boolean isShuttingDown() {
        return shuttingDown.get();
    }

    @PreDestroy
    void shutdown() {
        shuttingDown.set(true);
        log.info("Shutting down realtime event connections");
        ServerSentEvent<String> shutdownEvent = ServerSentEvent.<String>builder()
                .event("system.shutting_down")
                .data("{\"reason\":\"server_restart\"}")
                .build();

        // Send shutdown event to all connections
        tenants.values().forEach(connections ->
                connections.values().forEach(entry -> {
                    try {
                        entry.markClosing();
                        entry.sink().tryEmitNext(shutdownEvent);
                    } catch (Exception e) {
                        log.debug("Error during shutdown event delivery: {}", e.getMessage());
                    }
                }));

        // Brief drain window to allow clients to receive the shutdown event
        try {
            Thread.sleep(100);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        // Force-close all connections
        tenants.values().forEach(connections ->
                connections.values().forEach(entry -> {
                    try {
                        entry.sink().tryEmitComplete();
                    } catch (Exception e) {
                        log.debug("Error during forced connection close: {}", e.getMessage());
                    }
                }));
        tenants.clear();
        sessionIndex.clear();
    }

    private void disconnectMatching(String tenantId, java.util.function.Predicate<ConnectionEntry> predicate,
                                     String reason) {
        disconnectMatching(tenantId, predicate, reason, false);
    }

    private void disconnectMatching(String tenantId, java.util.function.Predicate<ConnectionEntry> predicate,
                                     String reason, boolean recordRevokedSessions) {
        ServerSentEvent<String> revokedEvent = ServerSentEvent.<String>builder()
                .event("system.session_revoked")
                .data("{\"reason\":\"" + reason + "\"}")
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
                if (predicate.test(entry)) {
                    toDisconnect.add(entry);
                }
            }
            for (ConnectionEntry entry : toDisconnect) {
                connections.remove(entry.connectionId());
                removeFromSessionIndex(tenantId, entry.sessionId(), entry.connectionId());
                if (recordRevokedSessions && entry.sessionId() != null) {
                    markSessionRevoked(entry.sessionId());
                }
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
                log.debug("Error sending {} to connection {}: {}",
                        reason, entry.connectionId(), e.getMessage());
            }
        }

        if (!toDisconnect.isEmpty()) {
            log.info("Disconnected {} SSE connection(s): tenant={}, reason={}",
                    toDisconnect.size(), tenantId, reason);
        }
    }

    private void addToSessionIndex(String tenantId, String sessionId, String connectionId) {
        if (sessionId == null) return;
        sessionIndex.computeIfAbsent(tenantId, k -> new ConcurrentHashMap<>())
                .computeIfAbsent(sessionId, k -> ConcurrentHashMap.newKeySet())
                .add(connectionId);
    }

    private void removeFromSessionIndex(String tenantId, String sessionId, String connectionId) {
        if (sessionId == null) return;
        ConcurrentHashMap<String, Set<String>> tenantSessions = sessionIndex.get(tenantId);
        if (tenantSessions == null) return;
        Set<String> connectionIds = tenantSessions.get(sessionId);
        if (connectionIds == null) return;
        connectionIds.remove(connectionId);
        if (connectionIds.isEmpty()) {
            tenantSessions.remove(sessionId, connectionIds);
        }
        if (tenantSessions.isEmpty()) {
            sessionIndex.remove(tenantId, tenantSessions);
        }
    }

    private void markSessionRevoked(String sessionId) {
        revokedSessions.put(sessionId, Instant.now());
        enforceRevokedSessionsCap();
    }

    public boolean isSessionRevoked(String sessionId) {
        return sessionId != null && revokedSessions.containsKey(sessionId);
    }

    private void enforceRevokedSessionsCap() {
        if (revokedSessions.size() <= MAX_REVOKED_SESSIONS) {
            return;
        }
        revokedSessions.entrySet().stream()
                .sorted(Comparator.comparing(Map.Entry::getValue))
                .limit(revokedSessions.size() - MAX_REVOKED_SESSIONS)
                .map(Map.Entry::getKey)
                .toList()
                .forEach(revokedSessions::remove);
    }

    @Scheduled(fixedDelay = 60_000)
    void evictExpiredRevocations() {
        Instant cutoff = Instant.now().minusSeconds(REVOKED_SESSION_TTL_SECONDS);
        int removed = 0;
        var it = revokedSessions.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue().isBefore(cutoff)) {
                it.remove();
                removed++;
            }
        }
        if (removed > 0) {
            log.debug("Evicted {} expired revoked session entries", removed);
        }
    }
}
