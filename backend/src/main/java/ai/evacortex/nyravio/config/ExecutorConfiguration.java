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

import jakarta.annotation.PreDestroy;
import java.lang.reflect.Method;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.interceptor.AsyncUncaughtExceptionHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.scheduling.annotation.AsyncConfigurer;

/**
 * Central executor configuration replacing static {@code ExecutorService}
 * instances with Spring-managed, virtual-thread-based executors.
 *
 * <p>Two executor tiers separate tenant-scoped from infrastructure operations:
 * <ul>
 *   <li><b>tenantTaskExecutor</b> — for tenant-scoped operations that
 *       require an active tenant context (title generation, embedding,
 *       enrichment, vector search, hybrid search). Submission without
 *       tenant context fails immediately.</li>
 *   <li><b>infrastructureTaskExecutor</b> — for operations where tenant
 *       context is optional (MCP protocol, Reactor persistence scheduling).
 *       Context is propagated when available.</li>
 * </ul>
 *
 * <p>Both executors use virtual threads (Java 21+) with a
 * {@link ContextPropagatingTaskDecorator} that captures tenant, MDC and
 * security context at submission time and installs/clears it on the
 * executing virtual thread.
 *
 * <p>A separate single-thread {@link ScheduledExecutorService} handles
 * deadline/watchdog scheduling (MCP response timeouts) on a daemon
 * platform thread.
 */
@Configuration
class ExecutorConfiguration implements AsyncConfigurer {

    private static final Logger log =
            LoggerFactory.getLogger(ExecutorConfiguration.class);

    @Bean("memoryIndexExecutor")
    public ThreadPoolTaskExecutor memoryIndexExecutor() {
        var executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("memory-index-");
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(64);
        executor.setTaskDecorator(new ContextPropagatingTaskDecorator(true));
        executor.setAwaitTerminationSeconds(5);
        return executor;
    }

    private ScheduledExecutorService deadlineSchedulerInstance;

    /**
     * Virtual-thread executor for tenant-scoped async operations.
     * Submission without an active {@code TenantContext} fails immediately.
     * Non-blocking admission rejects when 256 concurrent tasks are active.
     */
    @Bean("tenantTaskExecutor")
    public SimpleAsyncTaskExecutor tenantTaskExecutor() {
        SimpleAsyncTaskExecutor executor =
                new SimpleAsyncTaskExecutor("tenant-async-");
        executor.setVirtualThreads(true);
        executor.setConcurrencyLimit(256);
        executor.setRejectTasksWhenLimitReached(true);
        executor.setCancelRemainingTasksOnClose(true);
        executor.setTaskDecorator(
                new ContextPropagatingTaskDecorator(true));
        executor.setTaskTerminationTimeout(10_000L);
        return executor;
    }

    /**
     * Virtual-thread executor for infrastructure operations where
     * tenant context is optional. Context is propagated when available.
     * Non-blocking admission rejects when 128 concurrent tasks are active.
     */
    @Bean("infrastructureTaskExecutor")
    public SimpleAsyncTaskExecutor infrastructureTaskExecutor() {
        SimpleAsyncTaskExecutor executor =
                new SimpleAsyncTaskExecutor("infra-async-");
        executor.setVirtualThreads(true);
        executor.setConcurrencyLimit(128);
        executor.setRejectTasksWhenLimitReached(true);
        executor.setCancelRemainingTasksOnClose(true);
        executor.setTaskDecorator(
                new ContextPropagatingTaskDecorator(false));
        executor.setTaskTerminationTimeout(10_000L);
        return executor;
    }

    /**
     * Default {@code @Async} executor — tenant-scoped, since all current
     * {@code @Async} methods operate within tenant context.
     */
    @Bean("taskExecutor")
    @Override
    public Executor getAsyncExecutor() {
        return tenantTaskExecutor();
    }

    /**
     * Single-thread daemon scheduler for deadline monitoring (MCP
     * response watchdog). Platform thread — scheduled work is trivial
     * (future completion with timeout exception).
     */
    @Bean("deadlineScheduler")
    public ScheduledExecutorService deadlineScheduler() {
        var scheduler = new java.util.concurrent.ScheduledThreadPoolExecutor(1, r -> {
            Thread t = Thread.ofPlatform().daemon(true)
                    .name("deadline-scheduler").unstarted(r);
            return t;
        });
        scheduler.setRemoveOnCancelPolicy(true);
        deadlineSchedulerInstance = scheduler;
        return scheduler;
    }

    @PreDestroy
    void shutdownDeadlineScheduler() {
        if (deadlineSchedulerInstance == null) return;
        deadlineSchedulerInstance.shutdown();
        try {
            if (!deadlineSchedulerInstance
                    .awaitTermination(5, TimeUnit.SECONDS)) {
                deadlineSchedulerInstance.shutdownNow();
            }
        } catch (InterruptedException e) {
            deadlineSchedulerInstance.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public AsyncUncaughtExceptionHandler getAsyncUncaughtExceptionHandler() {
        return (Throwable ex, Method method, Object... params) ->
                log.error("Uncaught exception in @Async method {}.{}",
                        method.getDeclaringClass().getSimpleName(),
                        method.getName(), ex);
    }
}
