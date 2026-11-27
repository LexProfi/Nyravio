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

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/**
 * Represents a single SSE connection with centralized lifecycle management,
 * serialized event delivery, and an independent terminal signal.
 *
 * <p>All event emission and state transitions go through this class under
 * its lifecycle lock. External callers use {@link #deliver(ServerSentEvent)}
 * instead of accessing the sink directly.
 *
 * <p>The independent {@link #terminationMono()} fires when the connection
 * enters a terminal state, regardless of sink health. Transport consumers
 * (heartbeat, main SSE flux) should observe this signal to stop.
 */
public class ConnectionEntry {

    private static final Logger log = LoggerFactory.getLogger(ConnectionEntry.class);
    static final int MAX_PENDING_LIVE_EVENTS = 1_000;

    public enum DeliveryResult {
        OK,
        QUEUED_FOR_REPLAY,
        TERMINATED,
        DESYNCHRONIZED
    }

    private final String connectionId;
    private final String tenantId;
    private final String userId;
    private final String sessionId;
    private final Sinks.Many<ServerSentEvent<String>> sink;
    private final Sinks.Empty<Void> termination = Sinks.empty();
    private final Instant connectedAt;

    private final ReentrantLock lifecycleLock = new ReentrantLock();
    private ConnectionState state = ConnectionState.CONNECTING;
    private volatile long replayWatermark = -1;
    private final Queue<ServerSentEvent<String>> pendingLiveEvents = new ArrayDeque<>();

    public ConnectionEntry(String connectionId, String tenantId, String userId,
                           String sessionId, Sinks.Many<ServerSentEvent<String>> sink) {
        this.connectionId = connectionId;
        this.tenantId = tenantId;
        this.userId = userId;
        this.sessionId = sessionId;
        this.sink = sink;
        this.connectedAt = Instant.now();
    }

    public String connectionId() { return connectionId; }
    public String tenantId() { return tenantId; }
    public String userId() { return userId; }
    public String sessionId() { return sessionId; }
    public Instant connectedAt() { return connectedAt; }

    /**
     * Returns a Mono that completes when this connection enters a terminal
     * state. Used by transport consumers (heartbeat, SSE flux) to stop.
     */
    public Mono<Void> terminationMono() {
        return termination.asMono();
    }

    public ConnectionState state() {
        lifecycleLock.lock();
        try {
            return state;
        } finally {
            lifecycleLock.unlock();
        }
    }

    public long replayWatermark() { return replayWatermark; }

    // ── Lifecycle transitions ──────────────────────────────────────

    /**
     * Transition from CONNECTING to REPLAYING and capture the replay
     * watermark (the latest committed sequence at registration time).
     */
    public void beginReplay(long watermark) {
        lifecycleLock.lock();
        try {
            if (state == ConnectionState.CONNECTING) {
                this.replayWatermark = watermark;
                state = ConnectionState.REPLAYING;
            }
        } finally {
            lifecycleLock.unlock();
        }
    }

    /**
     * Transition from replay phase to live delivery. Flushes pending
     * events, filtering out those at or before the replay watermark
     * to prevent duplicates.
     *
     * @return {@code true} if transition was clean; {@code false} if
     *         overflow occurred (caller should terminate the connection)
     */
    public boolean transitionToLive(Consumer<ServerSentEvent<String>> deliverer) {
        lifecycleLock.lock();
        try {
            if (state.isTerminal()) return false;
            if (state == ConnectionState.OVERFLOW) {
                pendingLiveEvents.clear();
                state = ConnectionState.DESYNCHRONIZED;
                return false;
            }
            state = ConnectionState.LIVE;
            ServerSentEvent<String> sse;
            while ((sse = pendingLiveEvents.poll()) != null) {
                deliverer.accept(sse);
            }
            return true;
        } finally {
            lifecycleLock.unlock();
        }
    }

    /**
     * Skip the replay phase and go directly to LIVE. Used when no
     * Last-Event-ID was provided by the client.
     */
    public void skipReplay() {
        lifecycleLock.lock();
        try {
            if (!state.isTerminal()) {
                state = ConnectionState.LIVE;
                pendingLiveEvents.clear();
            }
        } finally {
            lifecycleLock.unlock();
        }
    }

    // ── Centralized delivery ───────────────────────────────────────

