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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Recovers agent tasks left in non-terminal states after a server
 * restart. Runs once at startup (unconditional) and then periodically
 * to catch tasks that exceeded their wall-clock budget (time-guarded,
 * does not kill legitimately running tasks).
 *
 * <p>Also reclaims tasks with expired leases from other instances.
 */
@Component
class AgentTaskRecoveryScheduler {

    private static final Logger log =
            LoggerFactory.getLogger(AgentTaskRecoveryScheduler.class);

    private static final String STARTUP_REASON =
            "Server restarted while task was in-flight";
    private static final String PERIODIC_REASON =
            "Periodic recovery — task exceeded expected lifetime";
    private static final String EXPIRED_LEASE_REASON =
            "Execution lease expired — owner instance likely crashed";

    /** Extra grace period beyond maxWallClockSeconds before a task is stale. */
    private static final long STALE_GRACE_SECONDS = 60;
    private static final int MAX_EXPIRED_LEASE_BATCH = 100;

    private final AgentTaskService taskService;
    private final InstanceIdentity instanceIdentity;
    private final TenantRepository tenants;

    AgentTaskRecoveryScheduler(AgentTaskService taskService,
                               InstanceIdentity instanceIdentity,
                               TenantRepository tenants) {
        this.taskService = taskService;
        this.instanceIdentity = instanceIdentity;
        this.tenants = tenants;
    }

    @EventListener(ApplicationReadyEvent.class)
    void recoverOnStartup() {
        for (String tenantId : tenants.findIdsByStatus(TenantStatus.ACTIVE)) {
            TenantContext.set(tenantId);
            try {
                recoverCurrentTenantOnStartup();
            } finally {
                TenantContext.clear();
            }
        }
    }

    private void recoverCurrentTenantOnStartup() {
        try {
            int count = taskService.failOrphanedTasksForInstance(
                    instanceIdentity.getInstanceId(), STARTUP_REASON);
            if (count > 0) {
                log.info("Startup recovery: failed {} orphaned task(s)",
                        count);
            }
        } catch (Exception e) {
            log.warn("Startup task recovery failed: {}", e.getMessage());
        }
    }

    @Scheduled(fixedDelay = 300_000, initialDelay = 300_000)
    void periodicRecovery() {
        for (String tenantId : tenants.findIdsByStatus(TenantStatus.ACTIVE)) {
            TenantContext.set(tenantId);
            try {
                recoverCurrentTenantPeriodically();
            } finally {
                TenantContext.clear();
            }
        }
    }

    private void recoverCurrentTenantPeriodically() {
        try {
            int count = taskService.failStaleTasks(
                    PERIODIC_REASON, STALE_GRACE_SECONDS);
            if (count > 0) {
                log.info("Periodic recovery: failed {} stale task(s)",
                        count);
            }
        } catch (Exception e) {
            log.warn("Periodic task recovery failed: {}", e.getMessage());
        }

        recoverExpiredLeases();
    }

    private void recoverExpiredLeases() {
        try {
            var expired = taskService.findExpiredLeaseTasks(MAX_EXPIRED_LEASE_BATCH);
            int recovered = 0;
            for (var task : expired) {
                boolean reclaimed = taskService.reclaimExpiredLease(
                        task.getId(), instanceIdentity.getInstanceId(),
                        java.time.Instant.now().plusSeconds(60),
                        task.getGeneration());
                if (reclaimed) {
                    taskService.failTask(task, EXPIRED_LEASE_REASON);
                    recovered++;
                }
            }
            if (recovered > 0) {
                log.info("Expired lease recovery: failed {} task(s)", recovered);
            }
        } catch (AgentTaskCasFailedException e) {
            log.debug("Expired lease recovery CAS lost for task {}", e.getTaskId());
        } catch (Exception e) {
            log.warn("Expired lease recovery failed: {}", e.getMessage());
        }
    }
}
