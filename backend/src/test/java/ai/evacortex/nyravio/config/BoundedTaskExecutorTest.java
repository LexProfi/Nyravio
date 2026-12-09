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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/**
 * Verifies bounded admission, permit lifecycle, and shutdown behavior
 * of the non-blocking bounded executor.
 */
class BoundedTaskExecutorTest {

    @Test
    void rejectsWhenCapacityExhausted() throws Exception {
        BoundedTaskExecutor executor = createExecutor(2);

        CountDownLatch block = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(2);

        for (int i = 0; i < 2; i++) {
            executor.execute(() -> {
                started.countDown();
                awaitQuietly(block, 5);
            });
        }
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

        assertThatThrownBy(() -> executor.execute(() -> {}))
                .isInstanceOf(RejectedExecutionException.class)
                .hasMessageContaining("capacity exhausted");

        block.countDown();
        executor.close();
    }

    @Test
    void releasesPermitOnNormalCompletion() throws Exception {
        BoundedTaskExecutor executor = createExecutor(1);

        CountDownLatch done = new CountDownLatch(1);
        executor.execute(done::countDown);
        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();

        // Allow virtual thread cleanup
        awaitPermitAvailable(executor, 1, 2000);
        assertThat(executor.availablePermits()).isEqualTo(1);
        executor.close();
    }

    @Test
    void releasesPermitOnTaskException() throws Exception {
        BoundedTaskExecutor executor = createExecutor(1);

        CountDownLatch done = new CountDownLatch(1);
        executor.execute(() -> {
            try {
                throw new RuntimeException("intentional");
            } finally {
                done.countDown();
            }
        });
        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();

        awaitPermitAvailable(executor, 1, 2000);
        assertThat(executor.availablePermits()).isEqualTo(1);
        executor.close();
    }

    @Test
    void saturationReleasesPermitsAsTasksComplete() throws Exception {
        int capacity = 4;
        BoundedTaskExecutor executor = createExecutor(capacity);

        CountDownLatch allStarted = new CountDownLatch(capacity);
        CountDownLatch release = new CountDownLatch(1);

        for (int i = 0; i < capacity; i++) {
            executor.execute(() -> {
                allStarted.countDown();
                awaitQuietly(release, 5);
            });
        }
        assertThat(allStarted.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(executor.availablePermits()).isEqualTo(0);

        // Saturated — next submission rejected
        assertThatThrownBy(() -> executor.execute(() -> {}))
                .isInstanceOf(RejectedExecutionException.class);

        // Release all tasks
        release.countDown();
        awaitPermitAvailable(executor, capacity, 2000);
        assertThat(executor.availablePermits()).isEqualTo(capacity);

        // Now submission succeeds again
        CountDownLatch recovery = new CountDownLatch(1);
        executor.execute(recovery::countDown);
        assertThat(recovery.await(5, TimeUnit.SECONDS)).isTrue();
        executor.close();
    }

    @Test
    void shutdownRejectsNewSubmissions() {
        BoundedTaskExecutor executor = createExecutor(2);
        executor.setTaskTerminationTimeout(1_000L);
        executor.close();

        assertThatThrownBy(() -> executor.execute(() -> {}))
                .isInstanceOf(Exception.class);
    }

    @Test
    void shutdownInterruptsActiveTasks() throws Exception {
        BoundedTaskExecutor executor = createExecutor(2);
        executor.setTaskTerminationTimeout(5_000L);

        AtomicBoolean interrupted = new AtomicBoolean(false);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);

        executor.execute(() -> {
            started.countDown();
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException e) {
                interrupted.set(true);
            } finally {
                finished.countDown();
            }
        });

        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        executor.close();
        // close() interrupts and waits for thread termination; latch
        // guards against any residual scheduling race.
        assertThat(finished.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(interrupted.get()).isTrue();
    }

    @Test
    void cancelledFutureTaskReleasesPermitViaOuterRunnable() {
        // Verifies the pattern used by VectorSearchService/HybridSearchService:
        // permit released in outer Runnable even when FutureTask is cancelled
        // before its run() method executes.
        Semaphore permits = new Semaphore(1);
        assertThat(permits.tryAcquire()).isTrue();

        FutureTask<String> futureTask = new FutureTask<>(() -> "result");

        // Cancel before the outer Runnable executes
        futureTask.cancel(true);

        // Outer Runnable pattern — same as in services
        Runnable guarded = () -> {
            try {
                futureTask.run(); // no-op because already cancelled
            } finally {
                permits.release();
            }
        };

        guarded.run();

        assertThat(permits.availablePermits()).isEqualTo(1);
        assertThat(futureTask.isCancelled()).isTrue();
    }

    @Test
    void cancelledFutureTaskDuringExecutionReleasesPermit() throws Exception {
        Semaphore permits = new Semaphore(1);
        assertThat(permits.tryAcquire()).isTrue();

        CountDownLatch taskStarted = new CountDownLatch(1);
        CountDownLatch taskDone = new CountDownLatch(1);

        FutureTask<String> futureTask = new FutureTask<>(() -> {
            taskStarted.countDown();
            Thread.sleep(60_000); // will be interrupted
            return "never";
        });

        Thread runner = Thread.ofVirtual().start(() -> {
            try {
                futureTask.run();
            } finally {
                permits.release();
                taskDone.countDown();
            }
        });

        assertThat(taskStarted.await(5, TimeUnit.SECONDS)).isTrue();
        futureTask.cancel(true);
        assertThat(taskDone.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(permits.availablePermits()).isEqualTo(1);
    }

    // --- helpers ---

    private static BoundedTaskExecutor createExecutor(int capacity) {
        BoundedTaskExecutor executor = new BoundedTaskExecutor("test-", capacity);
        executor.setVirtualThreads(true);
        return executor;
    }

    private static void awaitQuietly(CountDownLatch latch, int seconds) {
        try {
            latch.await(seconds, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void awaitPermitAvailable(BoundedTaskExecutor executor,
                                              int expected, long maxWaitMs) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(maxWaitMs);
        while (executor.availablePermits() < expected
                && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
    }
}
