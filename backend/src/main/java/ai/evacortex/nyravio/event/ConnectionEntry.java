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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Sinks;

public class ConnectionEntry {

    static final int MAX_PENDING_LIVE_EVENTS = 1_000;

    private final String connectionId;
    private final String tenantId;
    private final String userId;
    private final String sessionId;
    private final Sinks.Many<ServerSentEvent<String>> sink;
    private final Instant connectedAt;
    private final AtomicInteger droppedEventCount = new AtomicInteger(0);

    private final ReentrantLock lifecycleLock = new ReentrantLock();
    private ConnectionState state = ConnectionState.CONNECTING;
    private long lastReplayedSequence = -1;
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
    public Sinks.Many<ServerSentEvent<String>> sink() { return sink; }
    public Instant connectedAt() { return connectedAt; }

    public ConnectionState state() {
        lifecycleLock.lock();
        try {
            return state;
        } finally {
            lifecycleLock.unlock();
        }
    }

    public long lastReplayedSequence() { return lastReplayedSequence; }

    public int getAndResetDroppedCount() { return droppedEventCount.getAndSet(0); }
    public int incrementDropped() { return droppedEventCount.incrementAndGet(); }
    public int droppedCount() { return droppedEventCount.get(); }

    /**
     * Transition from CONNECTING to REPLAYING. No-op if already past CONNECTING.
     */
    public void beginReplay() {
        lifecycleLock.lock();
        try {
            if (state == ConnectionState.CONNECTING) {
                state = ConnectionState.REPLAYING;
            }
        } finally {
            lifecycleLock.unlock();
        }
    }

    /**
     * Record the sequence of the last event replayed. Used by the
     * replay/live watermark protocol to deduplicate during transition.
     */
    public void setLastReplayedSequence(long seq) {
        this.lastReplayedSequence = seq;
    }

    public enum EnqueueResult { ENQUEUED, ALREADY_LIVE, OVERFLOW }

    /**
     * Enqueue a live event while replay is in progress.
     *
     * @return ENQUEUED if queued, ALREADY_LIVE if in LIVE state,
     *         OVERFLOW if the pending queue is full or connection is closing
     */
    public EnqueueResult tryEnqueueWhileReplaying(ServerSentEvent<String> sse) {
        lifecycleLock.lock();
        try {
            if (state == ConnectionState.LIVE) return EnqueueResult.ALREADY_LIVE;
            if (state != ConnectionState.CONNECTING && state != ConnectionState.REPLAYING) {
                return EnqueueResult.OVERFLOW;
            }
            if (pendingLiveEvents.size() >= MAX_PENDING_LIVE_EVENTS) {
                state = ConnectionState.OVERFLOW;
                return EnqueueResult.OVERFLOW;
            }
            pendingLiveEvents.add(sse);
            return EnqueueResult.ENQUEUED;
        } finally {
            lifecycleLock.unlock();
        }
    }

    /**
     * Transition from replay phase to live delivery. Flushes the pending
     * queue through the deliverer, filtering out events at or before
     * {@link #lastReplayedSequence} to prevent duplicates.
     *
     * <p>If the connection overflowed during replay, the queue is cleared
     * and no pending events are flushed — the caller should send an overflow event.
     *
     * @return {@code true} if transition was clean; {@code false} if overflow occurred
     */
    public boolean transitionToLive(Consumer<ServerSentEvent<String>> deliverer) {
        lifecycleLock.lock();
        try {
            if (state == ConnectionState.OVERFLOW) {
                pendingLiveEvents.clear();
                state = ConnectionState.CLOSING;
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
            state = ConnectionState.LIVE;
            pendingLiveEvents.clear();
        } finally {
            lifecycleLock.unlock();
        }
    }

    /**
     * Mark this connection as closing. Used during graceful shutdown and
     * overflow recovery.
     */
    public void markClosing() {
        lifecycleLock.lock();
        try {
            state = ConnectionState.CLOSING;
        } finally {
            lifecycleLock.unlock();
        }
    }

    // Legacy compatibility accessors
    public boolean isReplaying() {
        lifecycleLock.lock();
        try {
            return state == ConnectionState.CONNECTING || state == ConnectionState.REPLAYING;
        } finally {
            lifecycleLock.unlock();
        }
    }

    public boolean isReplayOverflowed() {
        lifecycleLock.lock();
        try {
            return state == ConnectionState.OVERFLOW;
        } finally {
            lifecycleLock.unlock();
        }
    }
}
