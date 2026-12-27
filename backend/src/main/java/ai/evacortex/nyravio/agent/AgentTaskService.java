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
import ai.evacortex.nyravio.event.EventPublisher;
import ai.evacortex.nyravio.event.EventTarget;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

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

    private static final int MAX_RECOVERY_BATCH = 1000;

    private final AgentTaskRepository taskRepository;
    private final AgentTaskStepRepository stepRepository;
    private final AgentTaskTranscriptRepository transcriptRepository;
    private final AuditService auditService;
    private final EventPublisher eventPublisher;

    public AgentTaskService(AgentTaskRepository taskRepository,
                            AgentTaskStepRepository stepRepository,
                            AgentTaskTranscriptRepository transcriptRepository,
                            AuditService auditService,
                            EventPublisher eventPublisher) {
        this.taskRepository = taskRepository;
        this.stepRepository = stepRepository;
        this.transcriptRepository = transcriptRepository;
        this.auditService = auditService;
        this.eventPublisher = eventPublisher;
    }

    private final ai.evacortex.nyravio.llm.ExecutionControl.Cancellations cancellations =
            new ai.evacortex.nyravio.llm.ExecutionControl.Cancellations();

    public reactor.core.publisher.Mono<Void> cancellationSignal(AgentTask task, java.time.Duration checkInterval) {
        return cancellations.watch(task.getTenantId(), task.getOwnerId(), task.getId(),
                () -> taskRepository.findByIdAndTenantIdAndOwnerId(task.getId(), task.getTenantId(), task.getOwnerId())
                        .map(current -> (ACTIVE_STATES.contains(current.getState()) || current.getState() == TaskState.COMPLETED)).orElse(false), checkInterval);
    }

    private InstanceIdentity persistenceInstance;
    private ai.evacortex.nyravio.chat.ThreadRepository threadRepository;
    private ai.evacortex.nyravio.chat.ChatTurnRequestRepository turnRequests;

    @org.springframework.beans.factory.annotation.Autowired
    void configureMessagePersistence(ai.evacortex.nyravio.chat.ThreadRepository threads,
            ai.evacortex.nyravio.chat.ChatTurnRequestRepository turns, InstanceIdentity instance) {
        this.persistenceInstance = instance;
        this.threadRepository = threads;
        this.turnRequests = turns;
    }

    /** Serialize intermediate history with branch restoration and task cancellation. */
    @Transactional
    public void persistMessages(AgentTask task, String requestId, String expectedParent, Runnable persist) {
        var thread = threadRepository.lockOwned(task.getThreadId(), task.getTenantId(), task.getOwnerId())
                .orElseThrow(() -> new IllegalStateException("Conversation unavailable"));
        var current = taskRepository.lockOwned(task.getId(), task.getTenantId(), task.getOwnerId())
                .orElseThrow(() -> new IllegalStateException("Task unavailable"));
        if (!ACTIVE_STATES.contains(current.getState())
                || !java.util.Objects.equals(current.getOwnerInstanceId(), task.getOwnerInstanceId())
                || !java.util.Objects.equals(thread.getActiveHeadMessageId(), expectedParent)
                || (requestId != null && !turnRequests.existsByIdAndTenantIdAndOwnerIdAndStatus(
                        requestId, task.getTenantId(), task.getOwnerId(), "IN_PROGRESS"))) {
            throw new java.util.concurrent.CancellationException("Execution no longer owns conversation branch");
        }
        persist.run();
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
     * Atomically transitions the task from {@code expected} to {@code next},
     * guarded by the expected generation counter.
     *
     * @return {@code true} if the transition succeeded, {@code false} if the
     *         current state or generation did not match.
     */
    @Transactional
    public boolean transitionState(String taskId, TaskState expected, TaskState next,
                                   int expectedGeneration) {
        if (expected.isTerminal()) {
            throw new IllegalStateException(
                    "Cannot transition from terminal state " + expected + " for task " + taskId);
        }
        int rows = taskRepository.transitionState(taskId, expected, next, Instant.now(),
                expectedGeneration);
        if (rows == 0) {
            log.warn("State transition failed: task={}, expected={}, target={}, gen={}",
                    taskId, expected, next, expectedGeneration);
            return false;
        }
        log.debug("State transition: task={}, {} -> {}", taskId, expected, next);
        return true;
    }

    @Transactional
    public AgentTask startTask(AgentTask task, String instanceId, Instant leaseExpiry) {
        Instant now = Instant.now();
        int rows = taskRepository.claimOwnership(task.getId(), instanceId, leaseExpiry, now,
                task.getGeneration());
        if (rows == 0) {
            throw new AgentTaskCasFailedException(task.getId(),
                    "startTask CAS failed: expected QUEUED state with no owner");
        }
        task.setState(TaskState.RUNNING);
        task.setStartedAt(now);
        task.setOwnerInstanceId(instanceId);
        task.setLeaseExpiresAt(leaseExpiry);

        publishTaskEvent(task, "agent.task.started");
        log.info("Agent task started (id={}, owner={})", task.getId(), instanceId);
        return task;
    }

    @Transactional
    public AgentTask completeTask(AgentTask task) {
        Instant now = Instant.now();
        int rows = taskRepository.completeOrFail(
                task.getId(), TaskState.RUNNING, TaskState.COMPLETED, now,
                task.getGeneration());
        if (rows == 0) {
            throw new AgentTaskCasFailedException(task.getId(),
                    "completeTask CAS failed: state or generation mismatch");
        }
        task.setState(TaskState.COMPLETED);
        task.setCompletedAt(now);

        auditService.record(AuditEntry.builder(task.getTenantId(),
                        AuditAction.AGENT_TASK_COMPLETED, AuditResourceType.AGENT_TASK)
                .actorId(task.getOwnerId())
                .resourceId(task.getId())
                .details("{\"iterations\":" + task.getIterationCount()
                        + ",\"tool_calls\":" + task.getTotalToolCalls() + "}")
                .build());

        publishTaskEvent(task, "agent.task.state_changed");
        log.info("Agent task completed (id={}, iterations={}, tool_calls={})",
                task.getId(), task.getIterationCount(), task.getTotalToolCalls());
        return task;
    }

    /**
     * Atomically completes a task by ID. Used by ChatCompletionHandler after
     * durable assistant message persistence succeeds.
     *
     * @return {@code true} if the task was successfully completed
     */
    @Transactional
    public boolean completeTaskById(String taskId) {
        Instant now = Instant.now();
        AgentTask task = taskRepository.findById(taskId).orElse(null);
        if (task == null) {
            log.warn("completeTaskById: task not found (id={})", taskId);
            return false;
        }
        if (persistenceInstance != null
                && !persistenceInstance.getInstanceId().equals(task.getOwnerInstanceId())) {
            return false;
        }
        int rows = taskRepository.completeOrFail(
                taskId, TaskState.RUNNING, TaskState.COMPLETED, now,
                task.getGeneration());
        if (rows == 0) {
            AgentTask current = taskRepository.findById(taskId).orElse(null);
            if (current == null || current.getState().isTerminal()) {
                log.debug("completeTaskById: task {} already terminal or removed", taskId);
                return false;
            }
            throw new AgentTaskCasFailedException(taskId,
                    "completeTaskById CAS failed on active task (generation mismatch)");
        }
        auditService.record(AuditEntry.builder(task.getTenantId(),
                        AuditAction.AGENT_TASK_COMPLETED, AuditResourceType.AGENT_TASK)
                .actorId(task.getOwnerId())
                .resourceId(task.getId())
                .details("{\"iterations\":" + task.getIterationCount()
                        + ",\"tool_calls\":" + task.getTotalToolCalls() + "}")
                .build());
        publishTaskEvent(task, "agent.task.state_changed", TaskState.COMPLETED.name());
        log.info("Agent task completed via persistence gate (id={})", taskId);
        return true;
    }

    /**
     * Atomically fails a task by ID. Used by ChatCompletionHandler when
     * durable assistant message persistence fails after the tool loop.
     */
    @Transactional
    public boolean failTaskById(String taskId, String errorDetail) {
        Instant now = Instant.now();
        AgentTask task = taskRepository.findById(taskId).orElse(null);
        if (task == null) {
            log.warn("failTaskById: task not found (id={})", taskId);
            return false;
        }
        if (persistenceInstance != null
                && !persistenceInstance.getInstanceId().equals(task.getOwnerInstanceId())) {
            return false;
        }
        int rows = taskRepository.failWithError(
                taskId, TaskState.RUNNING, truncate(errorDetail, 2000), now,
                task.getGeneration());
        if (rows == 0) {
            AgentTask current = taskRepository.findById(taskId).orElse(null);
            if (current == null || current.getState().isTerminal()) {
                log.debug("failTaskById: task {} already terminal or removed", taskId);
                return false;
            }
            throw new AgentTaskCasFailedException(taskId,
                    "failTaskById CAS failed on active task (generation mismatch)");
        }
        auditService.record(AuditEntry.builder(task.getTenantId(),
                        AuditAction.AGENT_TASK_FAILED, AuditResourceType.AGENT_TASK)
                .actorId(task.getOwnerId())
                .resourceId(task.getId())
                .details("{\"error\":\"" + escapeJson(truncate(errorDetail, 200)) + "\"}")
                .build());
        publishTaskEvent(task, "agent.task.state_changed", TaskState.FAILED.name());
        log.warn("Agent task failed via persistence gate (id={}, error={})",
                taskId, truncate(errorDetail, 100));
        return true;
    }

    @Transactional
    public AgentTask failTask(AgentTask task, String errorDetail) {
        return failTask(task, errorDetail, TaskState.RUNNING);
    }

    @Transactional
    public void failInitialization(AgentTask task, String errorDetail) {
        taskRepository.findByIdAndTenantIdAndOwnerId(task.getId(), task.getTenantId(), task.getOwnerId())
                .filter(current -> !current.getState().isTerminal())
                .ifPresent(current -> failTask(current, errorDetail, current.getState()));
    }

    private AgentTask failTask(AgentTask task, String errorDetail, TaskState expectedState) {
        Instant now = Instant.now();
        int rows = taskRepository.failWithError(
                task.getId(), expectedState, truncate(errorDetail, 2000), now,
                task.getGeneration());
        if (rows == 0) {
            throw new AgentTaskCasFailedException(task.getId(),
                    "failTask CAS failed: state or generation mismatch");
        }
        task.setState(TaskState.FAILED);
        task.setErrorDetail(errorDetail);
        task.setCompletedAt(now);

        auditService.record(AuditEntry.builder(task.getTenantId(),
                        AuditAction.AGENT_TASK_FAILED, AuditResourceType.AGENT_TASK)
                .actorId(task.getOwnerId())
                .resourceId(task.getId())
                .details("{\"error\":\"" + escapeJson(truncate(errorDetail, 200)) + "\"}")
                .build());

        publishTaskEvent(task, "agent.task.state_changed");
        log.warn("Agent task failed (id={}, error={})", task.getId(),
                truncate(errorDetail, 100));
        return task;
    }

    /**
     * Atomically cancels a task from any active state. Uses a conditional
     * UPDATE to prevent overwriting a concurrent terminal transition.
     * Returns the task (possibly stale if cancel lost the race).
     */
    @Transactional
    public AgentTask cancelTask(AgentTask task, String reason) {
        Instant now = Instant.now();
        int rows = taskRepository.cancelFromActive(
                task.getId(), ACTIVE_STATES, truncate(reason, 2000), now,
                task.getGeneration());
        if (rows == 0) {
            throw new AgentTaskCasFailedException(task.getId(),
                    "cancelTask CAS failed: state or generation mismatch");
        }

        auditService.record(AuditEntry.builder(task.getTenantId(),
                        AuditAction.AGENT_TASK_CANCELLED, AuditResourceType.AGENT_TASK)
                .actorId(task.getOwnerId())
                .resourceId(task.getId())
                .details("{\"reason\":\"" + escapeJson(truncate(reason, 200)) + "\"}")
                .build());

        publishStateChangeEvent(task.getTenantId(), task.getOwnerId(),
                task.getId(), TaskState.CANCELLED.name(), reason);
        cancellations.afterCommit(task.getTenantId(), task.getOwnerId(), task.getId());
        log.info("Agent task cancelled (id={}, reason={})", task.getId(),
                truncate(reason, 100));
        return task;
    }

    /**
     * Attempts an atomic cancel via conditional UPDATE across all active
     * states. Returns {@code true} if the task was transitioned.
     */
    @Transactional
    public boolean tryCancelTask(String taskId, String tenantId, String ownerId, String reason) {
        AgentTask task = taskRepository.findByIdAndTenantIdAndOwnerId(taskId, tenantId, ownerId)
                .orElseThrow(() -> new AgentTaskNotFoundException(taskId));

        if (task.getState().isTerminal()) {
            return false;
        }

        Instant now = Instant.now();
        int rows = taskRepository.cancelFromActive(
                taskId, ACTIVE_STATES, truncate(reason, 2000), now,
                task.getGeneration());
        if (rows > 0) {
            auditService.record(AuditEntry.builder(tenantId,
                            AuditAction.AGENT_TASK_CANCELLED, AuditResourceType.AGENT_TASK)
                    .actorId(ownerId)
                    .resourceId(taskId)
                    .details("{\"reason\":\"" + escapeJson(truncate(reason, 200)) + "\"}")
                    .build());

            publishStateChangeEvent(tenantId, ownerId, taskId,
                    TaskState.CANCELLED.name(), reason);
            cancellations.afterCommit(tenantId, ownerId, taskId);
            log.info("Agent task cancelled via API (id={}, reason={})", taskId,
                    truncate(reason, 100));
            return true;
        }
        return false;
    }

    // ---- Counter updates ----

    @Transactional
    public void incrementIterationCount(AgentTask task) {
        taskRepository.incrementIterationCount(task.getId());
    }

    @Transactional
    public void incrementToolCalls(AgentTask task, int count) {
        taskRepository.incrementToolCalls(task.getId(), count);
    }

    @Transactional
    public void addTokenUsage(AgentTask task, Integer inputTokens,
                              Integer outputTokens) {
        taskRepository.addTokenUsage(task.getId(), inputTokens, outputTokens);
    }

    // ---- Ownership ----

    @Transactional
    public boolean claimOwnership(String taskId, String instanceId,
                                   Instant leaseExpiry, int expectedGeneration) {
        Instant now = Instant.now();
        int rows = taskRepository.claimOwnership(taskId, instanceId, leaseExpiry, now,
                expectedGeneration);
        if (rows > 0) {
            log.debug("Task {} claimed by instance {}", taskId, instanceId);
            return true;
        }
        return false;
    }

    @Transactional
    public boolean renewLease(String taskId, String instanceId, Instant newExpiry) {
        Instant now = Instant.now();
        int rows = taskRepository.renewLease(taskId, instanceId, newExpiry, now,
                ACTIVE_STATES);
        return rows > 0;
    }

    @Transactional(readOnly = true)
    public List<AgentTask> findExpiredLeaseTasks(int limit) {
        return taskRepository.findWithExpiredLease(ACTIVE_STATES, Instant.now(),
                PageRequest.of(0, limit));
    }

    @Transactional
    public boolean reclaimExpiredLease(String taskId, String instanceId,
                                       Instant newExpiry, int expectedGeneration) {
        Instant now = Instant.now();
        int rows = taskRepository.reclaimExpiredLease(taskId, instanceId, newExpiry, now,
                ACTIVE_STATES, expectedGeneration);
        if (rows > 0) {
            log.info("Reclaimed expired lease for task {} (new owner={})", taskId, instanceId);
            return true;
        }
        return false;
    }

    // ---- Recovery ----

    private static final List<TaskState> RECOVERY_STATES =
            List.of(TaskState.QUEUED, TaskState.RUNNING, TaskState.WAITING_FOR_APPROVAL);

    /**
     * Fails all non-terminal tasks unconditionally. Used at startup when
     * any in-flight task is guaranteed to be orphaned.
     * Drains in batches — each failed batch leaves the result set,
     * so always querying page 0 progresses to completion.
     */
    @Transactional
    public int failOrphanedTasks(String reason) {
        int total = 0;
        List<AgentTask> batch;
        do {
            batch = taskRepository.findByStateIn(
                    RECOVERY_STATES, PageRequest.of(0, MAX_RECOVERY_BATCH));
            int recovered = failTasks(batch, reason);
            total += recovered;
            if (recovered == 0 && !batch.isEmpty()) {
                log.warn("failOrphanedTasks: batch of {} tasks yielded no transitions, "
                        + "aborting to avoid infinite loop", batch.size());
                break;
            }
        } while (batch.size() == MAX_RECOVERY_BATCH);
        return total;
    }

    /**
     * Fails orphaned tasks scoped to a specific instance. Only fails tasks
     * owned by the given instance (which just restarted) or unowned tasks.
     * Safe for multi-instance deployments: does not touch tasks owned by
     * other live instances.
     */
    @Transactional
    public int failOrphanedTasksForInstance(String instanceId, String reason) {
        int total = 0;
        List<AgentTask> batch;
        do {
            batch = taskRepository.findOrphanedForInstance(
                    RECOVERY_STATES, instanceId, PageRequest.of(0, MAX_RECOVERY_BATCH));
            int recovered = failTasks(batch, reason);
            total += recovered;
            if (recovered == 0 && !batch.isEmpty()) {
                log.warn("failOrphanedTasksForInstance: batch of {} tasks yielded no "
                        + "transitions, aborting to avoid infinite loop", batch.size());
                break;
            }
        } while (batch.size() == MAX_RECOVERY_BATCH);
        return total;
    }

    /**
     * Fails non-terminal tasks that have exceeded their wall-clock budget
     * plus a grace period. Safe to call periodically without killing
     * legitimately running tasks.
     *
     * <p>Uses DB-side staleness filtering and keyset pagination (id > lastId)
     * for stability when state transitions modify the result set mid-loop.
     * The cutoff is conservative: {@code now - graceSeconds} ensures only
     * tasks whose maxWallClockSeconds + graceSeconds have elapsed are matched.
     *
     * @param graceSeconds extra seconds beyond maxWallClockSeconds before
     *                     a task is considered stale
     */
    @Transactional
    public int failStaleTasks(String reason, long graceSeconds) {
        // Conservative cutoff: tasks whose reference time is before this are
        // candidates. The DB query uses (startedAt < cutoff OR createdAt < cutoff),
        // which intentionally over-selects — we re-check per-task maxWallClockSeconds
        // in-memory for precision, since each task has its own budget.
        Instant cutoff = Instant.now().minusSeconds(graceSeconds);
        String lastId = "";
        int total = 0;
        List<AgentTask> batch;
        do {
            batch = taskRepository.findStaleTasks(
                    RECOVERY_STATES, cutoff, lastId, PageRequest.of(0, MAX_RECOVERY_BATCH));
            if (batch.isEmpty()) {
                break;
            }
            lastId = batch.getLast().getId();
            Instant now = Instant.now();
            List<AgentTask> confirmed = batch.stream()
                    .filter(task -> isStale(task, now, graceSeconds))
                    .toList();
            total += failTasks(confirmed, reason);
        } while (batch.size() == MAX_RECOVERY_BATCH);
        return total;
    }

    private boolean isStale(AgentTask task, Instant now, long graceSeconds) {
        Instant reference = task.getStartedAt() != null
                ? task.getStartedAt() : task.getCreatedAt();
        if (reference == null) {
            return true;
        }
        long allowedSeconds = task.getMaxWallClockSeconds() + graceSeconds;
        return now.isAfter(reference.plusSeconds(allowedSeconds));
    }

    private int failTasks(List<AgentTask> tasks, String reason) {
        if (tasks.isEmpty()) {
            return 0;
        }
        int count = 0;
        Instant now = Instant.now();
        String truncatedReason = truncate(reason, 2000);
        for (AgentTask task : tasks) {
            int rows = taskRepository.failWithError(
                    task.getId(), task.getState(), truncatedReason, now,
                    task.getGeneration());
            if (rows == 0) {
                continue;
            }
            // Update in-memory state for audit/event (no save needed —
            // failWithError atomically set all DB fields including generation).
            task.setState(TaskState.FAILED);
            task.setErrorDetail(reason);
            task.setCompletedAt(now);

            auditService.record(AuditEntry.builder(task.getTenantId(),
                            AuditAction.AGENT_TASK_FAILED, AuditResourceType.AGENT_TASK)
                    .resourceId(task.getId())
                    .details("{\"error\":\"" + escapeJson(truncate(reason, 200)) + "\"}")
                    .build());

            publishTaskEvent(task, "agent.task.state_changed");
            count++;
        }
        if (count > 0) {
            log.info("Recovered {} orphaned agent task(s): {}",
                    count, reason);
        }
        return count;
    }

    // ---- Step recording ----

    @Transactional
    public AgentTaskStep recordStep(AgentTaskStep step) {
        return recordStep(step, null);
    }

    @Transactional
    public AgentTaskStep recordStep(AgentTaskStep step, String ownerId) {
        AgentTaskStep saved = stepRepository.save(step);

        auditService.record(AuditEntry.builder(step.getTenantId(),
                        AuditAction.AGENT_TASK_STEP_EXECUTED, AuditResourceType.AGENT_TASK)
                .resourceId(step.getTaskId())
                .details("{\"step\":" + step.getStepNumber()
                        + ",\"type\":\"" + step.getStepType() + "\"}")
                .build());

        if (ownerId != null) {
            publishStepEvent(saved, ownerId);
        }
        return saved;
    }

    // ---- Transcript recording ----

    @Transactional
    public AgentTaskTranscript recordTranscript(String taskId, String tenantId,
                                                 int sequenceNumber,
                                                 TranscriptEntryType entryType,
                                                 String payload) {
        AgentTaskTranscript entry = new AgentTaskTranscript(
                taskId, tenantId, sequenceNumber, entryType, payload);
        return transcriptRepository.save(entry);
    }

    @Transactional(readOnly = true)
    public List<AgentTaskTranscript> getTranscript(String taskId, String tenantId) {
        return transcriptRepository.findByTaskIdAndTenantIdOrderBySequenceNumberAsc(
                taskId, tenantId);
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
        return taskRepository.findByThreadIdAndTenantIdOrderByCreatedAtDesc(
                threadId, tenantId, PageRequest.of(0, 100));
    }

    @Transactional(readOnly = true)
    public Page<AgentTask> listTasks(String tenantId, String ownerId, Pageable pageable) {
        return taskRepository.findByTenantIdAndOwnerIdOrderByCreatedAtDesc(
                tenantId, ownerId, pageable);
    }

    @Transactional(readOnly = true)
    public Page<AgentTask> listTasks(String tenantId, String ownerId,
                                     TaskState state, Pageable pageable) {
        return taskRepository.findByTenantIdAndOwnerIdAndStateOrderByCreatedAtDesc(
                tenantId, ownerId, state, pageable);
    }

    @Transactional(readOnly = true)
    public Page<AgentTask> getActiveTasks(String tenantId, String ownerId,
                                          Pageable pageable) {
        return taskRepository.findByTenantIdAndOwnerIdAndStateInOrderByCreatedAtDesc(
                tenantId, ownerId, ACTIVE_STATES, pageable);
    }

    @Transactional(readOnly = true)
    public List<AgentTaskStep> getSteps(String taskId, String tenantId) {
        return stepRepository.findByTaskIdAndTenantIdOrderByStepNumberAsc(
                taskId, tenantId, PageRequest.of(0, 500));
    }

    // ---- Event publishing ----

    /**
     * Publish task event AFTER the current transaction commits to prevent
     * clients from seeing state changes that may be rolled back (AGENT-02).
     */
    private void publishTaskEvent(AgentTask task, String eventType) {
        publishTaskEvent(task, eventType, null);
    }

    private void publishTaskEvent(AgentTask task, String eventType, String terminalState) {
        // Capture values before afterCommit — the entity may be detached later.
        String tenantId = task.getTenantId();
        String ownerId = task.getOwnerId();
        Map<String, Object> payload = buildTaskPayload(task);
        if (terminalState != null) payload.put("state", terminalState);

        afterCommit(() -> {
            try {
                eventPublisher.publish(tenantId, eventType, payload,
                        EventTarget.forUser(ownerId));
            } catch (Exception e) {
                log.warn("Failed to publish agent task event: {}", e.getMessage());
            }
        });
    }

    private void publishStateChangeEvent(String tenantId, String ownerId,
                                          String taskId, String state, String reason) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("taskId", taskId);
        payload.put("state", state);
        if (reason != null) {
            payload.put("reason", truncate(reason, 200));
        }

        afterCommit(() -> {
            try {
                eventPublisher.publish(tenantId, "agent.task.state_changed", payload,
                        EventTarget.forUser(ownerId));
            } catch (Exception e) {
                log.warn("Failed to publish agent task state change event: {}", e.getMessage());
            }
        });
    }

    private void publishStepEvent(AgentTaskStep step, String ownerId) {
        String tenantId = step.getTenantId();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("taskId", step.getTaskId());
        payload.put("step", step.getStepNumber());
        payload.put("type", step.getStepType().name());
        payload.put("status", step.getStatus().name());
        if (step.getToolName() != null) {
            payload.put("label", step.getToolName());
        }
        if (step.getDurationMs() != null) {
            payload.put("durationMs", step.getDurationMs());
        }

        afterCommit(() -> {
            try {
                eventPublisher.publish(tenantId, "agent.task.step", payload,
                        EventTarget.forUser(ownerId));
            } catch (Exception e) {
                log.warn("Failed to publish agent task step event: {}", e.getMessage());
            }
        });
    }

    private Map<String, Object> buildTaskPayload(AgentTask task) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("taskId", task.getId());
        payload.put("state", task.getState().name());
        payload.put("threadId", task.getThreadId());
        if (task.getExecutionMode() != null) {
            payload.put("mode", task.getExecutionMode().name());
        }
        if (task.getErrorDetail() != null) {
            payload.put("error", truncate(task.getErrorDetail(), 200));
        }
        if (task.getCancellationReason() != null) {
            payload.put("reason", truncate(task.getCancellationReason(), 200));
        }
        if (task.getIterationCount() > 0) {
            payload.put("iterations", task.getIterationCount());
        }
        if (task.getTotalToolCalls() > 0) {
            payload.put("totalToolCalls", task.getTotalToolCalls());
        }
        payload.put("inputUsage", task.inputUsage());
        payload.put("outputUsage", task.outputUsage());
        if (task.getTotalInputTokens() > 0 || task.hasInputReport()) {
            payload.put("totalInputTokens", task.getTotalInputTokens());
        }
        if (task.getTotalOutputTokens() > 0 || task.hasOutputReport()) {
            payload.put("totalOutputTokens", task.getTotalOutputTokens());
        }
        return payload;
    }

    private static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            action.run();
                        }
                    });
        } else {
            action.run();
        }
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
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '"' -> sb.append("\\\"");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
