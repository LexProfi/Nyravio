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
package ai.evacortex.nyravio.llm;

import java.time.Instant;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

/** Cancellation and absolute deadline shared by all tools in one request. */
public final class ExecutionControl {
    private final Instant deadline;
    private final Semaphore concurrentOperations;
    private final AtomicLong remainingCostUnits;
    private final AtomicLong remainingResultBytes;
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final CopyOnWriteArrayList<Runnable> hooks = new CopyOnWriteArrayList<>();
    private final ReentrantLock lifecycleLock = new ReentrantLock();

    public ExecutionControl(Instant deadline) {
        this(deadline, 8, 4L * 1024 * 1024, 64);
    }

    public ExecutionControl(Instant deadline, int maxConcurrent,
                            long maxResultBytes, long maxCostUnits) {
        this.deadline = java.util.Objects.requireNonNull(deadline);
        if (maxConcurrent < 1 || maxResultBytes < 1 || maxCostUnits < 1) {
            throw new IllegalArgumentException("Execution budgets must be positive");
        }
        concurrentOperations = new Semaphore(maxConcurrent);
        remainingResultBytes = new AtomicLong(maxResultBytes);
        remainingCostUnits = new AtomicLong(maxCostUnits);
    }

    /**
     * The units are a configurable worst-case budget proxy, not a claim
     * about money billed by an external MCP provider.
     */
    public Permit reserveOperation(long estimatedCostUnits) {
        if (!isActive() || !concurrentOperations.tryAcquire()) {
            throw new IllegalStateException("Tool concurrency/deadline budget exhausted");
        }
        if (!debit(remainingCostUnits, estimatedCostUnits)) {
            concurrentOperations.release();
            throw new IllegalStateException("Tool cost-unit budget exhausted");
        }
        if (!isActive()) {
            concurrentOperations.release();
            throw new IllegalStateException("Tool execution cancelled");
        }
        return new Permit();
    }

    public boolean reserveResultBytes(long bytes) {
        return bytes >= 0 && debit(remainingResultBytes, bytes);
    }

    private static boolean debit(AtomicLong budget, long amount) {
        if (amount < 0) {
            return false;
        }
        while (true) {
            long remaining = budget.get();
            if (amount > remaining) {
                return false;
            }
            if (budget.compareAndSet(remaining, remaining - amount)) {
                return true;
            }
        }
    }

    public final class Permit implements AutoCloseable {
        private final AtomicBoolean released = new AtomicBoolean();
        @Override
        public void close() {
            if (released.compareAndSet(false, true)) {
                concurrentOperations.release();
            }
        }
    }

    public Instant deadline() { return deadline; }

    public boolean isActive() {
        return !cancelled.get() && Instant.now().isBefore(deadline);
    }

    /**
     * Serializes starting an external operation with cancellation.
     * A request cancelled first cannot subsequently start a new operation.
     * Uses ReentrantLock instead of synchronized to avoid virtual-thread pinning.
     */
    public <T> T startIfActive(java.util.function.Supplier<T> start) {
        lifecycleLock.lock();
        try {
            if (!isActive()) {
                throw new IllegalStateException("Tool execution cancelled or expired");
            }
            return start.get();
        } finally {
            lifecycleLock.unlock();
        }
    }

    public void onCancel(Runnable hook) {
        if (cancelled.get()) {
            runHook(hook);
            return;
        }
        hooks.add(hook);
        if (cancelled.get() && hooks.remove(hook)) {
            runHook(hook);
        }
    }

    public void cancel() {
        lifecycleLock.lock();
        try {
            if (!cancelled.compareAndSet(false, true)) {
                return;
            }
        } finally {
            lifecycleLock.unlock();
        }
        for (Runnable hook : hooks) {
            runHook(hook);
        }
        hooks.clear();
    }

    private static void runHook(Runnable hook) {
        try { hook.run(); }
        catch (RuntimeException ignored) {
            // Teardown must continue even when a cancellation hook fails.
        }
    }
}
