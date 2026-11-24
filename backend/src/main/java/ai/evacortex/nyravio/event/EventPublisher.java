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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.beans.factory.annotation.Autowired;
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
    private final ConcurrentHashMap<String, TenantEventBuffer> buffers = new ConcurrentHashMap<>();

    /**
     * JVM-scoped generation epoch. Initialised once at bean creation time from the
     * system clock. After an application restart this value changes, so SSE event
     * IDs from a previous process are never confused with new ones (DEF-007 fix).
     */
    private final long generation;

    @Autowired
    public EventPublisher(EventRouter router, ConnectionRegistry connectionRegistry,
                          RealtimeEventProperties properties, ObjectMapper objectMapper) {
        this.router = router;
        this.connectionRegistry = connectionRegistry;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.generation = System.currentTimeMillis();
    }

    /** Visible for testing — allows injecting a known generation value. */
    EventPublisher(EventRouter router, ConnectionRegistry connectionRegistry,
                   RealtimeEventProperties properties, ObjectMapper objectMapper,
                   long generation) {
        this.router = router;
        this.connectionRegistry = connectionRegistry;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.generation = generation;
    }

    public void publish(String tenantId, String type, Map<String, Object> payload, EventTarget target) {
        TenantEventBuffer buffer = getBuffer(tenantId);
        RealtimeEvent event = buffer.addWithIdAndDeliver(
                type, Instant.now(), payload, target, generation,
                e -> router.route(tenantId, e));

        log.debug("Event published: tenant={}, type={}, sseId={}", tenantId, type, event.sseId());
    }

    /**
     * Replays buffered events after the given composite SSE event ID.
     *
     * @param tenantId   the tenant whose buffer to replay from
     * @param sseEventId the composite ID in {@code "generation:sequence"} format
     * @param connection the reconnecting client connection
     */
    public void replay(String tenantId, String sseEventId, ConnectionEntry connection) {
        long[] parsed = parseCompositeId(sseEventId);
        if (parsed == null) {
            sendGapEvent(connection);
            return;
        }

        TenantEventBuffer buffer = getBuffer(tenantId);
        var maybeEvents = buffer.replayAfterChecked(parsed[0], parsed[1], generation);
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

        log.debug("Replayed {} of {} buffered events for connection {} after sseId {}",
                delivered, missed.size(), connection.connectionId(), sseEventId);
    }

    /** @return the JVM-scoped generation epoch (visible for testing) */
    long generation() {
        return generation;
    }

    /**
     * Parses a composite SSE event ID of format {@code "generation:sequence"}.
     *
     * @return a two-element array {@code [generation, sequence]}, or {@code null}
     *         if the format is invalid
     */
    static long[] parseCompositeId(String compositeId) {
        if (compositeId == null) return null;
        int colon = compositeId.indexOf(':');
        if (colon < 1 || colon == compositeId.length() - 1) return null;
        try {
            long gen = Long.parseLong(compositeId.substring(0, colon));
            long seq = Long.parseLong(compositeId.substring(colon + 1));
            return new long[]{gen, seq};
        } catch (NumberFormatException e) {
            return null;
        }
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
        }
        return candidates.size();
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
