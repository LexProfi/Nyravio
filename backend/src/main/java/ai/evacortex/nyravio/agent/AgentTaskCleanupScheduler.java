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

import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantRepository;
import ai.evacortex.nyravio.tenant.TenantStatus;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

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
    private final TenantRepository tenants;
    private final TransactionTemplate transactions;

    AgentTaskCleanupScheduler(AgentTaskRepository taskRepository, TenantRepository tenants,
                              PlatformTransactionManager manager) {
        this.taskRepository = taskRepository;
        this.tenants = tenants;
        this.transactions = new TransactionTemplate(manager);
    }

    @Scheduled(fixedDelay = 86_400_000, initialDelay = 120_000)
    void purgeOldTasks() {
        Instant cutoff = Instant.now().minus(RETENTION_DAYS, ChronoUnit.DAYS);
        for (String tenantId : tenants.findIdsByStatus(TenantStatus.ACTIVE)) {
            TenantContext.set(tenantId);
            try {
                Integer deleted = transactions.execute(status -> taskRepository.deleteTerminalBefore(
                        List.of(TaskState.COMPLETED, TaskState.FAILED, TaskState.CANCELLED), cutoff));
                if (deleted != null && deleted > 0) {
                    log.info("Purged {} agent tasks older than {} days for tenant {}",
                            deleted, RETENTION_DAYS, tenantId);
                }
            } catch (Exception e) {
                log.warn("Agent task cleanup failed for tenant {}: {}", tenantId, e.getMessage());
            } finally {
                TenantContext.clear();
            }
        }
    }
}
