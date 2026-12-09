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
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.core.task.TaskRejectedException;

/**
 * Verifies bounded admission across all dispatch paths (execute, submit),
 * shutdown behavior, and the semaphore permit pattern used by search services.
 *
 * <p>Uses the same {@link SimpleAsyncTaskExecutor} configuration as
 * {@link ExecutorConfiguration} — built-in concurrency throttle with
 * non-blocking rejection covers execute(), submit(Runnable), and
 * submit(Callable) uniformly.
 */
class BoundedTaskExecutorTest {

    @Test
    void executeRejectsWhenConcurrencyLimitReached() throws Exception {
        SimpleAsyncTaskExecutor executor = createExecutor(2);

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
                .isInstanceOf(TaskRejectedException.class);

        block.countDown();
        executor.close();
    }

    @Test
    void submitRunnableRejectsWhenConcurrencyLimitReached() throws Exception {
        SimpleAsyncTaskExecutor executor = createExecutor(2);

        CountDownLatch block = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(2);

        for (int i = 0; i < 2; i++) {
            executor.submit((Runnable) () -> {
                started.countDown();
                awaitQuietly(block, 5);
            });
        }
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

        assertThatThrownBy(() -> executor.submit((Runnable) () -> {}))
                .isInstanceOf(TaskRejectedException.class);

        block.countDown();
        executor.close();
    }

    @Test
    void submitCallableRejectsWhenConcurrencyLimitReached() throws Exception {
        SimpleAsyncTaskExecutor executor = createExecutor(2);

        CountDownLatch block = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(2);

        for (int i = 0; i < 2; i++) {
            executor.submit(() -> {
                started.countDown();
                awaitQuietly(block, 5);
                return null;
            });
        }
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

        assertThatThrownBy(() -> executor.submit(() -> "rejected"))
                .isInstanceOf(TaskRejectedException.class);

        block.countDown();
        executor.close();
    }

    @Test
    void saturationRecoveryAfterTaskCompletion() throws Exception {
        int capacity = 4;
        SimpleAsyncTaskExecutor executor = createExecutor(capacity);

        CountDownLatch allStarted = new CountDownLatch(capacity);
        CountDownLatch release = new CountDownLatch(1);

        for (int i = 0; i < capacity; i++) {
            executor.execute(() -> {
                allStarted.countDown();
                awaitQuietly(release, 5);
            });
        }
        assertThat(allStarted.await(5, TimeUnit.SECONDS)).isTrue();

        // Saturated — next submission rejected via execute and submit
        assertThatThrownBy(() -> executor.execute(() -> {}))
                .isInstanceOf(TaskRejectedException.class);
        assertThatThrownBy(() -> executor.submit((Runnable) () -> {}))
                .isInstanceOf(TaskRejectedException.class);

        // Release all tasks
        release.countDown();

        // Wait for concurrency slots to free up
        awaitConcurrencyAvailable(executor, capacity, 2000);

        // Now submission succeeds again
        CountDownLatch recovery = new CountDownLatch(1);
        executor.execute(recovery::countDown);
        assertThat(recovery.await(5, TimeUnit.SECONDS)).isTrue();
        executor.close();
    }

    @Test
    void shutdownRejectsNewSubmissions() {
        SimpleAsyncTaskExecutor executor = createExecutor(2);
        executor.close();

        assertThatThrownBy(() -> executor.execute(() -> {}))
                .isInstanceOf(Exception.class);
        assertThatThrownBy(() -> executor.submit((Runnable) () -> {}))
                .isInstanceOf(Exception.class);
    }

    @Test
    void shutdownInterruptsActiveTasks() throws Exception {
        SimpleAsyncTaskExecutor executor = createExecutor(2);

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
        // close() with cancelRemainingTasksOnClose interrupts immediately,
        // then waits for termination; latch guards residual scheduling race.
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

        Thread.ofVirtual().start(() -> {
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

    private static SimpleAsyncTaskExecutor createExecutor(int concurrencyLimit) {
        SimpleAsyncTaskExecutor executor =
                new SimpleAsyncTaskExecutor("test-");
        executor.setVirtualThreads(true);
        executor.setConcurrencyLimit(concurrencyLimit);
        executor.setRejectTasksWhenLimitReached(true);
        executor.setCancelRemainingTasksOnClose(true);
        executor.setTaskTerminationTimeout(5_000L);
        return executor;
    }

    private static void awaitQuietly(CountDownLatch latch, int seconds) {
        try {
            latch.await(seconds, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void awaitConcurrencyAvailable(
            SimpleAsyncTaskExecutor executor, int expectedFree,
            long maxWaitMs) throws Exception {
        // The concurrency limit is tracked internally by the throttle;
        // we poll by attempting a probe submit until it succeeds.
        long deadline = System.nanoTime()
                + TimeUnit.MILLISECONDS.toNanos(maxWaitMs);
        while (System.nanoTime() < deadline) {
            try {
                CountDownLatch probe = new CountDownLatch(1);
                executor.execute(probe::countDown);
                probe.await(1, TimeUnit.SECONDS);
                return; // slot available
            } catch (TaskRejectedException e) {
                Thread.sleep(10);
            }
        }
        throw new AssertionError(
                "Concurrency did not free up within " + maxWaitMs + "ms");
    }
}
