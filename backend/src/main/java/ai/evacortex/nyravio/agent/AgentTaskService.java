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

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistence and state-machine layer for agent tasks and steps.
 *
 * <p>State transitions use conditional UPDATE (expected-state guard) for
 * atomicity — concurrent cancel vs. natural completion is safe without
 * pessimistic locks. Step recording is delegated to
 * {@link AgentTaskStepRepository} within the same transaction when called
 * synchronously, or can be fire-and-forget from the orchestrator.
 */
@Service
public class AgentTaskService {

    private static final Logger log = LoggerFactory.getLogger(AgentTaskService.class);

    private static final Set<TaskState> ACTIVE_STATES = Set.of(
            TaskState.QUEUED, TaskState.RUNNING, TaskState.WAITING_FOR_APPROVAL);

    private final AgentTaskRepository taskRepository;
    private final AgentTaskStepRepository stepRepository;
    private final AuditService auditService;

    public AgentTaskService(AgentTaskRepository taskRepository,
                            AgentTaskStepRepository stepRepository,
                            AuditService auditService) {
        this.taskRepository = taskRepository;
        this.stepRepository = stepRepository;
        this.auditService = auditService;
    }

    // ---- Task lifecycle ----

    @Transactional
    public AgentTask createTask(String tenantId, String ownerId, String threadId,
                                String parentMessageId, String modelId,
                                TaskExecutionMode executionMode,
                                int maxIterations, long maxWallClockSeconds,
                                int maxToolCalls) {
        AgentTask task = new AgentTask(tenantId, ownerId, threadId, parentMessageId,
                modelId, executionMode, maxIterations, maxWallClockSeconds, maxToolCalls);
        AgentTask saved = taskRepository.save(task);

        auditService.record(AuditEntry.builder(tenantId,
                        AuditAction.AGENT_TASK_CREATED, AuditResourceType.AGENT_TASK)
                .actorId(ownerId)
                .resourceId(saved.getId())
                .build());

        log.info("Agent task created (id={}, thread={}, mode={}, tenant={})",
                saved.getId(), threadId, executionMode, tenantId);
        return saved;
    }

    /**
     * Atomically transitions the task from {@code expected} to {@code next}.
     *
     * @return {@code true} if the transition succeeded, {@code false} if the
     *         current state did not match (race condition or invalid transition).
     */
    @Transactional
    public boolean transitionState(String taskId, TaskState expected, TaskState next) {
        int rows = taskRepository.transitionState(taskId, expected, next, Instant.now());
        if (rows == 0) {
            log.warn("State transition failed: task={}, expected={}, target={}",
                    taskId, expected, next);
            return false;
        }
        log.debug("State transition: task={}, {} -> {}", taskId, expected, next);
        return true;
    }

    @Transactional
    public AgentTask startTask(AgentTask task) {
        task.setState(TaskState.RUNNING);
        task.setStartedAt(Instant.now());
        AgentTask saved = taskRepository.save(task);

        log.info("Agent task started (id={})", saved.getId());
        return saved;
    }

    @Transactional
    public AgentTask completeTask(AgentTask task) {
        task.setState(TaskState.COMPLETED);
        task.setCompletedAt(Instant.now());
        AgentTask saved = taskRepository.save(task);

        auditService.record(AuditEntry.builder(task.getTenantId(),
                        AuditAction.AGENT_TASK_COMPLETED, AuditResourceType.AGENT_TASK)
                .actorId(task.getOwnerId())
                .resourceId(task.getId())
                .details("{\"iterations\":" + task.getIterationCount()
                        + ",\"tool_calls\":" + task.getTotalToolCalls() + "}")
                .build());

        log.info("Agent task completed (id={}, iterations={}, tool_calls={})",
                saved.getId(), saved.getIterationCount(), saved.getTotalToolCalls());
        return saved;
    }

    @Transactional
    public AgentTask failTask(AgentTask task, String errorDetail) {
        task.setState(TaskState.FAILED);
        task.setErrorDetail(errorDetail);
        task.setCompletedAt(Instant.now());
        AgentTask saved = taskRepository.save(task);

        auditService.record(AuditEntry.builder(task.getTenantId(),
                        AuditAction.AGENT_TASK_FAILED, AuditResourceType.AGENT_TASK)
                .actorId(task.getOwnerId())
                .resourceId(task.getId())
                .details("{\"error\":\"" + escapeJson(truncate(errorDetail, 200)) + "\"}")
                .build());

        log.warn("Agent task failed (id={}, error={})", saved.getId(),
                truncate(errorDetail, 100));
        return saved;
    }

