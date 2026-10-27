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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Recovers agent tasks left in non-terminal states after a server
 * restart. Runs once at startup and then periodically to catch
 * tasks orphaned by mid-flight crashes.
 */
@Component
class AgentTaskRecoveryScheduler {

    private static final Logger log =
            LoggerFactory.getLogger(AgentTaskRecoveryScheduler.class);

    private static final String STARTUP_REASON =
            "Server restarted while task was in-flight";

    private final AgentTaskService taskService;

    AgentTaskRecoveryScheduler(AgentTaskService taskService) {
        this.taskService = taskService;
    }

    @EventListener(ApplicationReadyEvent.class)
    void recoverOnStartup() {
        recover(STARTUP_REASON);
    }

    @Scheduled(fixedDelay = 300_000, initialDelay = 300_000)
    void periodicRecovery() {
        recover("Periodic recovery — task exceeded expected lifetime");
    }

    private void recover(String reason) {
        try {
            int count = taskService.failOrphanedTasks(reason);
            if (count > 0) {
                log.info("Agent task recovery: failed {} orphaned task(s)",
                        count);
            }
        } catch (Exception e) {
            log.warn("Agent task recovery failed: {}", e.getMessage());
        }
    }
}
