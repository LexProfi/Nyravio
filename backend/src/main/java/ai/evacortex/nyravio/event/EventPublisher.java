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

import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantRepository;
import ai.evacortex.nyravio.tenant.TenantStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Service
public class EventPublisher {

    private static final Logger log = LoggerFactory.getLogger(EventPublisher.class);
    private static final int MAX_TENANTS = 1024;
    static final int MAX_REPLAY_BATCH_SIZE = 500;

    private final EventRouter router;
    private final ConnectionRegistry connectionRegistry;
    private final EventLogSequenceService sequenceService;
    private final EventLogRepository eventLogRepository;
    private final RealtimeEventProperties properties;
    private final ObjectMapper objectMapper;
    private final Optional<PostgresEventNotifier> crossInstanceNotifier;
    private final TenantRepository tenants;
    private final TransactionTemplate cleanupTransactions;
    private final ConcurrentHashMap<String, TenantEventBuffer> buffers = new ConcurrentHashMap<>();

    public EventPublisher(EventRouter router, ConnectionRegistry connectionRegistry,
                          EventLogSequenceService sequenceService,
                          EventLogRepository eventLogRepository,
                          RealtimeEventProperties properties, ObjectMapper objectMapper,
                          Optional<PostgresEventNotifier> crossInstanceNotifier,
                          TenantRepository tenants, PlatformTransactionManager manager) {
        this.router = router;
        this.connectionRegistry = connectionRegistry;
        this.sequenceService = sequenceService;
        this.eventLogRepository = eventLogRepository;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.crossInstanceNotifier = crossInstanceNotifier;
        this.tenants = tenants;
        this.cleanupTransactions = new TransactionTemplate(manager);
    }

