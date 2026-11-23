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

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
public class EventPublisher {

    private static final Logger log = LoggerFactory.getLogger(EventPublisher.class);
    private static final int MAX_TENANTS = 1024;

    private final EventRouter router;
    private final ConnectionRegistry connectionRegistry;
    private final RealtimeEventProperties properties;
    private final ObjectMapper objectMapper;
    private final ConcurrentHashMap<String, AtomicLong> idGenerators = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, TenantEventBuffer> buffers = new ConcurrentHashMap<>();

    public EventPublisher(EventRouter router, ConnectionRegistry connectionRegistry,
                          RealtimeEventProperties properties, ObjectMapper objectMapper) {
        this.router = router;
        this.connectionRegistry = connectionRegistry;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    public void publish(String tenantId, String type, Map<String, Object> payload, EventTarget target) {
        long id = nextId(tenantId);
        RealtimeEvent event = new RealtimeEvent(id, type, Instant.now(), payload, target);

        getBuffer(tenantId).add(event);
        router.route(tenantId, event);

        log.debug("Event published: tenant={}, type={}, id={}", tenantId, type, id);
    }

    public void replay(String tenantId, long lastEventId, ConnectionEntry connection) {
        TenantEventBuffer buffer = getBuffer(tenantId);
        var maybeEvents = buffer.replayAfterChecked(lastEventId);
        if (maybeEvents.isEmpty()) {
            sendGapEvent(connection);
            return;
        }

        List<RealtimeEvent> missed = maybeEvents.get();
        int delivered = 0;
        for (RealtimeEvent event : missed) {
            if (!router.matchesTarget(connection, event.target())) {
                continue;
            }
            ServerSentEvent<String> sse = router.toSse(event);
            router.deliverDirect(connection, sse);
            delivered++;
        }

        log.debug("Replayed {} of {} buffered events for connection {} after id {}",
                delivered, missed.size(), connection.connectionId(), lastEventId);
    }

    public void sendSystemConnected(ConnectionEntry connection) {
        String data = serializeSystemPayload(Map.of(
                "userId", connection.userId(),
                "connectionId", connection.connectionId()));
        ServerSentEvent<String> sse = ServerSentEvent.<String>builder()
                .event("system.connected")
                .data(data)
                .build();
        router.deliverDirect(connection, sse);
    }

    private void sendGapEvent(ConnectionEntry connection) {
        String data = serializeSystemPayload(Map.of(
                "message", "Events missed during disconnection. Perform a full state refresh."));
        ServerSentEvent<String> sse = ServerSentEvent.<String>builder()
                .event("system.gap")
                .data(data)
                .build();
        router.deliverDirect(connection, sse);
        log.debug("Gap event sent to connection {}", connection.connectionId());
    }

    private String serializeSystemPayload(Map<String, String> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            log.warn("Failed to serialize system event payload: {}", e.getMessage());
            return "{}";
        }
    }

    @Scheduled(fixedDelay = 300_000)
    void evictInactiveTenants() {
        int stale = evictStaleBuffers();
        int lru = 0;
        if (buffers.size() > MAX_TENANTS) {
            lru = evictLruInactive(buffers.size() - MAX_TENANTS);
        }
        if (stale > 0 || lru > 0) {
            log.info("Evicted {} stale + {} LRU tenant buffers, {} remaining",
                    stale, lru, buffers.size());
        }
        if (buffers.size() > MAX_TENANTS) {
            log.warn("Active tenant buffer count ({}) exceeds cap ({}) "
                    + "— all remaining tenants have live connections",
                    buffers.size(), MAX_TENANTS);
        }
    }

    /** Evict buffers for tenants that are stale and have no active connections. */
    private int evictStaleBuffers() {
        Set<String> activeTenants = connectionRegistry.activeTenants();
        List<String> stale = buffers.entrySet().stream()
                .filter(e -> e.getValue().isStale() && !activeTenants.contains(e.getKey()))
                .map(Map.Entry::getKey)
                .toList();
        for (String tenantId : stale) {
            buffers.remove(tenantId);
            idGenerators.remove(tenantId);
        }
        return stale.size();
    }

    /** Evict the oldest inactive tenant buffers (by last activity) to make room. */
    private int evictLruInactive(int count) {
        if (count <= 0) return 0;
        Set<String> activeTenants = connectionRegistry.activeTenants();
        List<String> candidates = buffers.entrySet().stream()
                .filter(e -> !activeTenants.contains(e.getKey()))
                .sorted(Comparator.comparing(e -> e.getValue().lastActivityTime()))
                .limit(count)
                .map(Map.Entry::getKey)
                .toList();
        for (String tenantId : candidates) {
            buffers.remove(tenantId);
            idGenerators.remove(tenantId);
        }
        return candidates.size();
    }

    private long nextId(String tenantId) {
        return idGenerators.computeIfAbsent(tenantId,
                        k -> new AtomicLong(0))
                .incrementAndGet();
    }

    private TenantEventBuffer getBuffer(String tenantId) {
        TenantEventBuffer existing = buffers.get(tenantId);
        if (existing != null) return existing;
        enforceCapacity();
        return buffers.computeIfAbsent(tenantId, k ->
                new TenantEventBuffer(
                        properties.eventBufferCapacity(),
                        Duration.ofMinutes(properties.eventBufferTtlMinutes())));
    }

    private void enforceCapacity() {
        if (buffers.size() < MAX_TENANTS) return;
        evictStaleBuffers();
        if (buffers.size() < MAX_TENANTS) return;
        evictLruInactive(buffers.size() - MAX_TENANTS + 1);
    }
}
