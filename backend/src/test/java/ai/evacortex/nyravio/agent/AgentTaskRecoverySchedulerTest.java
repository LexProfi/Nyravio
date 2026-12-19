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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import ai.evacortex.nyravio.tenant.TenantRepository;
import ai.evacortex.nyravio.tenant.TenantStatus;
import ai.evacortex.nyravio.tenant.TenantContext;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.ArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AgentTaskRecoverySchedulerTest {

    @Mock private AgentTaskService taskService;
    @Mock private InstanceIdentity instanceIdentity;
    @Mock private TenantRepository tenants;

    private AgentTaskRecoveryScheduler scheduler;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.lenient().when(instanceIdentity.getInstanceId())
                .thenReturn("test-instance-1");
        when(tenants.findIdsByStatus(TenantStatus.ACTIVE)).thenReturn(List.of("tenant"));
        scheduler = new AgentTaskRecoveryScheduler(taskService, instanceIdentity, tenants);
    }

    @Test
    void recoverOnStartupUsesInstanceScopedRecovery() {
        when(taskService.failOrphanedTasksForInstance(
                eq("test-instance-1"),
                eq("Server restarted while task was in-flight")))
                .thenReturn(2);

        scheduler.recoverOnStartup();

        verify(taskService).failOrphanedTasksForInstance(
                "test-instance-1",
                "Server restarted while task was in-flight");
    }

    @Test
    void startupRecoveryRunsWithinEachTenantContext() {
        when(tenants.findIdsByStatus(TenantStatus.ACTIVE)).thenReturn(List.of("a", "b"));
        List<String> observed = new ArrayList<>();
        when(taskService.failOrphanedTasksForInstance(anyString(), anyString()))
                .thenAnswer(invocation -> {
                    observed.add(TenantContext.require());
                    return 0;
                });

        scheduler.recoverOnStartup();

        assertEquals(List.of("a", "b"), observed);
        assertThrows(IllegalStateException.class, TenantContext::require);
    }

    @Test
    void periodicRecoveryUsesTimeGuardedFailStaleTasks() {
        when(taskService.failStaleTasks(anyString(), anyLong()))
                .thenReturn(0);
        when(taskService.findExpiredLeaseTasks(anyInt()))
                .thenReturn(List.of());

        scheduler.periodicRecovery();

        verify(taskService).failStaleTasks(
                eq("Periodic recovery — task exceeded expected lifetime"),
                eq(60L));
    }

    @Test
    void recoverOnStartupHandlesException() {
        when(taskService.failOrphanedTasksForInstance(
                eq("test-instance-1"),
                eq("Server restarted while task was in-flight")))
                .thenThrow(new RuntimeException("DB unavailable"));

        // Should not propagate
        scheduler.recoverOnStartup();

        verify(taskService).failOrphanedTasksForInstance(
                "test-instance-1",
                "Server restarted while task was in-flight");
    }

    @Test
    void periodicRecoveryHandlesException() {
        when(taskService.failStaleTasks(anyString(), anyLong()))
                .thenThrow(new RuntimeException("DB unavailable"));

        // Should not propagate
        scheduler.periodicRecovery();

        verify(taskService).failStaleTasks(anyString(), anyLong());
    }
}

