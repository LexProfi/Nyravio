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

import java.lang.reflect.Field;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class AgentTaskTest {

    // ---- AgentTask entity ----

    @Test
    void constructorSetsAllFields() {
        AgentTask task = newTask();

        assertThat(task.getId()).isNotNull().hasSize(36);
        assertThat(task.getTenantId()).isEqualTo("t1");
        assertThat(task.getOwnerId()).isEqualTo("user1");
        assertThat(task.getThreadId()).isEqualTo("thread1");
        assertThat(task.getParentMessageId()).isEqualTo("msg1");
        assertThat(task.getModelId()).isEqualTo("gpt-4o");
        assertThat(task.getState()).isEqualTo(TaskState.QUEUED);
        assertThat(task.getExecutionMode()).isEqualTo(TaskExecutionMode.INLINE);
        assertThat(task.getIterationCount()).isZero();
        assertThat(task.getTotalToolCalls()).isZero();
        assertThat(task.getMaxIterations()).isEqualTo(25);
        assertThat(task.getMaxWallClockSeconds()).isEqualTo(300L);
        assertThat(task.getMaxToolCalls()).isEqualTo(50);
        assertThat(task.getCancellationReason()).isNull();
        assertThat(task.getErrorDetail()).isNull();
        assertThat(task.getStartedAt()).isNull();
        assertThat(task.getCompletedAt()).isNull();
    }

    @Test
    void constructorGeneratesUniqueIds() {
        AgentTask a = newTask();
        AgentTask b = newTask();

        assertThat(a.getId()).isNotEqualTo(b.getId());
    }

    @Test
    void prePersistSetsTimestamps() throws Exception {
        AgentTask task = new AgentTask();
        clearField(task, AgentTask.class, "createdAt");
        clearField(task, AgentTask.class, "updatedAt");

        task.onPrePersist();

        assertThat(task.getCreatedAt()).isNotNull();
        assertThat(task.getUpdatedAt()).isEqualTo(task.getCreatedAt());
    }

    @Test
    void prePersistPreservesExistingCreatedAt() {
        AgentTask task = newTask();
        task.onPrePersist();
        Instant original = task.getCreatedAt();

        task.onPrePersist();

        assertThat(task.getCreatedAt()).isEqualTo(original);
    }

    @Test
    void preUpdateRefreshesUpdatedAt() {
        AgentTask task = newTask();
        task.onPrePersist();
        Instant before = task.getUpdatedAt();

        task.onPreUpdate();

        assertThat(task.getUpdatedAt()).isAfterOrEqualTo(before);
    }

    @Test
    void stateMutator() {
        AgentTask task = newTask();
        assertThat(task.getState()).isEqualTo(TaskState.QUEUED);

        task.setState(TaskState.RUNNING);
        assertThat(task.getState()).isEqualTo(TaskState.RUNNING);

        task.setState(TaskState.COMPLETED);
        assertThat(task.getState()).isEqualTo(TaskState.COMPLETED);
    }

    @Test
    void counterMutators() {
        AgentTask task = newTask();

        task.setIterationCount(5);
        task.setTotalToolCalls(12);

        assertThat(task.getIterationCount()).isEqualTo(5);
        assertThat(task.getTotalToolCalls()).isEqualTo(12);
    }

    @Test
    void cancellationReasonMutator() {
        AgentTask task = newTask();
        task.setCancellationReason("User cancelled");
        assertThat(task.getCancellationReason()).isEqualTo("User cancelled");
    }

    @Test
    void errorDetailMutator() {
        AgentTask task = newTask();
        task.setErrorDetail("Provider timeout");
        assertThat(task.getErrorDetail()).isEqualTo("Provider timeout");
    }

    @Test
    void timestampMutators() {
        AgentTask task = newTask();
        Instant now = Instant.now();

        task.setStartedAt(now);
        task.setCompletedAt(now.plusSeconds(60));

        assertThat(task.getStartedAt()).isEqualTo(now);
        assertThat(task.getCompletedAt()).isEqualTo(now.plusSeconds(60));
    }

    @Test
    void equalsAndHashCodeBasedOnId() {
        AgentTask a = newTask();
        AgentTask b = newTask();

        assertThat(a).isEqualTo(a);
        assertThat(a).isNotEqualTo(b);
        assertThat(a.hashCode()).isEqualTo(a.hashCode());
        assertThat(a.hashCode()).isNotEqualTo(b.hashCode());
    }

    @Test
    void equalsReturnsFalseForNull() {
        AgentTask task = newTask();
        assertThat(task).isNotEqualTo(null);
    }

    @Test
    void equalsReturnsFalseForDifferentType() {
        AgentTask task = newTask();
        assertThat(task).isNotEqualTo("not a task");
    }

    @Test
    void toStringContainsKeyFields() {
        AgentTask task = newTask();
        String str = task.toString();

        assertThat(str).contains("AgentTask{");
        assertThat(str).contains(task.getId());
        assertThat(str).contains("t1");
        assertThat(str).contains("QUEUED");
        assertThat(str).contains("INLINE");
    }

    // ---- TaskState enum ----

    @Test
    void terminalStates() {
        assertThat(TaskState.COMPLETED.isTerminal()).isTrue();
        assertThat(TaskState.FAILED.isTerminal()).isTrue();
        assertThat(TaskState.CANCELLED.isTerminal()).isTrue();
    }

    @Test
    void nonTerminalStates() {
        assertThat(TaskState.QUEUED.isTerminal()).isFalse();
        assertThat(TaskState.RUNNING.isTerminal()).isFalse();
        assertThat(TaskState.WAITING_FOR_APPROVAL.isTerminal()).isFalse();
    }

    @Test
    void activeStates() {
        assertThat(TaskState.QUEUED.isActive()).isTrue();
        assertThat(TaskState.RUNNING.isActive()).isTrue();
        assertThat(TaskState.WAITING_FOR_APPROVAL.isActive()).isTrue();
    }

    @Test
    void nonActiveStates() {
        assertThat(TaskState.COMPLETED.isActive()).isFalse();
        assertThat(TaskState.FAILED.isActive()).isFalse();
        assertThat(TaskState.CANCELLED.isActive()).isFalse();
    }

    @Test
    void terminalAndActiveAreMutuallyExclusive() {
        for (TaskState state : TaskState.values()) {
            assertThat(state.isTerminal() && state.isActive())
                    .as("State %s cannot be both terminal and active", state)
                    .isFalse();
            assertThat(state.isTerminal() || state.isActive())
                    .as("State %s must be either terminal or active", state)
                    .isTrue();
        }
    }

    @Test
    void allTaskStatesPresent() {
        assertThat(TaskState.values()).hasSize(6);
    }

    // ---- TaskStepType enum ----

    @Test
    void allStepTypesPresent() {
        assertThat(TaskStepType.values()).hasSize(8);
        assertThat(TaskStepType.values()).contains(
                TaskStepType.THINKING, TaskStepType.TOOL_CALL,
                TaskStepType.TOOL_RESULT, TaskStepType.CONTENT,
                TaskStepType.APPROVAL_REQUEST, TaskStepType.APPROVAL_RESPONSE,
                TaskStepType.ERROR, TaskStepType.LIMIT_REACHED);
    }

    // ---- TaskStepStatus enum ----

    @Test
    void allStepStatusesPresent() {
        assertThat(TaskStepStatus.values()).hasSize(5);
        assertThat(TaskStepStatus.values()).contains(
                TaskStepStatus.STARTED, TaskStepStatus.IN_PROGRESS,
                TaskStepStatus.COMPLETED, TaskStepStatus.FAILED,
                TaskStepStatus.SKIPPED);
    }

    // ---- TaskExecutionMode enum ----

    @Test
    void allExecutionModesPresent() {
        assertThat(TaskExecutionMode.values()).hasSize(2);
        assertThat(TaskExecutionMode.values()).contains(
                TaskExecutionMode.INLINE, TaskExecutionMode.BACKGROUND);
    }

    // ---- AgentTaskStep entity ----

    @Test
    void stepConstructorSetsAllFields() {
        AgentTaskStep step = new AgentTaskStep(
                "task1", "t1", 1, TaskStepType.TOOL_CALL, TaskStepStatus.STARTED);

        assertThat(step.getId()).isNotNull().hasSize(36);
        assertThat(step.getTaskId()).isEqualTo("task1");
        assertThat(step.getTenantId()).isEqualTo("t1");
        assertThat(step.getStepNumber()).isEqualTo(1);
        assertThat(step.getStepType()).isEqualTo(TaskStepType.TOOL_CALL);
        assertThat(step.getStatus()).isEqualTo(TaskStepStatus.STARTED);
        assertThat(step.getStartedAt()).isNotNull();
        assertThat(step.getToolName()).isNull();
        assertThat(step.getArgumentsSummary()).isNull();
        assertThat(step.getResultSummary()).isNull();
        assertThat(step.getContent()).isNull();
        assertThat(step.getErrorDetail()).isNull();
        assertThat(step.getDurationMs()).isNull();
        assertThat(step.getInputTokens()).isNull();
        assertThat(step.getOutputTokens()).isNull();
        assertThat(step.getCompletedAt()).isNull();
    }

    @Test
    void stepConstructorGeneratesUniqueIds() {
        AgentTaskStep a = new AgentTaskStep(
                "task1", "t1", 1, TaskStepType.THINKING, TaskStepStatus.STARTED);
        AgentTaskStep b = new AgentTaskStep(
                "task1", "t1", 2, TaskStepType.THINKING, TaskStepStatus.STARTED);

        assertThat(a.getId()).isNotEqualTo(b.getId());
    }

    @Test
    void stepPrePersistSetsCreatedAt() throws Exception {
        AgentTaskStep step = new AgentTaskStep();
        clearField(step, AgentTaskStep.class, "createdAt");

        step.onPrePersist();

        assertThat(step.getCreatedAt()).isNotNull();
    }

    @Test
    void stepPrePersistPreservesExistingCreatedAt() {
        AgentTaskStep step = new AgentTaskStep(
                "task1", "t1", 1, TaskStepType.CONTENT, TaskStepStatus.STARTED);
        step.onPrePersist();
        Instant original = step.getCreatedAt();

        step.onPrePersist();

        assertThat(step.getCreatedAt()).isEqualTo(original);
    }

    @Test
    void stepTruncateShortValues() {
        assertThat(AgentTaskStep.truncate(null)).isNull();
        assertThat(AgentTaskStep.truncate("short")).isEqualTo("short");
        assertThat(AgentTaskStep.truncate("")).isEmpty();
    }

    @Test
    void stepTruncateExactBoundary() {
        String exact500 = "x".repeat(500);
        assertThat(AgentTaskStep.truncate(exact500)).isEqualTo(exact500);
    }

    @Test
    void stepTruncateLongValues() {
        String long600 = "a".repeat(600);
        String truncated = AgentTaskStep.truncate(long600);

        assertThat(truncated).hasSize(500);
        assertThat(truncated).endsWith("...");
        assertThat(truncated.substring(0, 497)).isEqualTo("a".repeat(497));
    }

    @Test
    void setArgumentsSummaryAutoTruncates() {
        AgentTaskStep step = new AgentTaskStep(
                "task1", "t1", 1, TaskStepType.TOOL_CALL, TaskStepStatus.STARTED);

        step.setArgumentsSummary("b".repeat(600));

        assertThat(step.getArgumentsSummary()).hasSize(500);
        assertThat(step.getArgumentsSummary()).endsWith("...");
    }

    @Test
    void setResultSummaryAutoTruncates() {
        AgentTaskStep step = new AgentTaskStep(
                "task1", "t1", 1, TaskStepType.TOOL_RESULT, TaskStepStatus.STARTED);

        step.setResultSummary("c".repeat(600));

        assertThat(step.getResultSummary()).hasSize(500);
        assertThat(step.getResultSummary()).endsWith("...");
    }

    @Test
    void stepMutators() {
        AgentTaskStep step = new AgentTaskStep(
                "task1", "t1", 1, TaskStepType.TOOL_CALL, TaskStepStatus.STARTED);

        step.setToolName("search_knowledge");
        step.setContent("Some content");
        step.setErrorDetail("Error occurred");
        step.setDurationMs(1500L);
        step.setInputTokens(100);
        step.setOutputTokens(200);
        step.setStatus(TaskStepStatus.IN_PROGRESS);

        Instant now = Instant.now();
        step.setStartedAt(now);
        step.setCompletedAt(now.plusMillis(1500));

        assertThat(step.getToolName()).isEqualTo("search_knowledge");
        assertThat(step.getContent()).isEqualTo("Some content");
        assertThat(step.getErrorDetail()).isEqualTo("Error occurred");
        assertThat(step.getDurationMs()).isEqualTo(1500L);
        assertThat(step.getInputTokens()).isEqualTo(100);
        assertThat(step.getOutputTokens()).isEqualTo(200);
        assertThat(step.getStatus()).isEqualTo(TaskStepStatus.IN_PROGRESS);
        assertThat(step.getStartedAt()).isEqualTo(now);
        assertThat(step.getCompletedAt()).isEqualTo(now.plusMillis(1500));
    }

    @Test
    void markCompletedSetsStatusAndTimingFields() {
        AgentTaskStep step = new AgentTaskStep(
                "task1", "t1", 1, TaskStepType.TOOL_CALL, TaskStepStatus.STARTED);
        Instant startedAt = step.getStartedAt();

        step.markCompleted();

        assertThat(step.getStatus()).isEqualTo(TaskStepStatus.COMPLETED);
        assertThat(step.getCompletedAt()).isNotNull();
        assertThat(step.getCompletedAt()).isAfterOrEqualTo(startedAt);
        assertThat(step.getDurationMs()).isNotNull();
        assertThat(step.getDurationMs()).isGreaterThanOrEqualTo(0L);
    }

    @Test
    void markFailedSetsStatusErrorAndTiming() {
        AgentTaskStep step = new AgentTaskStep(
                "task1", "t1", 1, TaskStepType.TOOL_CALL, TaskStepStatus.STARTED);

        step.markFailed("Provider timeout");

        assertThat(step.getStatus()).isEqualTo(TaskStepStatus.FAILED);
        assertThat(step.getErrorDetail()).isEqualTo("Provider timeout");
        assertThat(step.getCompletedAt()).isNotNull();
        assertThat(step.getDurationMs()).isNotNull();
    }

    @Test
    void stepEqualsAndHashCode() {
        AgentTaskStep a = new AgentTaskStep(
                "task1", "t1", 1, TaskStepType.THINKING, TaskStepStatus.STARTED);
        AgentTaskStep b = new AgentTaskStep(
                "task1", "t1", 2, TaskStepType.THINKING, TaskStepStatus.STARTED);

        assertThat(a).isEqualTo(a);
        assertThat(a).isNotEqualTo(b);
        assertThat(a).isNotEqualTo(null);
        assertThat(a).isNotEqualTo("not a step");
        assertThat(a.hashCode()).isEqualTo(a.hashCode());
    }

    @Test
    void stepToStringContainsKeyFields() {
        AgentTaskStep step = new AgentTaskStep(
                "task1", "t1", 3, TaskStepType.TOOL_CALL, TaskStepStatus.COMPLETED);
        String str = step.toString();

        assertThat(str).contains("AgentTaskStep{");
        assertThat(str).contains(step.getId());
        assertThat(str).contains("task1");
        assertThat(str).contains("step=3");
        assertThat(str).contains("TOOL_CALL");
        assertThat(str).contains("COMPLETED");
    }

    // ---- helpers ----

    private static AgentTask newTask() {
        return new AgentTask("t1", "user1", "thread1", "msg1", "gpt-4o",
                TaskExecutionMode.INLINE, 25, 300L, 50);
    }

    private static <T> void clearField(Object obj, Class<T> clazz, String name)
            throws Exception {
        Field f = clazz.getDeclaredField(name);
        f.setAccessible(true);
        f.set(obj, null);
    }

    /** Protected no-arg constructor used by JPA. */
    @SuppressWarnings("unused")
    private static AgentTaskStep newJpaStep() {
        return new AgentTaskStep();
    }
}
