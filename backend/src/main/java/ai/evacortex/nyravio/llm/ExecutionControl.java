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
import java.util.concurrent.atomic.AtomicBoolean;

/** Cancellation and absolute deadline shared by all tools in one request. */
public final class ExecutionControl {
    private final Instant deadline;
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final CopyOnWriteArrayList<Runnable> hooks = new CopyOnWriteArrayList<>();

    public ExecutionControl(Instant deadline) {
        this.deadline = java.util.Objects.requireNonNull(deadline);
    }

    public boolean isActive() {
        return !cancelled.get() && Instant.now().isBefore(deadline);
    }

    /**
     * Serializes starting an external operation with cancellation.
     * A request cancelled first cannot subsequently start a new operation.
     */
    public synchronized <T> T startIfActive(java.util.function.Supplier<T> start) {
        if (!isActive()) {
            throw new IllegalStateException("Tool execution cancelled or expired");
        }
        return start.get();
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
        synchronized (this) {
            if (!cancelled.compareAndSet(false, true)) {
                return;
            }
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
