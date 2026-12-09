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
package ai.evacortex.nyravio.config;

import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import org.springframework.core.task.SimpleAsyncTaskExecutor;

/**
 * Virtual-thread executor with non-blocking bounded admission.
 *
 * <p>Uses {@link Semaphore#tryAcquire()} to reject submissions immediately
 * when capacity is exhausted, instead of blocking. This prevents deadlock
 * on nested dispatch — a task running on this executor can submit child
 * tasks without risk of blocking on its own capacity limit.
 *
 * <p>Permit is released in an outer {@link Runnable} wrapping the actual
 * task, so the permit is freed even if the thread is interrupted or the
 * task throws. Shutdown behavior is inherited from
 * {@link SimpleAsyncTaskExecutor}: after {@link #close()}, active threads
 * are interrupted and new submissions are rejected.
 */
class BoundedTaskExecutor extends SimpleAsyncTaskExecutor {

    private final Semaphore permits;
    private final int maxConcurrency;

    BoundedTaskExecutor(String prefix, int maxConcurrency) {
        super(prefix);
        this.maxConcurrency = maxConcurrency;
        this.permits = new Semaphore(maxConcurrency);
        // Interrupt active tasks immediately on close(), then wait for
        // termination — prevents the default behavior of waiting first
        // and interrupting only after the timeout expires.
        setCancelRemainingTasksOnClose(true);
    }

    @Override
    public void execute(Runnable task) {
        if (!permits.tryAcquire()) {
            throw new RejectedExecutionException(
                    "Executor capacity exhausted (" + maxConcurrency + " max)");
        }
        try {
            super.execute(() -> {
                try {
                    task.run();
                } finally {
                    permits.release();
                }
            });
        } catch (Exception e) {
            permits.release();
            throw e;
        }
    }

    /** Returns the number of permits currently available (testing/monitoring). */
    int availablePermits() {
        return permits.availablePermits();
    }

    /** Returns the configured maximum concurrency. */
    int maxConcurrency() {
        return maxConcurrency;
    }
}
