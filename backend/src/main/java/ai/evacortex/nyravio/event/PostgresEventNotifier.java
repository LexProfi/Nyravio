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
import jakarta.annotation.PreDestroy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Cross-instance event delivery using PostgreSQL LISTEN/NOTIFY.
 * Sends a NOTIFY after each event commit, and listens for notifications
 * on a dedicated JDBC connection to deliver events from other instances.
 *
 * <p>Disabled by default; enable with {@code nyravio.realtime.cross-instance-delivery=true}.
 * Only functional on PostgreSQL — not available in H2 test mode.
 */
@Component
@ConditionalOnProperty(name = "nyravio.realtime.cross-instance-delivery", havingValue = "true")
public class PostgresEventNotifier {

    private static final Logger log = LoggerFactory.getLogger(PostgresEventNotifier.class);
    private static final String CHANNEL = "nyravio_events";
    private static final long POLL_INTERVAL_MS = 500;
    private static final long RECONNECT_DELAY_MS = 5_000;

    private final DataSource notifyDataSource;
    private final EventRouter router;
    private final EventLogRepository eventLogRepository;
    private final ConnectionRegistry connectionRegistry;
    private final tools.jackson.databind.ObjectMapper objectMapper;
    private final AtomicBoolean running = new AtomicBoolean(true);
    private final ScheduledExecutorService executor;
    private volatile Connection listenConnection;

    /**
     * @param dataSource the primary (possibly routing) DataSource — used as
     *                   fallback in single-tenant mode
     * @param applicationContext used to detect multi-tenant mode and resolve
     *                          the control-plane DataSource for LISTEN/NOTIFY
     */
    public PostgresEventNotifier(DataSource dataSource,
                                 ApplicationContext applicationContext,
                                 EventRouter router,
                                 EventLogRepository eventLogRepository,
                                 ConnectionRegistry connectionRegistry,
                                 tools.jackson.databind.ObjectMapper objectMapper) {
        // In multi-tenant mode, LISTEN/NOTIFY must use the control-plane
        // DataSource — the routing DataSource requires TenantContext which
        // is not available on the listener thread.
        if (applicationContext.containsBean("controlPlaneDataSource")) {
            this.notifyDataSource = applicationContext.getBean(
                    "controlPlaneDataSource", DataSource.class);
        } else {
            this.notifyDataSource = dataSource;
        }
        this.router = router;
        this.eventLogRepository = eventLogRepository;
        this.connectionRegistry = connectionRegistry;
        this.objectMapper = objectMapper;
        this.executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = Thread.ofPlatform().name("pg-event-listener").unstarted(r);
            t.setDaemon(true);
            return t;
        });
        startListener();
        log.info("PostgreSQL cross-instance event notifier started on channel '{}'", CHANNEL);
    }

    /**
     * Schedule a NOTIFY after the current transaction commits. The payload
     * is {@code tenantId:sequenceNumber} to enable targeted delivery.
     */
    public void notifyAfterCommit(String tenantId, long sequenceNumber) {
        if (!running.get()) return;
        String payload = tenantId + ":" + sequenceNumber;
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            sendNotify(payload);
                        }
                    });
        } else {
            sendNotify(payload);
        }
    }

    private void sendNotify(String payload) {
        try (Connection conn = notifyDataSource.getConnection();
             Statement stmt = conn.createStatement()) {
            stmt.execute("NOTIFY " + CHANNEL + ", '" + payload.replace("'", "''") + "'");
        } catch (SQLException e) {
            log.warn("Failed to send NOTIFY on '{}': {}", CHANNEL, e.getMessage());
        }
    }

    private void startListener() {
        executor.schedule(this::listenLoop, 0, TimeUnit.MILLISECONDS);
    }

    private void listenLoop() {
        while (running.get()) {
            try {
                ensureListenConnection();
                PGConnection pgConn = listenConnection.unwrap(PGConnection.class);
                PGNotification[] notifications = pgConn.getNotifications(
                        (int) POLL_INTERVAL_MS);
                if (notifications != null) {
                    for (PGNotification n : notifications) {
                        handleNotification(n.getParameter());
                    }
                }
            } catch (Exception e) {
                if (!running.get()) return;
                log.warn("LISTEN connection error on '{}': {}. Reconnecting in {}ms",
                        CHANNEL, e.getMessage(), RECONNECT_DELAY_MS);
                closeListenConnection();
                try {
                    Thread.sleep(RECONNECT_DELAY_MS);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private void handleNotification(String payload) {
        if (payload == null || payload.isEmpty()) return;
        int colonIdx = payload.indexOf(':');
        if (colonIdx < 0) {
            log.debug("Invalid NOTIFY payload (no colon): {}", payload);
            return;
        }
        String tenantId = payload.substring(0, colonIdx);
        long sequenceNumber;
        try {
            sequenceNumber = Long.parseLong(payload.substring(colonIdx + 1));
        } catch (NumberFormatException e) {
            log.debug("Invalid NOTIFY payload (bad sequence): {}", payload);
            return;
        }

        // Skip if no local connections for this tenant
        if (!connectionRegistry.hasTenant(tenantId)) {
            return;
        }

        // Set TenantContext so the routing DataSource can resolve the
        // tenant database. The listener thread runs without ambient context.
        String previous = TenantContext.get();
        try {
            TenantContext.set(tenantId);
            List<EventLogEntry> entries = eventLogRepository.findAfterSequenceBounded(
                    tenantId, sequenceNumber - 1, 1);
            if (entries.isEmpty()) {
                log.debug("NOTIFY event not found in log: tenant={}, seq={}", tenantId, sequenceNumber);
                return;
            }
            RealtimeEvent event = toRealtimeEvent(entries.getFirst());
            router.route(tenantId, event);
            log.debug("Cross-instance event delivered: tenant={}, seq={}", tenantId, sequenceNumber);
        } catch (Exception e) {
            log.warn("Failed to deliver cross-instance event: tenant={}, seq={}, error={}",
                    tenantId, sequenceNumber, e.getMessage());
        } finally {
            if (previous == null) TenantContext.clear();
            else TenantContext.set(previous);
        }
    }

    @SuppressWarnings("unchecked")
    private RealtimeEvent toRealtimeEvent(EventLogEntry entry) {
        java.util.Map<String, Object> payload;
        String json = entry.getPayload();
        if (json == null || json.isBlank()) {
            payload = java.util.Map.of();
        } else {
            try {
                payload = objectMapper.readValue(json, java.util.Map.class);
            } catch (Exception e) {
                log.warn("Failed to deserialize cross-instance event payload: {}", e.getMessage());
                payload = java.util.Map.of();
            }
        }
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

    private void ensureListenConnection() throws SQLException {
        if (listenConnection != null && !listenConnection.isClosed()) {
            return;
        }
        listenConnection = notifyDataSource.getConnection();
        listenConnection.setAutoCommit(true);
        try (Statement stmt = listenConnection.createStatement()) {
            stmt.execute("LISTEN " + CHANNEL);
        }
        log.info("LISTEN connection established on channel '{}'", CHANNEL);
    }

    private void closeListenConnection() {
        if (listenConnection != null) {
            try {
                listenConnection.close();
            } catch (SQLException ignored) {
            }
            listenConnection = null;
        }
    }

    @PreDestroy
    void shutdown() {
        running.set(false);
        executor.shutdownNow();
        closeListenConnection();
        log.info("PostgreSQL event notifier shut down");
    }
}