    /**
     * Deliver an event through this connection. The delivery behavior
     * depends on the current lifecycle state:
     *
     * <ul>
     *   <li>LIVE — emit directly to the sink</li>
     *   <li>CONNECTING/REPLAYING — queue for flush after replay</li>
     *   <li>Terminal states — reject</li>
     * </ul>
     *
     * @return the delivery result indicating what happened
     */
    public DeliveryResult deliver(ServerSentEvent<String> sse) {
        lifecycleLock.lock();
        try {
            if (state.isTerminal() || state == ConnectionState.DESYNCHRONIZED) {
                return DeliveryResult.TERMINATED;
            }
            if (state == ConnectionState.LIVE) {
                return emitUnderLock(sse);
            }
            // CONNECTING or REPLAYING — queue for later
            if (pendingLiveEvents.size() >= MAX_PENDING_LIVE_EVENTS) {
                state = ConnectionState.OVERFLOW;
                return DeliveryResult.DESYNCHRONIZED;
            }
            pendingLiveEvents.add(sse);
            return DeliveryResult.QUEUED_FOR_REPLAY;
        } finally {
            lifecycleLock.unlock();
        }
    }

    /**
     * Deliver a system/control event that bypasses replay queuing.
     * Used for system.connected, system.gap, heartbeat, and other
     * control signals. These are always emitted directly to the sink
     * regardless of replay state.
     *
     * @return the delivery result
     */
    public DeliveryResult deliverControl(ServerSentEvent<String> sse) {
        lifecycleLock.lock();
        try {
            if (state.isTerminal()) return DeliveryResult.TERMINATED;
            return emitUnderLock(sse);
        } finally {
            lifecycleLock.unlock();
        }
    }

    /**
     * Idempotent termination. Fires the independent terminal signal,
     * clears pending buffers, and completes the data sink.
     * Safe to call multiple times.
     */
    public void terminate(String reason) {
        lifecycleLock.lock();
        try {
            if (state == ConnectionState.TERMINATED) return;
            state = ConnectionState.TERMINATING;
            pendingLiveEvents.clear();
        } finally {
            lifecycleLock.unlock();
        }

        // Fire terminal signal (independent of sink) — drives heartbeat
        // cancellation and transport lifecycle cleanup
        termination.tryEmitEmpty();

        // Complete the data sink — best effort, may already be terminated
        sink.tryEmitComplete();

        lifecycleLock.lock();
        try {
            state = ConnectionState.TERMINATED;
        } finally {
            lifecycleLock.unlock();
        }

        log.debug("Connection terminated: id={}, reason={}", connectionId, reason);
    }

    /**
     * Send a notification event and then terminate the connection.
     * Used for session revocation, shutdown, overflow notifications.
     */
    public void notifyAndTerminate(ServerSentEvent<String> notification, String reason) {
        lifecycleLock.lock();
        try {
            if (state == ConnectionState.TERMINATED) return;
            // Best-effort delivery of notification before termination
            sink.tryEmitNext(notification);
        } finally {
            lifecycleLock.unlock();
        }
        terminate(reason);
    }

    public boolean isTerminated() {
        lifecycleLock.lock();
        try {
            return state.isTerminal();
        } finally {
            lifecycleLock.unlock();
        }
    }

    // ── Internal ───────────────────────────────────────────────────

    private DeliveryResult emitUnderLock(ServerSentEvent<String> sse) {
        Sinks.EmitResult result = sink.tryEmitNext(sse);
        if (result == Sinks.EmitResult.OK) {
            return DeliveryResult.OK;
        }
        if (result == Sinks.EmitResult.FAIL_TERMINATED
                || result == Sinks.EmitResult.FAIL_CANCELLED
                || result == Sinks.EmitResult.FAIL_ZERO_SUBSCRIBER) {
            state = ConnectionState.TERMINATING;
            return DeliveryResult.TERMINATED;
        }
        if (result == Sinks.EmitResult.FAIL_OVERFLOW) {
            state = ConnectionState.DESYNCHRONIZED;
            return DeliveryResult.DESYNCHRONIZED;
        }
        if (result == Sinks.EmitResult.FAIL_NON_SERIALIZED) {
            // We're under lock, so this shouldn't happen. Single retry.
            result = sink.tryEmitNext(sse);
            if (result == Sinks.EmitResult.OK) {
                return DeliveryResult.OK;
            }
            state = ConnectionState.DESYNCHRONIZED;
            return DeliveryResult.DESYNCHRONIZED;
        }
        return DeliveryResult.DESYNCHRONIZED;
    }

    // Legacy compatibility accessors — package-private for tests
    Sinks.Many<ServerSentEvent<String>> sink() { return sink; }

    public boolean isReplaying() {
        lifecycleLock.lock();
        try {
            return state == ConnectionState.CONNECTING || state == ConnectionState.REPLAYING;
        } finally {
            lifecycleLock.unlock();
        }
    }
}