    /**
     * Persist an event to the durable event log and deliver to live SSE
     * connections. The event log write participates in the caller's
     * transaction (or creates one if none exists), ensuring atomicity
     * with the business operation. Live delivery happens after commit.
     */
    @Transactional
    public void publish(String tenantId, String type, Map<String, Object> payload, EventTarget target) {
        Instant now = Instant.now();
        long seq = sequenceService.nextSequence(tenantId);
        String sseId = String.valueOf(seq);

        String payloadJson = serializeToJson(payload);
        eventLogRepository.save(new EventLogEntry(
                tenantId, seq, type, target.scope(), target.targetId(), payloadJson, now));

        RealtimeEvent event = new RealtimeEvent(seq, sseId, type, now, payload, target);
        TenantEventBuffer buffer = getBuffer(tenantId);

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    buffer.add(event);
                    router.route(tenantId, event);
                    crossInstanceNotifier.ifPresent(n -> n.notifyAfterCommit(tenantId, seq));
                }
            });
        } else {
            buffer.add(event);
            router.route(tenantId, event);
            crossInstanceNotifier.ifPresent(n -> n.notifyAfterCommit(tenantId, seq));
        }

        log.debug("Event published: tenant={}, type={}, seq={}", tenantId, type, seq);
    }

    /**
     * Returns the current latest committed sequence for a tenant.
     * Used to capture the replay watermark at connection registration time.
     */
    public long latestSequence(String tenantId) {
        TenantEventBuffer buffer = buffers.get(tenantId);
        if (buffer != null) {
            long bufferMax = buffer.latestSequence();
            if (bufferMax > 0) return bufferMax;
        }
        // Buffer miss: query the authoritative sequence from the DB.
        return sequenceService.currentSequence(tenantId);
    }

    /**
     * Replay missed events for a reconnecting client. Tries the in-memory
     * buffer first; falls back to the durable event log if the buffer
     * does not cover the requested range. Uses bounded batch reads.
     */
    public void replay(String tenantId, String sseEventId, ConnectionEntry connection) {
        Long sequence = parseNumericSseId(sseEventId);
        if (sequence == null) {
            sendGapEvent(connection);
            return;
        }

        // Try in-memory buffer first
        TenantEventBuffer buffer = getBuffer(tenantId);
        var maybeEvents = buffer.replayAfterChecked(sequence);
        if (maybeEvents.isPresent()) {
            replayEvents(maybeEvents.get(), connection);
            return;
        }

        // Fall back to durable event log with bounded multi-batch reads
        try {
            // Check if the requested sequence precedes the retained range
            var minSeq = eventLogRepository.findMinSequence(tenantId);
            if (minSeq.isPresent() && sequence < minSeq.get() - 1) {
                sendGapEvent(connection);
                return;
            }

            long cursor = sequence;
            int totalReplayed = 0;
            boolean complete = false;
            while (!complete && !connection.isTerminated()) {
                List<EventLogEntry> batch = eventLogRepository.findAfterSequenceBounded(
                        tenantId, cursor, MAX_REPLAY_BATCH_SIZE);
                if (batch.isEmpty()) {
                    if (totalReplayed == 0) {
                        sendGapEvent(connection);
                        return;
                    }
                    break;
                }
                List<RealtimeEvent> events = batch.stream()
                        .map(this::toRealtimeEvent)
                        .toList();
                replayEvents(events, connection);
                totalReplayed += events.size();
                cursor = batch.getLast().getSequenceNumber();
                if (batch.size() < MAX_REPLAY_BATCH_SIZE) {
                    complete = true;
                }
            }
            log.debug("Replayed {} events from event_log for connection {} after seq {}",
                    totalReplayed, connection.connectionId(), sequence);
        } catch (Exception e) {
            log.warn("Failed to replay from event_log: {}", e.getMessage());
            sendGapEvent(connection);
        }
    }

    private void replayEvents(List<RealtimeEvent> events, ConnectionEntry connection) {
        long watermark = connection.replayWatermark();
        int delivered = 0;
        for (RealtimeEvent event : events) {
            if (connection.isTerminated()) break;
            // Stop at watermark boundary: events beyond the watermark will
            // arrive via the pending live-event queue during transitionToLive,
            // preventing duplicates.
            if (watermark > 0 && event.sequenceId() > watermark) break;
            if (!router.matchesTarget(connection, event.target())) {
                continue;
            }
            ServerSentEvent<String> sse = router.toSse(event);
            router.deliverControl(connection, sse);
            if (connection.isTerminated()) break;
            delivered++;
        }
        log.debug("Replayed {} events for connection {} (watermark={})",
                delivered, connection.connectionId(), watermark);
    }

    static Long parseNumericSseId(String sseId) {
        if (sseId == null || sseId.isEmpty()) return null;
        if (sseId.indexOf(':') >= 0) return null;
        try {
            long seq = Long.parseLong(sseId);
            return seq > 0 ? seq : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private RealtimeEvent toRealtimeEvent(EventLogEntry entry) {
        Map<String, Object> payload = deserializePayload(entry.getPayload());
        EventTarget target = entry.getTargetId() != null
                ? new EventTarget(entry.getTargetScope(), entry.getTargetId())
                : new EventTarget(entry.getTargetScope(), null);
        return new RealtimeEvent(
                entry.getSequenceNumber(),
                String.valueOf(entry.getSequenceNumber()),
                entry.getEventType(),
                entry.getCreatedAt(),
                payload,
                target);
    }

    public void sendSystemConnected(ConnectionEntry connection) {
        String data = serializeSystemPayload(Map.of(
                "userId", connection.userId(),
                "connectionId", connection.connectionId()));
        ServerSentEvent<String> sse = ServerSentEvent.<String>builder()
                .event("system.connected")
                .data(data)
                .build();
        router.deliverControl(connection, sse);
    }

    void sendGapEvent(ConnectionEntry connection) {
        String data = serializeSystemPayload(Map.of(
                "message", "Events missed during disconnection. Perform a full state refresh."));
        ServerSentEvent<String> sse = ServerSentEvent.<String>builder()
                .event("system.gap")
                .data(data)
                .build();
        router.deliverControl(connection, sse);
        log.debug("Gap event sent to connection {}", connection.connectionId());
    }

    @Scheduled(cron = "0 0 * * * *")
    void cleanupOldEventLogEntries() {
        Instant cutoff = Instant.now().minus(Duration.ofHours(24));
        for (String tenantId : tenants.findIdsByStatus(TenantStatus.ACTIVE)) {
            TenantContext.set(tenantId);
            try {
                cleanupTransactions.executeWithoutResult(status -> cleanupCurrentTenant(cutoff));
            } finally {
                TenantContext.clear();
            }
        }
    }

    private void cleanupCurrentTenant(Instant cutoff) {
        int totalDeleted = 0;
        int batch;
        do {
            batch = eventLogRepository.deleteOlderThanBatch(cutoff, 1000);
            totalDeleted += batch;
        } while (batch >= 1000);
        if (totalDeleted > 0) {
            log.info("Cleaned up {} event_log entries older than 24h", totalDeleted);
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

    private String serializeToJson(Map<String, Object> payload) {
        if (payload == null || payload.isEmpty()) return "{}";
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            log.warn("Failed to serialize event payload: {}", e.getMessage());
            return "{}";
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> deserializePayload(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return objectMapper.readValue(json, Map.class);
        } catch (Exception e) {
            log.warn("Failed to deserialize event payload: {}", e.getMessage());
            return Map.of();
        }
    }

    private String serializeSystemPayload(Map<String, String> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            log.warn("Failed to serialize system event payload: {}", e.getMessage());
            return "{}";
        }
    }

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

    TenantEventBuffer getBuffer(String tenantId) {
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
