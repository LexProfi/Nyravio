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
import java.util.Optional;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

public class TenantEventBuffer {

    private final int maxCapacity;
    private final Duration maxAge;
    private final LinkedList<RealtimeEvent> buffer = new LinkedList<>();
    private final ReadWriteLock lock = new ReentrantReadWriteLock();

    public TenantEventBuffer(int maxCapacity, Duration maxAge) {
        this.maxCapacity = maxCapacity;
        this.maxAge = maxAge;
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

    public List<RealtimeEvent> replayAfter(long lastEventId) {
        lock.readLock().lock();
        try {
            return buffer.stream()
                    .filter(event -> event.id() > lastEventId)
                    .toList();
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Atomically checks whether {@code lastEventId} is within the buffered
     * range and, if so, returns all events after it. The contains-check and
     * the replay happen under a single read-lock acquisition, eliminating
     * the TOCTOU race where an eviction between separate contains() and
     * replayAfter() calls could produce incorrect results.
     *
     * @return {@link Optional#empty()} when the ID falls outside the buffered
     *         range (gap); otherwise the list of subsequent events (may be empty
     *         when lastEventId equals the latest buffered ID).
     */
    public Optional<List<RealtimeEvent>> replayAfterChecked(long lastEventId) {
        lock.readLock().lock();
        try {
            if (buffer.isEmpty()) {
                return Optional.empty();
            }
            long firstId = buffer.getFirst().id();
            long lastId = buffer.getLast().id();
            if (lastEventId < firstId || lastEventId > lastId) {
                return Optional.empty();
            }
            return Optional.of(buffer.stream()
                    .filter(event -> event.id() > lastEventId)
                    .toList());
        } finally {
            lock.readLock().unlock();
        }
    }

    public boolean contains(long eventId) {
        lock.readLock().lock();
        try {
            if (buffer.isEmpty()) {
                return false;
            }
            long firstId = buffer.getFirst().id();
            long lastId = buffer.getLast().id();
            return eventId >= firstId && eventId <= lastId;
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