    @Transactional
    public AgentTask cancelTask(AgentTask task, String reason) {
        task.setState(TaskState.CANCELLED);
        task.setCancellationReason(reason);
        task.setCompletedAt(Instant.now());
        AgentTask saved = taskRepository.save(task);

        auditService.record(AuditEntry.builder(task.getTenantId(),
                        AuditAction.AGENT_TASK_CANCELLED, AuditResourceType.AGENT_TASK)
                .actorId(task.getOwnerId())
                .resourceId(task.getId())
                .details("{\"reason\":\"" + escapeJson(truncate(reason, 200)) + "\"}")
                .build());

        log.info("Agent task cancelled (id={}, reason={})", saved.getId(),
                truncate(reason, 100));
        return saved;
    }

    /**
     * Attempts an atomic cancel via conditional UPDATE. Returns {@code true}
     * if the task was still in an active state and was transitioned.
     */
    @Transactional
    public boolean tryCancelTask(String taskId, String tenantId, String ownerId, String reason) {
        AgentTask task = taskRepository.findByIdAndTenantIdAndOwnerId(taskId, tenantId, ownerId)
                .orElseThrow(() -> new AgentTaskNotFoundException(taskId));

        if (task.getState().isTerminal()) {
            return false;
        }

        boolean transitioned = transitionState(taskId, task.getState(), TaskState.CANCELLED);
        if (transitioned) {
            task.setCancellationReason(reason);
            task.setCompletedAt(Instant.now());
            taskRepository.save(task);

            auditService.record(AuditEntry.builder(tenantId,
                            AuditAction.AGENT_TASK_CANCELLED, AuditResourceType.AGENT_TASK)
                    .actorId(ownerId)
                    .resourceId(taskId)
                    .details("{\"reason\":\"" + escapeJson(truncate(reason, 200)) + "\"}")
                    .build());

            log.info("Agent task cancelled via API (id={}, reason={})", taskId,
                    truncate(reason, 100));
        }
        return transitioned;
    }

    // ---- Counter updates ----

    @Transactional
    public void incrementIterationCount(AgentTask task) {
        task.setIterationCount(task.getIterationCount() + 1);
        taskRepository.save(task);
    }

    @Transactional
    public void incrementToolCalls(AgentTask task, int count) {
        task.setTotalToolCalls(task.getTotalToolCalls() + count);
        taskRepository.save(task);
    }

    // ---- Step recording ----

    @Transactional
    public AgentTaskStep recordStep(AgentTaskStep step) {
        AgentTaskStep saved = stepRepository.save(step);

        auditService.record(AuditEntry.builder(step.getTenantId(),
                        AuditAction.AGENT_TASK_STEP_EXECUTED, AuditResourceType.AGENT_TASK)
                .resourceId(step.getTaskId())
                .details("{\"step\":" + step.getStepNumber()
                        + ",\"type\":\"" + step.getStepType() + "\"}")
                .build());

        return saved;
    }

    // ---- Queries ----

    @Transactional(readOnly = true)
    public AgentTask getTask(String taskId, String tenantId) {
        return taskRepository.findByIdAndTenantId(taskId, tenantId)
                .orElseThrow(() -> new AgentTaskNotFoundException(taskId));
    }

    @Transactional(readOnly = true)
    public AgentTask getTaskForOwner(String taskId, String tenantId, String ownerId) {
        return taskRepository.findByIdAndTenantIdAndOwnerId(taskId, tenantId, ownerId)
                .orElseThrow(() -> new AgentTaskNotFoundException(taskId));
    }

    @Transactional(readOnly = true)
    public List<AgentTask> getTasksByThread(String threadId, String tenantId) {
        return taskRepository.findByThreadIdAndTenantIdOrderByCreatedAtDesc(threadId, tenantId);
    }

    @Transactional(readOnly = true)
    public List<AgentTask> getActiveTasks(String tenantId, String ownerId) {
        return taskRepository.findByTenantIdAndOwnerIdAndStateIn(
                tenantId, ownerId, ACTIVE_STATES);
    }

    @Transactional(readOnly = true)
    public List<AgentTaskStep> getSteps(String taskId, String tenantId) {
        return stepRepository.findByTaskIdAndTenantIdOrderByStepNumberAsc(taskId, tenantId);
    }

    // ---- Helpers ----

    private static String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength - 3) + "...";
    }

    private static String escapeJson(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }
}
