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

import ai.evacortex.nyravio.memory.MemoryReference;
import java.time.Instant;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

/** Cancellation and absolute deadline shared by all tools in one request. */
public final class ExecutionControl {
    // Search anchors expire with the invocation. They never grant access on their own.
    private final java.util.Set<String> conversationHits = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private final java.util.Map<String, MemoryReference> memoryHits = new java.util.concurrent.ConcurrentHashMap<>();

    public String recordMemoryHit(MemoryReference hit) {
        String key = "mem:" + java.util.UUID.randomUUID();
        memoryHits.put(key, hit);
        return key;
    }

    public MemoryReference memoryHit(String key) {
        return isActive() ? memoryHits.get(key) : null;
    }

    public void recordConversationHit(String id) {
        conversationHits.add(id);
    }

    public boolean hasConversationHit(String id) {
        return conversationHits.contains(id);
    }

    public static <T> reactor.core.publisher.Flux<T> untilCancelled(
            reactor.core.publisher.Flux<T> source, reactor.core.publisher.Mono<Void> cancellation) {
        return reactor.core.publisher.Flux.defer(() -> {
            var failure = new java.util.concurrent.atomic.AtomicReference<Throwable>();
            var stop = cancellation.materialize().doOnNext(signal -> failure.set(signal.isOnError()
                    ? signal.getThrowable() : new java.util.concurrent.CancellationException("Execution cancelled")));
            // takeUntilOther subscribes to both publishers even if stop terminated synchronously.
            // Do not enter a deferred provider dispatch for an already cancelled execution.
            var guarded = reactor.core.publisher.Flux.defer(() ->
                    failure.get() == null ? source : reactor.core.publisher.Flux.<T>empty());
            return guarded.takeUntilOther(stop).concatWith(reactor.core.publisher.Flux.defer(() ->
                    failure.get() == null ? reactor.core.publisher.Flux.empty()
                            : reactor.core.publisher.Flux.error(failure.get())));
        });
    }

    /** Live cancellation notifications; no execution history or replay buffer is retained. */
    public static final class Cancellations {
        private record Key(String tenant, String owner, String id) {}
        private final reactor.core.publisher.Sinks.Many<Key> events =
                reactor.core.publisher.Sinks.many().multicast().directBestEffort();
        private final ReentrantLock emissionLock = new ReentrantLock();

        public reactor.core.publisher.Mono<Void> watch(String tenant, String owner, String id,
                java.util.function.BooleanSupplier active, java.time.Duration checkInterval) {
            Key key = new Key(java.util.Objects.requireNonNull(tenant),
                    java.util.Objects.requireNonNull(owner), java.util.Objects.requireNonNull(id));
            var snapshot = ai.evacortex.nyravio.common.AsyncContextSnapshot.captureRequiringTenant();
            // Subscribe to notifications before reading durable state, closing the admission race.
            return reactor.core.publisher.Flux.merge(
                    // Notifications must leave the publisher's afterCommit transaction before cleanup.
                    // Schedule only an actual notification. An asynchronous queue drain at subscription
                    // can race the synchronous durable check in merge.
                    events.asFlux().filter(key::equals).next()
                            .publishOn(reactor.core.scheduler.Schedulers.boundedElastic()),
                    reactor.core.publisher.Mono.fromCallable(snapshot.wrap(() -> active.getAsBoolean()))
                            .filter(value -> !value).map(ignored -> key),
                    reactor.core.publisher.Flux.interval(checkInterval)
                            .onBackpressureDrop()
                            .concatMap(ignored -> reactor.core.publisher.Mono.fromCallable(
                                    snapshot.wrap(() -> active.getAsBoolean()))
                                    .subscribeOn(reactor.core.scheduler.Schedulers.boundedElastic()), 1)
                            .filter(value -> !value).map(ignored -> key))
                    .next()
                    .flatMap(ignored -> reactor.core.publisher.Mono.create(sink ->
                            snapshot.wrap(() -> sink.error(new java.util.concurrent.CancellationException(
                                    "Execution cancelled"))).run()));
        }

        public void afterCommit(String tenant, String owner, String id) {
            Runnable notify = () -> {
                emissionLock.lock();
                try { events.tryEmitNext(new Key(tenant, owner, id)); }
                finally { emissionLock.unlock(); }
            };
            if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
                org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                        new org.springframework.transaction.support.TransactionSynchronization() {
                            @Override public void afterCommit() { notify.run(); }
                        });
            } else notify.run();
        }
    }
    private final Instant deadline;
    private final Semaphore concurrentOperations;
    private final AtomicLong remainingCostUnits;
    private final AtomicLong remainingResultBytes;
    private final long operationSeconds;
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final CopyOnWriteArrayList<Runnable> hooks = new CopyOnWriteArrayList<>();
    private final ReentrantLock lifecycleLock = new ReentrantLock();

    public ExecutionControl(Instant deadline) {
        this(deadline, 8, 4L * 1024 * 1024, 64);
    }

    public ExecutionControl(Instant deadline, int maxConcurrent,
                            long maxResultBytes, long maxCostUnits) {
        this(deadline, maxConcurrent, maxResultBytes, maxCostUnits, 0);
    }

    ExecutionControl(Instant deadline, int maxConcurrent, long maxResultBytes,
                     long maxCostUnits, long operationSeconds) {
        this.operationSeconds = operationSeconds;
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

    /** Start the operation clock after any human review, independently of the overall deadline. */
    public <T> java.util.concurrent.CompletableFuture<T> boundOperation(
            java.util.concurrent.CompletableFuture<T> operation) {
        return operationSeconds > 0
                ? operation.copy().orTimeout(operationSeconds, java.util.concurrent.TimeUnit.SECONDS)
                : operation;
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
        AtomicBoolean invoked = new AtomicBoolean();
        Runnable once = () -> {
            if (invoked.compareAndSet(false, true)) runHook(hook);
        };
        if (cancelled.get()) {
            once.run();
            return;
        }
        hooks.add(once);
        if (cancelled.get() && hooks.remove(once)) {
            once.run();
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
