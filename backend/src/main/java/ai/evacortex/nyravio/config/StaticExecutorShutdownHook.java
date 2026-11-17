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
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Ensures orderly shutdown of static {@link ExecutorService} instances that
 * live outside the Spring bean lifecycle. Without this hook the JVM may hang
 * on shutdown while non-daemon threads owned by these executors are still
 * running.
 *
 * <p>Each class that owns a static executor exposes it through a package-private
 * or public accessor registered here.
 */
@Component
class StaticExecutorShutdownHook {

    private static final Logger log =
            LoggerFactory.getLogger(StaticExecutorShutdownHook.class);
    private static final int TIMEOUT_SECONDS = 10;

    @PreDestroy
    void shutdown() {
        List<ExecutorService> executors = List.of(
                ai.evacortex.nyravio.llm.ChatCompletionHandler.staticExecutor(),
                ai.evacortex.nyravio.corpus.VectorSearchService.staticExecutor(),
                ai.evacortex.nyravio.toolserver.McpClient.staticExecutor(),
                ai.evacortex.nyravio.toolserver.McpClient.transportStaticExecutor(),
                ai.evacortex.nyravio.toolserver.McpClient.transportStaticWatchdog(),
                ai.evacortex.nyravio.task.BackgroundTaskService.staticExecutor()
        );

        for (ExecutorService executor : executors) {
            executor.shutdown();
        }

        for (ExecutorService executor : executors) {
            try {
                if (!executor.awaitTermination(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    executor.shutdownNow();
                }
            } catch (InterruptedException e) {
                executor.shutdownNow();
                Thread.currentThread().interrupt();
                return;
            }
        }

        log.info("All static executors shut down");
    }
}
