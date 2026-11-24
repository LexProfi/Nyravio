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
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;

public class TenantEventBuffer {

    private final int maxCapacity;
    private final Duration maxAge;
    private final LinkedList<RealtimeEvent> buffer = new LinkedList<>();
    private final ReadWriteLock lock = new ReentrantReadWriteLock();
    /** Protected by the write lock — only accessed inside addWithId / add. */
    private long sequenceCounter;

    public TenantEventBuffer(int maxCapacity, Duration maxAge) {
        this.maxCapacity = maxCapacity;
        this.maxAge = maxAge;
    }

    /**
     * Atomically assigns a composite SSE ID and inserts the event into the
     * buffer. The sequence counter increment and the buffer insertion happen
     * under a single write-lock acquisition, guaranteeing that buffer order
     * always matches sequence order (DEF-008 fix).
     *
     * @param generation JVM-scoped generation epoch (from {@code EventPublisher})
     * @return the fully constructed {@link RealtimeEvent} with its assigned IDs
     */
    public RealtimeEvent addWithId(String type, Instant timestamp,
                                   Map<String, Object> payload,
                                   EventTarget target, long generation) {
        lock.writeLock().lock();
        try {
            long seq = ++sequenceCounter;
            String sseId = generation + ":" + seq;
            RealtimeEvent event = new RealtimeEvent(seq, sseId, type, timestamp, payload, target);
            buffer.addLast(event);
            evict();
            return event;
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * Atomically assigns a composite SSE ID, inserts the event, and invokes
     * the given callback — all under the write lock. This guarantees that
     * delivery (via the callback) happens in the same order as sequence
     * assignment, preventing out-of-order delivery when multiple threads
     * publish concurrently.
     */
    public RealtimeEvent addWithIdAndDeliver(String type, Instant timestamp,
                                              Map<String, Object> payload,
                                              EventTarget target, long generation,
                                              Consumer<RealtimeEvent> deliveryCallback) {
        lock.writeLock().lock();
        try {
            long seq = ++sequenceCounter;
            String sseId = generation + ":" + seq;
            RealtimeEvent event = new RealtimeEvent(seq, sseId, type, timestamp, payload, target);
            buffer.addLast(event);
            evict();
            deliveryCallback.accept(event);
            return event;
        } finally {
            lock.writeLock().unlock();
        }
    }

    /** Add a pre-constructed event (for testing or replaying from external sources). */
    public void add(RealtimeEvent event) {
        lock.writeLock().lock();
        try {
            buffer.addLast(event);
            evict();
        } finally {
            lock.writeLock().unlock();
        }
    }

    public List<RealtimeEvent> replayAfter(long lastSequenceId) {
        lock.readLock().lock();
        try {
            return buffer.stream()
                    .filter(event -> event.sequenceId() > lastSequenceId)
                    .toList();
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Atomically checks whether the given generation and sequence are within
     * the buffered range and, if so, returns all events after that point.
     * <p>
     * A generation mismatch (e.g. client reconnecting after a JVM restart)
     * returns {@link Optional#empty()} to trigger a gap/full-refresh,
     * since sequence numbers from a previous generation are not comparable.
     *
     * @param generation the generation epoch from the client's last-event-id
     * @param lastSequenceId the sequence number from the client's last-event-id
     * @param currentGeneration the current JVM generation epoch
     * @return {@link Optional#empty()} on gap/generation mismatch; otherwise
     *         the list of subsequent events (may be empty when caught up).
     */
    public Optional<List<RealtimeEvent>> replayAfterChecked(
            long generation, long lastSequenceId, long currentGeneration) {
        lock.readLock().lock();
        try {
            if (generation != currentGeneration) {
                return Optional.empty();
            }
            if (buffer.isEmpty()) {
                return Optional.empty();
            }
            long firstSeq = buffer.getFirst().sequenceId();
            long lastSeq = buffer.getLast().sequenceId();
            if (lastSequenceId < firstSeq || lastSequenceId > lastSeq) {
                return Optional.empty();
            }
            return Optional.of(buffer.stream()
                    .filter(event -> event.sequenceId() > lastSequenceId)
                    .toList());
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * @deprecated Use {@link #replayAfterChecked(long, long, long)} with
     *             generation-aware composite IDs. Retained only for backward
     *             compatibility in tests that pre-construct events.
     */
    @Deprecated
    public Optional<List<RealtimeEvent>> replayAfterChecked(long lastSequenceId) {
        lock.readLock().lock();
        try {
            if (buffer.isEmpty()) {
                return Optional.empty();
            }
            long firstSeq = buffer.getFirst().sequenceId();
            long lastSeq = buffer.getLast().sequenceId();
            if (lastSequenceId < firstSeq || lastSequenceId > lastSeq) {
                return Optional.empty();
            }
            return Optional.of(buffer.stream()
                    .filter(event -> event.sequenceId() > lastSequenceId)
                    .toList());
        } finally {
            lock.readLock().unlock();
        }
    }

    public boolean contains(long sequenceId) {
        lock.readLock().lock();
        try {
            if (buffer.isEmpty()) {
                return false;
            }
            long firstSeq = buffer.getFirst().sequenceId();
            long lastSeq = buffer.getLast().sequenceId();
            return sequenceId >= firstSeq && sequenceId <= lastSeq;
        } finally {
            lock.readLock().unlock();
        }
    }

    public int size() {
        lock.readLock().lock();
        try {
            return buffer.size();
        } finally {
            lock.readLock().unlock();
        }
    }

    /** Timestamp of the newest event, or {@link Instant#EPOCH} if empty. */
    public Instant lastActivityTime() {
        lock.readLock().lock();
        try {
            return buffer.isEmpty() ? Instant.EPOCH : buffer.getLast().timestamp();
        } finally {
            lock.readLock().unlock();
        }
    }

    /** True when empty or when every buffered event has exceeded the TTL. */
    public boolean isStale() {
        lock.readLock().lock();
        try {
            if (buffer.isEmpty()) return true;
            return buffer.getLast().timestamp().plus(maxAge).isBefore(Instant.now());
        } finally {
            lock.readLock().unlock();
        }
    }

    private void evict() {
        Instant cutoff = Instant.now().minus(maxAge);
        while (!buffer.isEmpty() && buffer.getFirst().timestamp().isBefore(cutoff)) {
            buffer.removeFirst();
        }
        while (buffer.size() > maxCapacity) {
            buffer.removeFirst();
        }
    }
}
