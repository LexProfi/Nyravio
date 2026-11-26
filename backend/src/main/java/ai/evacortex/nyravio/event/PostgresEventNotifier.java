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
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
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

    private final DataSource dataSource;
    private final AtomicBoolean running = new AtomicBoolean(true);
    private final ScheduledExecutorService executor;
    private volatile Connection listenConnection;

    public PostgresEventNotifier(DataSource dataSource) {
        this.dataSource = dataSource;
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
        try (Connection conn = dataSource.getConnection();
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
        // Currently logs the notification. Full cross-instance event delivery
        // (reading from event_log and routing to local connections) is
        // implemented in Stage C when the replay/live watermark protocol
        // provides the necessary infrastructure.
        log.debug("Received NOTIFY on '{}': {}", CHANNEL, payload);
    }

    private void ensureListenConnection() throws SQLException {
        if (listenConnection != null && !listenConnection.isClosed()) {
            return;
        }
        listenConnection = dataSource.getConnection();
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
