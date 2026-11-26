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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.event.EventPublisher;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AgentTaskServiceTest {

    private static final String TENANT = "tenant-1";
    private static final String OWNER = "user-1";
    private static final String THREAD = "thread-1";
    private static final String MSG = "msg-1";
    private static final String MODEL = "gpt-4o";

    @Mock private AgentTaskRepository taskRepository;
    @Mock private AgentTaskStepRepository stepRepository;
    @Mock private AgentTaskTranscriptRepository transcriptRepository;
    @Mock private AuditService auditService;
    @Mock private EventPublisher eventPublisher;

    private AgentTaskService service;

    @BeforeEach
    void setUp() {
        service = new AgentTaskService(taskRepository, stepRepository,
                transcriptRepository, auditService, eventPublisher);
    }

    // ---- createTask ----

    @Test
    void createTaskPersistsAndAudits() {
        when(taskRepository.save(any(AgentTask.class))).thenAnswer(inv -> inv.getArgument(0));

        AgentTask result = service.createTask(TENANT, OWNER, THREAD, MSG, MODEL,
                TaskExecutionMode.INLINE, 25, 300L, 50);

        assertThat(result.getTenantId()).isEqualTo(TENANT);
        assertThat(result.getOwnerId()).isEqualTo(OWNER);
        assertThat(result.getState()).isEqualTo(TaskState.QUEUED);

        verify(taskRepository).save(any(AgentTask.class));

        ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditService).record(captor.capture());
        AuditEntry audit = captor.getValue();
        assertThat(audit.getAction()).isEqualTo(AuditAction.AGENT_TASK_CREATED);
        assertThat(audit.getResourceType()).isEqualTo(AuditResourceType.AGENT_TASK);
        assertThat(audit.getResourceId()).isEqualTo(result.getId());
    }

    // ---- startTask ----

    @Test
    void startTaskClaimsOwnershipAndSetsRunning() {
        AgentTask task = newTask();
        when(taskRepository.claimOwnership(eq(task.getId()), eq("instance-1"),
                any(Instant.class), any(Instant.class), eq(0)))
                .thenReturn(1);

        AgentTask result = service.startTask(task, "instance-1",
                Instant.now().plusSeconds(120));

        assertThat(result.getState()).isEqualTo(TaskState.RUNNING);
        assertThat(result.getStartedAt()).isNotNull();
        assertThat(result.getOwnerInstanceId()).isEqualTo("instance-1");
        assertThat(result.getLeaseExpiresAt()).isNotNull();
        verify(taskRepository).claimOwnership(eq(task.getId()), eq("instance-1"),
                any(Instant.class), any(Instant.class), eq(0));
    }

    @Test
    void startTaskThrowsOnCasFailure() {
        AgentTask task = newTask();
        when(taskRepository.claimOwnership(eq(task.getId()), eq("instance-1"),
                any(Instant.class), any(Instant.class), eq(0)))
                .thenReturn(0);

        assertThatThrownBy(() -> service.startTask(task, "instance-1",
                Instant.now().plusSeconds(120)))
                .isInstanceOf(AgentTaskCasFailedException.class)
                .hasMessageContaining("startTask CAS failed");
    }

    // ---- completeTask ----

    @Test
    void completeTaskSetsCompletedAndAudits() {
        AgentTask task = newTask();
        task.setState(TaskState.RUNNING);
        task.setIterationCount(5);
        task.setTotalToolCalls(12);
        when(taskRepository.completeOrFail(eq(task.getId()), eq(TaskState.RUNNING),
                eq(TaskState.COMPLETED), any(Instant.class), eq(0))).thenReturn(1);

        AgentTask result = service.completeTask(task);

        assertThat(result.getState()).isEqualTo(TaskState.COMPLETED);
        assertThat(result.getCompletedAt()).isNotNull();

        ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditService).record(captor.capture());
        AuditEntry audit = captor.getValue();
        assertThat(audit.getAction()).isEqualTo(AuditAction.AGENT_TASK_COMPLETED);
        assertThat(audit.getDetails()).contains("\"iterations\":5");
        assertThat(audit.getDetails()).contains("\"tool_calls\":12");
    }

    @Test
    void completeTaskThrowsOnCasFailure() {
        AgentTask task = newTask();
        task.setState(TaskState.RUNNING);
        when(taskRepository.completeOrFail(eq(task.getId()), eq(TaskState.RUNNING),
                eq(TaskState.COMPLETED), any(Instant.class), eq(0))).thenReturn(0);

        assertThatThrownBy(() -> service.completeTask(task))
                .isInstanceOf(AgentTaskCasFailedException.class)
                .hasMessageContaining("completeTask CAS failed");
    }

    // ---- completeTaskById / failTaskById ----

    @Test
    void completeTaskByIdReturnsFalseWhenAlreadyTerminal() {
        AgentTask task = newTask();
        task.setState(TaskState.RUNNING);
        when(taskRepository.findById(task.getId())).thenReturn(Optional.of(task));
        when(taskRepository.completeOrFail(eq(task.getId()), eq(TaskState.RUNNING),
                eq(TaskState.COMPLETED), any(Instant.class), eq(0))).thenReturn(0);
        // On re-read, task is now terminal (concurrent cancel won the race)
        AgentTask cancelled = newTask();
        cancelled.setState(TaskState.CANCELLED);
        when(taskRepository.findById(task.getId()))
                .thenReturn(Optional.of(task))       // first read
                .thenReturn(Optional.of(cancelled));  // re-read after CAS fail

        boolean result = service.completeTaskById(task.getId());
        assertThat(result).isFalse();
    }

    @Test
    void completeTaskByIdThrowsOnActiveCasFail() {
        AgentTask task = newTask();
        task.setState(TaskState.RUNNING);
        AgentTask stillRunning = newTask();
        stillRunning.setState(TaskState.RUNNING);
        when(taskRepository.findById(task.getId()))
                .thenReturn(Optional.of(task))
                .thenReturn(Optional.of(stillRunning));
        when(taskRepository.completeOrFail(eq(task.getId()), eq(TaskState.RUNNING),
                eq(TaskState.COMPLETED), any(Instant.class), eq(0))).thenReturn(0);

        assertThatThrownBy(() -> service.completeTaskById(task.getId()))
                .isInstanceOf(AgentTaskCasFailedException.class)
                .hasMessageContaining("generation mismatch");
    }

    @Test
    void failTaskByIdReturnsFalseWhenAlreadyTerminal() {
        AgentTask task = newTask();
        task.setState(TaskState.RUNNING);
        AgentTask completed = newTask();
        completed.setState(TaskState.COMPLETED);
        when(taskRepository.findById(task.getId()))
                .thenReturn(Optional.of(task))
                .thenReturn(Optional.of(completed));
        when(taskRepository.failWithError(eq(task.getId()), eq(TaskState.RUNNING),
                eq("timeout"), any(Instant.class), eq(0))).thenReturn(0);

        boolean result = service.failTaskById(task.getId(), "timeout");
        assertThat(result).isFalse();
    }

    @Test
    void failTaskByIdThrowsOnActiveCasFail() {
        AgentTask task = newTask();
        task.setState(TaskState.RUNNING);
        AgentTask stillRunning = newTask();
        stillRunning.setState(TaskState.RUNNING);
        when(taskRepository.findById(task.getId()))
                .thenReturn(Optional.of(task))
                .thenReturn(Optional.of(stillRunning));
        when(taskRepository.failWithError(eq(task.getId()), eq(TaskState.RUNNING),
                eq("timeout"), any(Instant.class), eq(0))).thenReturn(0);

        assertThatThrownBy(() -> service.failTaskById(task.getId(), "timeout"))
                .isInstanceOf(AgentTaskCasFailedException.class)
                .hasMessageContaining("generation mismatch");
    }

    // ---- failTask ----

    @Test
    void failTaskSetsErrorAndAudits() {
        AgentTask task = newTask();
        task.setState(TaskState.RUNNING);
        when(taskRepository.failWithError(eq(task.getId()), eq(TaskState.RUNNING),
                eq("Provider timeout"), any(Instant.class), eq(0))).thenReturn(1);

        AgentTask result = service.failTask(task, "Provider timeout");

        assertThat(result.getState()).isEqualTo(TaskState.FAILED);
        assertThat(result.getErrorDetail()).isEqualTo("Provider timeout");
        assertThat(result.getCompletedAt()).isNotNull();

        ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditService).record(captor.capture());
        assertThat(captor.getValue().getAction()).isEqualTo(AuditAction.AGENT_TASK_FAILED);
    }

    @Test
    void failTaskThrowsOnCasFailure() {
        AgentTask task = newTask();
        task.setState(TaskState.RUNNING);
        when(taskRepository.failWithError(eq(task.getId()), eq(TaskState.RUNNING),
                eq("Provider timeout"), any(Instant.class), eq(0))).thenReturn(0);

        assertThatThrownBy(() -> service.failTask(task, "Provider timeout"))
                .isInstanceOf(AgentTaskCasFailedException.class)
                .hasMessageContaining("failTask CAS failed");
    }

    // ---- cancelTask ----

    @Test
    @SuppressWarnings("unchecked")
    void cancelTaskSetsReasonAndAudits() {
        AgentTask task = newTask();
        task.setState(TaskState.RUNNING);
        when(taskRepository.cancelFromActive(eq(task.getId()), any(Collection.class),
                eq("User requested"), any(Instant.class), eq(0))).thenReturn(1);

        AgentTask result = service.cancelTask(task, "User requested");

        assertThat(result.getState()).isEqualTo(TaskState.RUNNING);
        // CAS-based cancel: the method does NOT mutate the in-memory object;
        // the DB row was updated by cancelFromActive.
        ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditService).record(captor.capture());
        assertThat(captor.getValue().getAction()).isEqualTo(AuditAction.AGENT_TASK_CANCELLED);
    }

    @Test
    @SuppressWarnings("unchecked")
    void cancelTaskThrowsOnCasFailure() {
        AgentTask task = newTask();
        task.setState(TaskState.RUNNING);
        when(taskRepository.cancelFromActive(eq(task.getId()), any(Collection.class),
                eq("User requested"), any(Instant.class), eq(0))).thenReturn(0);

        assertThatThrownBy(() -> service.cancelTask(task, "User requested"))
                .isInstanceOf(AgentTaskCasFailedException.class)
                .hasMessageContaining("cancelTask CAS failed");
    }

    // ---- tryCancelTask ----

    @Test
    @SuppressWarnings("unchecked")
    void tryCancelTaskSucceedsForActiveTask() {
        AgentTask task = newTask();
        task.setState(TaskState.RUNNING);
        when(taskRepository.findByIdAndTenantIdAndOwnerId(task.getId(), TENANT, OWNER))
                .thenReturn(Optional.of(task));
        when(taskRepository.cancelFromActive(eq(task.getId()), any(Collection.class),
                anyString(), any(Instant.class), eq(0))).thenReturn(1);

        boolean result = service.tryCancelTask(task.getId(), TENANT, OWNER, "Cancelled");

        assertThat(result).isTrue();
        verify(auditService).record(any(AuditEntry.class));
    }

    @Test
    void tryCancelTaskReturnsFalseForTerminalTask() {
        AgentTask task = newTask();
        task.setState(TaskState.COMPLETED);
        when(taskRepository.findByIdAndTenantIdAndOwnerId(task.getId(), TENANT, OWNER))
                .thenReturn(Optional.of(task));

        boolean result = service.tryCancelTask(task.getId(), TENANT, OWNER, "Cancelled");

        assertThat(result).isFalse();
        verify(auditService, never()).record(any(AuditEntry.class));
    }

    @Test
    void tryCancelTaskThrowsWhenNotFound() {
        when(taskRepository.findByIdAndTenantIdAndOwnerId("bad-id", TENANT, OWNER))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.tryCancelTask("bad-id", TENANT, OWNER, "Cancel"))
                .isInstanceOf(AgentTaskNotFoundException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void tryCancelTaskReturnsFalseOnRaceCondition() {
        AgentTask task = newTask();
        task.setState(TaskState.RUNNING);
        when(taskRepository.findByIdAndTenantIdAndOwnerId(task.getId(), TENANT, OWNER))
                .thenReturn(Optional.of(task));
        when(taskRepository.cancelFromActive(eq(task.getId()), any(Collection.class),
                anyString(), any(Instant.class), eq(0))).thenReturn(0);

        boolean result = service.tryCancelTask(task.getId(), TENANT, OWNER, "Cancelled");

        assertThat(result).isFalse();
        verify(auditService, never()).record(any(AuditEntry.class));
    }

    // ---- transitionState ----

    @Test
    void transitionStateReturnsTrueOnSuccess() {
        when(taskRepository.transitionState(eq("task-1"), eq(TaskState.QUEUED),
                eq(TaskState.RUNNING), any(Instant.class), eq(0)))
                .thenReturn(1);

        assertThat(service.transitionState("task-1", TaskState.QUEUED, TaskState.RUNNING, 0))
                .isTrue();
    }

    @Test
    void transitionStateRejectsTerminalExpectedState() {
        assertThatThrownBy(() ->
                service.transitionState("task-1", TaskState.COMPLETED, TaskState.RUNNING, 0))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("terminal state");
    }

    @Test
    void transitionStateReturnsFalseOnMismatch() {
        when(taskRepository.transitionState(eq("task-1"), eq(TaskState.QUEUED),
                eq(TaskState.RUNNING), any(Instant.class), eq(0)))
                .thenReturn(0);

        assertThat(service.transitionState("task-1", TaskState.QUEUED, TaskState.RUNNING, 0))
                .isFalse();
    }

    // ---- Counter updates ----

    @Test
    void incrementIterationCount() {
        AgentTask task = newTask();

        service.incrementIterationCount(task);

        verify(taskRepository).incrementIterationCount(task.getId());
    }

    @Test
    void incrementToolCalls() {
        AgentTask task = newTask();

        service.incrementToolCalls(task, 3);

        verify(taskRepository).incrementToolCalls(task.getId(), 3);
    }

    // ---- Step recording ----

    @Test
    void recordStepPersistsAndAudits() {
        AgentTaskStep step = new AgentTaskStep("task-1", TENANT, 1,
                TaskStepType.TOOL_CALL, TaskStepStatus.STARTED);
        when(stepRepository.save(any(AgentTaskStep.class))).thenAnswer(inv -> inv.getArgument(0));

        AgentTaskStep result = service.recordStep(step);

        assertThat(result.getId()).isNotNull();
        verify(stepRepository).save(step);

        ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditService).record(captor.capture());
        AuditEntry audit = captor.getValue();
        assertThat(audit.getAction()).isEqualTo(AuditAction.AGENT_TASK_STEP_EXECUTED);
        assertThat(audit.getResourceId()).isEqualTo("task-1");
    }

    // ---- Queries ----

    @Test
    void getTaskReturnsWhenFound() {
        AgentTask task = newTask();
        when(taskRepository.findByIdAndTenantId(task.getId(), TENANT))
                .thenReturn(Optional.of(task));

        AgentTask result = service.getTask(task.getId(), TENANT);
        assertThat(result).isSameAs(task);
    }

    @Test
    void getTaskThrowsWhenNotFound() {
        when(taskRepository.findByIdAndTenantId("bad-id", TENANT))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getTask("bad-id", TENANT))
                .isInstanceOf(AgentTaskNotFoundException.class)
                .hasMessageContaining("bad-id");
    }

    @Test
    void getTaskForOwnerReturnsWhenFound() {
        AgentTask task = newTask();
        when(taskRepository.findByIdAndTenantIdAndOwnerId(task.getId(), TENANT, OWNER))
                .thenReturn(Optional.of(task));

        AgentTask result = service.getTaskForOwner(task.getId(), TENANT, OWNER);
        assertThat(result).isSameAs(task);
    }

    @Test
    void getTaskForOwnerThrowsWhenNotFound() {
        when(taskRepository.findByIdAndTenantIdAndOwnerId("bad-id", TENANT, OWNER))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getTaskForOwner("bad-id", TENANT, OWNER))
                .isInstanceOf(AgentTaskNotFoundException.class);
    }

    @Test
    void getTasksByThreadDelegates() {
        AgentTask task = newTask();
        when(taskRepository.findByThreadIdAndTenantIdOrderByCreatedAtDesc(
                eq(THREAD), eq(TENANT), any(Pageable.class)))
                .thenReturn(List.of(task));

        List<AgentTask> result = service.getTasksByThread(THREAD, TENANT);
        assertThat(result).containsExactly(task);
    }

    @Test
    void getActiveTasksDelegates() {
        AgentTask task = newTask();
        when(taskRepository.findByTenantIdAndOwnerIdAndStateInOrderByCreatedAtDesc(
                eq(TENANT), eq(OWNER), any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(new ArrayList<>(List.of(task))));

        Page<AgentTask> result = service.getActiveTasks(
                TENANT, OWNER, Pageable.ofSize(50));
        assertThat(result.getContent()).containsExactly(task);
    }

    @Test
    void getStepsDelegates() {
        AgentTaskStep step = new AgentTaskStep("task-1", TENANT, 1,
                TaskStepType.CONTENT, TaskStepStatus.COMPLETED);
        when(stepRepository.findByTaskIdAndTenantIdOrderByStepNumberAsc(
                eq("task-1"), eq(TENANT), any(Pageable.class)))
                .thenReturn(List.of(step));

        List<AgentTaskStep> result = service.getSteps("task-1", TENANT);
        assertThat(result).containsExactly(step);
    }

    // ---- Token usage ----

    @Test
    void addTokenUsageAccumulatesValues() {
        AgentTask task = newTask();

        service.addTokenUsage(task, 100, 50);
        verify(taskRepository).addTokenUsage(task.getId(), 100, 50);

        service.addTokenUsage(task, 200, 80);
        verify(taskRepository).addTokenUsage(task.getId(), 200, 80);
    }

    // ---- Recovery ----

    @Test
    void failOrphanedTasksTransitionsAndAudits() {
        AgentTask running = newTask();
        running.setState(TaskState.RUNNING);
        AgentTask queued = newTask();
        queued.setState(TaskState.QUEUED);
        when(taskRepository.findByStateIn(any(), any(Pageable.class))).thenReturn(List.of(running, queued));
        when(taskRepository.failWithError(any(), any(), any(), any(Instant.class), eq(0))).thenReturn(1);

        int count = service.failOrphanedTasks("Server restarted");

        assertThat(count).isEqualTo(2);
        assertThat(running.getState()).isEqualTo(TaskState.FAILED);
        assertThat(running.getErrorDetail()).isEqualTo("Server restarted");
        assertThat(running.getCompletedAt()).isNotNull();
        assertThat(queued.getState()).isEqualTo(TaskState.FAILED);
        verify(auditService, org.mockito.Mockito.times(2)).record(any(AuditEntry.class));
    }

    @Test
    void failOrphanedTasksReturnsZeroWhenNone() {
        when(taskRepository.findByStateIn(any(), any(Pageable.class))).thenReturn(List.of());

        int count = service.failOrphanedTasks("Server restarted");

        assertThat(count).isZero();
    }

    @Test
    void failStaleTasksOnlyFailsExpiredTasks() {
        AgentTask stale = newTask();
        stale.setState(TaskState.RUNNING);
        // Simulate started 10 minutes ago (600s), maxWallClockSeconds=300
        stale.setStartedAt(Instant.now().minusSeconds(600));

        AgentTask fresh = newTask();
        fresh.setState(TaskState.RUNNING);
        // Simulate started 10 seconds ago, well within budget
        fresh.setStartedAt(Instant.now().minusSeconds(10));

        // findStaleTasks returns both (DB-side filter is conservative);
        // in-memory isStale() does the precise check.
        when(taskRepository.findStaleTasks(any(), any(Instant.class), any(String.class), any(Pageable.class)))
                .thenReturn(List.of(stale, fresh));
        when(taskRepository.failWithError(any(), any(), any(), any(Instant.class), eq(0))).thenReturn(1);

        int count = service.failStaleTasks("Stale recovery", 60);

        assertThat(count).isEqualTo(1);
        assertThat(stale.getState()).isEqualTo(TaskState.FAILED);
        assertThat(fresh.getState()).isEqualTo(TaskState.RUNNING);
    }

    @Test
    void failStaleTasksUsesCreatedAtWhenStartedAtNull() {
        AgentTask queued = newTask();
        queued.setState(TaskState.QUEUED);
        // Simulate @PrePersist to set createdAt (no setter, package-private)
        queued.onPrePersist();

        when(taskRepository.findStaleTasks(any(), any(Instant.class), any(String.class), any(Pageable.class)))
                .thenReturn(List.of(queued));

        // Task was just created, so with grace of 60s and wallClock of 300s
        // it should NOT be stale
        int count = service.failStaleTasks("Stale recovery", 60);

        assertThat(count).isZero();
    }

    // ---- AgentTaskNotFoundException ----

    @Test
    void notFoundExceptionReturns404() {
        AgentTaskNotFoundException ex = new AgentTaskNotFoundException("task-42");
        assertThat(ex.httpStatus()).isEqualTo(org.springframework.http.HttpStatus.NOT_FOUND);
        assertThat(ex.getMessage()).contains("task-42");
    }

    // ---- helpers ----

    private static AgentTask newTask() {
        return new AgentTask(TENANT, OWNER, THREAD, MSG, MODEL,
                TaskExecutionMode.INLINE, 25, 300L, 50);
    }
}
