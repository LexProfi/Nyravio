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
package ai.evacortex.nyravio.agent;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Purges completed and failed agent tasks older than the retention period
 * to prevent unbounded table growth. Associated steps are cascade-deleted.
 */
@Component
class AgentTaskCleanupScheduler {

    private static final Logger log =
            LoggerFactory.getLogger(AgentTaskCleanupScheduler.class);

    private static final long RETENTION_DAYS = 30;

    private final AgentTaskRepository taskRepository;

    AgentTaskCleanupScheduler(AgentTaskRepository taskRepository) {
        this.taskRepository = taskRepository;
    }

    @Scheduled(fixedDelay = 86_400_000, initialDelay = 120_000)
    @Transactional
    void purgeOldTasks() {
        try {
            Instant cutoff = Instant.now().minus(RETENTION_DAYS, ChronoUnit.DAYS);
            int deleted = taskRepository.deleteTerminalBefore(
                    List.of(TaskState.COMPLETED, TaskState.FAILED,
                            TaskState.CANCELLED),
                    cutoff);
            if (deleted > 0) {
                log.info("Purged {} agent tasks older than {} days",
                        deleted, RETENTION_DAYS);
            }
        } catch (Exception e) {
            log.warn("Agent task cleanup failed: {}", e.getMessage());
        }
    }
}
