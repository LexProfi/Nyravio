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
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * In-memory ring buffer of recent events for a single tenant, acting as a
 * read-through cache over the durable {@code event_log} table. Sequence
 * numbers are tenant-scoped and allocated by {@link EventLogSequenceService}.
 *
 * <p>For standalone/test usage, the buffer can generate local sequences
 * via {@link #addWithId} when no external sequence service is available.
 */
public class TenantEventBuffer {

    private static final Logger log = LoggerFactory.getLogger(TenantEventBuffer.class);
    static final int MAX_DISPATCH_QUEUE_SIZE = 10_000;

    private final int maxCapacity;
    private final Duration maxAge;
    private final LinkedList<RealtimeEvent> buffer = new LinkedList<>();
    private final ReadWriteLock lock = new ReentrantReadWriteLock();
    private long sequenceCounter;

    private final ConcurrentLinkedQueue<DispatchEntry> dispatchQueue = new ConcurrentLinkedQueue<>();
    private final AtomicInteger dispatchQueueSize = new AtomicInteger(0);
    private final AtomicBoolean draining = new AtomicBoolean(false);
    private final AtomicLong dispatchOverflowCount = new AtomicLong(0);

    public TenantEventBuffer(int maxCapacity, Duration maxAge) {
        this.maxCapacity = maxCapacity;
        this.maxAge = maxAge;
    }

    public long dispatchOverflowCount() {
        return dispatchOverflowCount.get();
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

    /**
     * Add an event using an internally-generated sequence and enqueue
     * for async dispatch (for tests and standalone usage).
     */
    public RealtimeEvent addAndDispatch(String type, Instant timestamp,
                                         Map<String, Object> payload,
                                         EventTarget target,
                                         Consumer<RealtimeEvent> deliveryCallback) {
        RealtimeEvent event;
        lock.writeLock().lock();
        try {
            long seq = ++sequenceCounter;
            String sseId = String.valueOf(seq);
            event = new RealtimeEvent(seq, sseId, type, timestamp, payload, target);
            buffer.addLast(event);
            evict();
            enqueueForDispatch(event, deliveryCallback);
        } finally {
            lock.writeLock().unlock();
        }
        drainDispatchQueue();
        return event;
    }

    /**
     * Add a pre-built event (with externally-allocated sequence) and enqueue
     * for async dispatch. Used by {@link EventPublisher} with DB-allocated sequences.
     */
    public void addAndDispatch(RealtimeEvent event, Consumer<RealtimeEvent> deliveryCallback) {
        lock.writeLock().lock();
        try {
            buffer.addLast(event);
            evict();
            enqueueForDispatch(event, deliveryCallback);
        } finally {
            lock.writeLock().unlock();
        }
        drainDispatchQueue();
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

    private void enqueueForDispatch(RealtimeEvent event, Consumer<RealtimeEvent> deliveryCallback) {
        if (dispatchQueueSize.get() < MAX_DISPATCH_QUEUE_SIZE) {
            dispatchQueue.add(new DispatchEntry(event, deliveryCallback));
            dispatchQueueSize.incrementAndGet();
        } else {
            dispatchOverflowCount.incrementAndGet();
            log.warn("Dispatch queue full ({}), skipping live delivery for seq={} (total overflows: {})",
                    MAX_DISPATCH_QUEUE_SIZE, event.sequenceId(), dispatchOverflowCount.get());
        }
    }

    private void drainDispatchQueue() {
        do {
            if (!draining.compareAndSet(false, true)) {
                return;
            }
            try {
                DispatchEntry entry;
                while ((entry = dispatchQueue.poll()) != null) {
                    dispatchQueueSize.decrementAndGet();
                    entry.callback.accept(entry.event);
                }
            } finally {
                draining.set(false);
            }
        } while (!dispatchQueue.isEmpty());
    }

    private record DispatchEntry(RealtimeEvent event, Consumer<RealtimeEvent> callback) {}
}
