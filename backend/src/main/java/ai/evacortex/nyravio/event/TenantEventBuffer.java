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

/**
 * In-memory ring buffer of recent events for a single tenant, acting as a
 * read-through cache over the durable {@code event_log} table. Sequence
 * numbers are tenant-scoped and allocated by {@link EventLogSequenceService}.
 *
 * <p>This buffer is purely a storage layer. Event delivery is handled
 * by {@link EventRouter} through the centralized {@link ConnectionEntry}
 * delivery mechanism.
 */
public class TenantEventBuffer {

    private final int maxCapacity;
    private final Duration maxAge;
    private final LinkedList<RealtimeEvent> buffer = new LinkedList<>();
    private final ReadWriteLock lock = new ReentrantReadWriteLock();
    private long sequenceCounter;

    public TenantEventBuffer(int maxCapacity, Duration maxAge) {
        this.maxCapacity = maxCapacity;
        this.maxAge = maxAge;
    }

    /**
     * Add an event using an internally-generated sequence (for tests
     * and standalone usage without a database sequence service).
     */
    public RealtimeEvent addWithId(String type, Instant timestamp,
                                   Map<String, Object> payload,
                                   EventTarget target) {
        lock.writeLock().lock();
        try {
            long seq = ++sequenceCounter;
            String sseId = String.valueOf(seq);
            RealtimeEvent event = new RealtimeEvent(seq, sseId, type, timestamp, payload, target);
            buffer.addLast(event);
            evict();
            return event;
        } finally {
            lock.writeLock().unlock();
        }
    }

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

    /**
     * Returns the latest sequence number in the buffer, or 0 if empty.
     */
    public long latestSequence() {
        lock.readLock().lock();
        try {
            return buffer.isEmpty() ? 0 : buffer.getLast().sequenceId();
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

    public Instant lastActivityTime() {
        lock.readLock().lock();
        try {
            return buffer.isEmpty() ? Instant.EPOCH : buffer.getLast().timestamp();
        } finally {
            lock.readLock().unlock();
        }
    }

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
