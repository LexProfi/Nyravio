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
import java.util.List;
import java.util.Map;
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
    private final RealtimeEventProperties properties;
    private final ObjectMapper objectMapper;
    private final ConcurrentHashMap<String, AtomicLong> idGenerators = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, TenantEventBuffer> buffers = new ConcurrentHashMap<>();

    public EventPublisher(EventRouter router, RealtimeEventProperties properties,
                          ObjectMapper objectMapper) {
        this.router = router;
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
        if (!buffer.contains(lastEventId)) {
            sendGapEvent(connection);
            return;
        }

        List<RealtimeEvent> missed = buffer.replayAfter(lastEventId);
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
        buffers.entrySet().removeIf(e -> e.getValue().size() == 0);
        idGenerators.keySet().retainAll(buffers.keySet());
        if (buffers.size() > MAX_TENANTS) {
            log.warn("Active tenant buffer count ({}) exceeds cap ({})",
                    buffers.size(), MAX_TENANTS);
        }
    }

    private long nextId(String tenantId) {
        return idGenerators.computeIfAbsent(tenantId, k -> new AtomicLong(0))
                .incrementAndGet();
    }

    private TenantEventBuffer getBuffer(String tenantId) {
        return buffers.computeIfAbsent(tenantId, k ->
                new TenantEventBuffer(
                        properties.eventBufferCapacity(),
                        Duration.ofMinutes(properties.eventBufferTtlMinutes())));
    }
}
