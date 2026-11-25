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
    private boolean replaying = true;
    private boolean replayOverflowed = false;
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

    public String connectionId() {
        return connectionId;
    }

    public String tenantId() {
        return tenantId;
    }

    public String userId() {
        return userId;
    }

    public String sessionId() {
        return sessionId;
    }

    public Sinks.Many<ServerSentEvent<String>> sink() {
        return sink;
    }

    public Instant connectedAt() {
        return connectedAt;
    }

    public int getAndResetDroppedCount() {
        return droppedEventCount.getAndSet(0);
    }

    public int incrementDropped() {
        return droppedEventCount.incrementAndGet();
    }

    public int droppedCount() {
        return droppedEventCount.get();
    }

    public enum EnqueueResult { ENQUEUED, ALREADY_LIVE, OVERFLOW }

    /**
     * Enqueue a live event while replay is in progress.
     *
     * @return ENQUEUED if queued, ALREADY_LIVE if no longer replaying,
     *         OVERFLOW if the pending queue is full (gap event required)
     */
    public EnqueueResult tryEnqueueWhileReplaying(ServerSentEvent<String> sse) {
        lifecycleLock.lock();
        try {
            if (!replaying) return EnqueueResult.ALREADY_LIVE;
            if (pendingLiveEvents.size() >= MAX_PENDING_LIVE_EVENTS) {
                replayOverflowed = true;
                return EnqueueResult.OVERFLOW;
            }
            pendingLiveEvents.add(sse);
            return EnqueueResult.ENQUEUED;
        } finally {
            lifecycleLock.unlock();
        }
    }

    /**
     * Transition from replay phase to live delivery.
     *
     * <p>If the pending queue overflowed during replay, the queue is cleared
     * and no pending events are flushed — the caller should send a gap event.
     *
     * @return {@code true} if transition was clean; {@code false} if overflow occurred
     */
    public boolean transitionToLive(Consumer<ServerSentEvent<String>> deliverer) {
        lifecycleLock.lock();
        try {
            replaying = false;
            if (replayOverflowed) {
                pendingLiveEvents.clear();
                return false;
            }
            ServerSentEvent<String> sse;
            while ((sse = pendingLiveEvents.poll()) != null) {
                deliverer.accept(sse);
            }
            return true;
        } finally {
            lifecycleLock.unlock();
        }
    }

    public void skipReplay() {
        lifecycleLock.lock();
        try {
            replaying = false;
            pendingLiveEvents.clear();
        } finally {
            lifecycleLock.unlock();
        }
    }

    public boolean isReplaying() {
        return replaying;
    }

    public boolean isReplayOverflowed() {
        return replayOverflowed;
    }
}
