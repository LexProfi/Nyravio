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

import ai.evacortex.nyravio.chat.MessageService;
import ai.evacortex.nyravio.common.AsyncContextSnapshot;
import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.FinishReason;
import ai.evacortex.nyravio.llm.LlmAdapter;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.StreamEvent;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import ai.evacortex.nyravio.llm.ToolExecutionProperties;
import ai.evacortex.nyravio.llm.ToolLoopLimits;
import ai.evacortex.nyravio.llm.ToolLoopOrchestrator;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

@Service
public class AgentTaskOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(AgentTaskOrchestrator.class);

    private static final long LEASE_DURATION_SECONDS = 120;
    private static final long LEASE_RENEWAL_INTERVAL_SECONDS = 30;

    private final ToolLoopOrchestrator toolLoopOrchestrator;
    private final AgentTaskService taskService;
    private final AgentOrchestrationConfig config;
    private final ToolExecutionProperties toolProperties;
    private final MessageService messageService;
    private final InstanceIdentity instanceIdentity;
    private final ScheduledExecutorService leaseScheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = Thread.ofPlatform().name("agent-lease-heartbeat")
                        .daemon(true).unstarted(r);
                return t;
            });

    public AgentTaskOrchestrator(ToolLoopOrchestrator toolLoopOrchestrator,
                                 AgentTaskService taskService,
                                 AgentOrchestrationConfig config,
                                 ToolExecutionProperties toolProperties,
                                 MessageService messageService,
                                 InstanceIdentity instanceIdentity) {
        this.toolLoopOrchestrator = toolLoopOrchestrator;
        this.taskService = taskService;
        this.config = config;
        this.toolProperties = toolProperties;
        this.messageService = messageService;
        this.instanceIdentity = instanceIdentity;
    }

    @PreDestroy
    void shutdownLeaseScheduler() {
        leaseScheduler.shutdownNow();
    }

    public Flux<StreamEvent> execute(ChatCompletionRequest request,
                                     ProviderRoute route,
                                     LlmAdapter adapter,
                                     ToolDispatchContext context,
                                     ToolLoopOrchestrator.DispatchFunction dispatchFn) {

        AsyncContextSnapshot entrySnapshot = AsyncContextSnapshot.captureRequiringTenant();
        var subscribed = new java.util.concurrent.atomic.AtomicBoolean();
        return Flux.defer(() -> {
            if (!subscribed.compareAndSet(false, true)) {
                return Flux.error(new IllegalStateException("Agent execution is single-use"));
            }
            return withContext(entrySnapshot, () -> executeSubscribed(request, route, adapter, context, dispatchFn));
        });
    }

    private Flux<StreamEvent> executeSubscribed(ChatCompletionRequest request, ProviderRoute route,
            LlmAdapter adapter, ToolDispatchContext context, ToolLoopOrchestrator.DispatchFunction dispatchFn) {
        String tenantId = context.tenantId();
        String userId = context.userId();
        String threadId = context.conversationId();
        String parentMessageId = request.auxiliaryFields() != null
                ? request.auxiliaryFields().get("parent_message_id") : null;

        // Authoritative context snapshot captured at entry — propagated to
        // lease heartbeat, Reactor callbacks and terminal persistence where
        // the executing thread may lack ambient TenantContext.
        AsyncContextSnapshot snapshot =
                AsyncContextSnapshot.captureRequiringTenant();

        int maxIterations = config.getMaxIterations();
        long wallClockSeconds = config.getWallClockSeconds();
        int maxToolCalls = config.getMaxToolCalls();

        AgentTask task = taskService.createTask(
                tenantId, userId, threadId, parentMessageId,
                (context.resolvedModelId() != null ? context.resolvedModelId() : request.modelIdentifier()), TaskExecutionMode.INLINE,
                maxIterations, wallClockSeconds, maxToolCalls);

        var heartbeat = new java.util.concurrent.atomic.AtomicReference<ScheduledFuture<?>>();
        try {
        Instant leaseExpiry = Instant.now().plusSeconds(LEASE_DURATION_SECONDS);
        taskService.startTask(task, instanceIdentity.getInstanceId(), leaseExpiry);

        // Independent lease heartbeat: fires regardless of stream event flow,
        // ensuring the lease stays alive during long tool executions.
        ScheduledFuture<?> heartbeatFuture = leaseScheduler.scheduleAtFixedRate(
                snapshot.wrap(() -> {
                    try {
                        Instant newExpiry = Instant.now().plusSeconds(LEASE_DURATION_SECONDS);
                        taskService.renewLease(task.getId(),
                                instanceIdentity.getInstanceId(), newExpiry);
                    } catch (Exception e) {
                        log.warn("Independent lease heartbeat failed for task {}", task.getId());
                    }
                }),
                LEASE_RENEWAL_INTERVAL_SECONDS, LEASE_RENEWAL_INTERVAL_SECONDS, TimeUnit.SECONDS);

        heartbeat.set(heartbeatFuture);
        AtomicInteger stepCounter = new AtomicInteger(0);
        AtomicInteger transcriptSeq = new AtomicInteger(0);
        java.util.concurrent.atomic.AtomicReference<Instant> lastLeaseRenewal =
                new java.util.concurrent.atomic.AtomicReference<>(Instant.now());
        java.util.concurrent.atomic.AtomicReference<FinishReason> terminalFailure =
                new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<FinishReason> lastFinish =
                new java.util.concurrent.atomic.AtomicReference<>();
        Instant executionStart = Instant.now();

        AgentTaskMessageProducer messageProducer =
                new AgentTaskMessageProducer(messageService,
                        threadId, tenantId, userId, task.getId(),
                        context.resolvedModelId() != null ? context.resolvedModelId() : request.modelIdentifier(), maxToolCalls);
        String managedRequestId = request.auxiliaryFields() == null ? null
                : request.auxiliaryFields().get("nyravio.request_id");
        messageProducer.setPersistenceBoundary((parent, persist) ->
                taskService.persistMessages(task, managedRequestId, parent, persist));
        // Set initial parent so agent messages chain correctly
        String preparedUserMsgId = request.auxiliaryFields() != null
                ? request.auxiliaryFields().get("nyravio.prepared_user_message_id")
                : null;
        messageProducer.setInitialParentId(
                preparedUserMsgId != null ? preparedUserMsgId : parentMessageId);

        ToolLoopLimits limits = new ToolLoopLimits(
                maxIterations,
                toolProperties.maxCallsPerResponse(),
                toolProperties.perCallTimeoutSeconds(),
                wallClockSeconds);

        ChatCompletionRequest enrichedRequest = enrichWithTaskId(
                request, task.getId());

        StreamEvent.TaskStarted startedEvent = new StreamEvent.TaskStarted(
                task.getId(), "running",
                task.getExecutionMode().name().toLowerCase(Locale.ROOT));

        Flux<StreamEvent> innerStream = toolLoopOrchestrator.execute(
                enrichedRequest, route, adapter, context,
                dispatchFn, limits);

        Flux<StreamEvent> intercepted = innerStream
                .doOnNext(event -> snapshot.wrap((Runnable) () -> {
                    handleEvent(task, stepCounter, messageProducer, event);
                    recordTranscript(task, transcriptSeq, event);
                    maybeRenewLease(task, lastLeaseRenewal);
                    if (event instanceof StreamEvent.FinishEvent finishEvent) {
                        lastFinish.set(finishEvent.reason());
                    }
                    if (event instanceof StreamEvent.FinishEvent finish
                            && (finish.reason() == FinishReason.LIMIT_REACHED
                                || finish.reason() == FinishReason.ERROR
                                || finish.reason() == FinishReason.CONTENT_FILTER)) {
                        terminalFailure.set(finish.reason());
                    }
                }).run())
                .concatWith(Flux.defer(() -> withContext(snapshot, () -> {
                    heartbeatFuture.cancel(false);
                    flushRemainingMessages(messageProducer);
                    // Publish the last parent ID so the final assistant message
                    // chains to it without a racy DB query.
                    String resolvedParent = messageProducer.getLastParentId();
                    FinishReason terminal = terminalFailure.get();
                    if (terminal == null && (lastFinish.get() == null
                            || lastFinish.get() == FinishReason.TOOL_CALL)) {
                        terminal = FinishReason.ERROR;
                    }
                    if (terminal != null) {
                        String code = switch (terminal) {
                            case LIMIT_REACHED -> "execution_limit_reached";
                            case CONTENT_FILTER -> "content_filtered";
                            default -> "provider_execution_failed";
                        };
                        try {
                            taskService.failTask(task, code);
                        } catch (AgentTaskCasFailedException e) {
                            log.debug("failTask CAS lost for task {} (concurrent cancel?)",
                                    task.getId());
                        }
                        Flux<StreamEvent> failureEvents = Flux.just(
                                new StreamEvent.AgentParentResolved(resolvedParent),
                                new StreamEvent.TaskStateChange(
                                        task.getId(), "failed", code, stepCounter.get(),
                                        java.time.Duration.between(executionStart,
                                                Instant.now()).toMillis()));
                        return terminalFailure.get() == null
                                ? Flux.concat(Flux.just(new StreamEvent.FinishEvent(
                                        FinishReason.ERROR, "Incomplete provider response")), failureEvents)
                                : failureEvents;
                    }
                    // If any intermediate tool-call/result persistence failed
                    // during the stream, the transcript is incomplete. Fail the
                    // task instead of allowing ChatCompletionHandler to mark it
                    // COMPLETED with gaps in the durable history.
                    if (messageProducer.hasPersistenceFailure()) {
                        String failReason = "Incomplete transcript: intermediate "
                                + "message persistence failed";
                        try {
                            taskService.failTask(task, failReason);
                        } catch (AgentTaskCasFailedException e) {
                            log.debug("failTask CAS lost for task {} (concurrent cancel?)",
                                    task.getId());
                        }
                        persistFailureMessage(messageProducer,
                                stepCounter.get(), failReason);
                        long failDuration = Instant.now().toEpochMilli()
                                - executionStart.toEpochMilli();
                        return Flux.just(
                                new StreamEvent.FinishEvent(FinishReason.ERROR, "Agent transcript persistence failed"),
                                new StreamEvent.AgentParentResolved(resolvedParent),
                                new StreamEvent.TaskStateChange(
                                        task.getId(), "failed", failReason,
                                        stepCounter.get(), failDuration));
                    }
                    // Do NOT complete the task here — the durable assistant
                    // message has not been persisted yet. ChatCompletionHandler
                    // will atomically complete the task after successful
                    // persistence, ensuring COMPLETED ⇒ durable history.
                    long totalDuration = Instant.now().toEpochMilli()
                            - executionStart.toEpochMilli();
                    return Flux.just(
                            new StreamEvent.AgentParentResolved(resolvedParent),
                            new StreamEvent.TaskStateChange(
                                    task.getId(), "finalizing",
                                    "natural_completion",
                                    stepCounter.get(), totalDuration));
                })))
                .doOnCancel(snapshot.wrap(() -> {
                    heartbeatFuture.cancel(false);
                    flushRemainingMessages(messageProducer);
                    if (!task.getState().isTerminal()) {
                        try {
                            taskService.cancelTask(task,
                                    "Stream cancelled");
                        } catch (AgentTaskCasFailedException e) {
                            log.debug("cancelTask CAS lost for task {} "
                                    + "(concurrent state change?)", task.getId());
                        }
                        String reason =
                                task.getCancellationReason() != null
                                        ? task.getCancellationReason()
                                        : "Stream cancelled";
                        persistCancellationMessage(
                                messageProducer, stepCounter.get(),
                                reason);
                    }
                }))
                .onErrorResume(error -> withContext(snapshot, () -> {
                    heartbeatFuture.cancel(false);
                    // Exception messages can contain untrusted MCP/provider
                    // responses. Neither persist them nor expose them in SSE.
                    String safeFailure = "Agent execution failed; inspect server-side diagnostics";
                    log.error("Agent task failed (id={})", task.getId());
                    flushRemainingMessages(messageProducer);
                    try {
                        taskService.failTask(task, safeFailure);
                    } catch (AgentTaskCasFailedException e) {
                        log.debug("failTask CAS lost for task {} (concurrent cancel?)",
                                task.getId());
                    }
                    persistFailureMessage(messageProducer,
                            stepCounter.get(), safeFailure);
                    long totalDuration = Instant.now().toEpochMilli()
                            - executionStart.toEpochMilli();
                    return Flux.just(new StreamEvent.FinishEvent(FinishReason.ERROR, safeFailure),
                            new StreamEvent.TaskStateChange(
                            task.getId(), "failed", safeFailure,
                            stepCounter.get(), totalDuration));
                }));

        return Flux.concat(Flux.just(startedEvent), intercepted)
                .transform(source -> ai.evacortex.nyravio.llm.ExecutionControl.untilCancelled(source,
                        taskService.cancellationSignal(task, java.time.Duration.ofSeconds(LEASE_RENEWAL_INTERVAL_SECONDS))))
                .onErrorResume(java.util.concurrent.CancellationException.class, ignored -> Flux.just(
                        new StreamEvent.FinishEvent(FinishReason.ERROR, "Agent execution cancelled"),
                        new StreamEvent.TaskStateChange(task.getId(), "cancelled", "Execution cancelled",
                                stepCounter.get(), java.time.Duration.between(executionStart, Instant.now()).toMillis())))
                .doFinally(signal -> heartbeatFuture.cancel(false));
        } catch (Exception initializationFailure) {
            var scheduled = heartbeat.get();
            if (scheduled != null) scheduled.cancel(false);
            try { taskService.failInitialization(task, "Agent initialization failed"); }
            catch (AgentTaskCasFailedException concurrentTransition) {
                log.debug("Agent initialization cleanup lost state transition for {}", task.getId());
            }
            return Flux.just(new StreamEvent.FinishEvent(FinishReason.ERROR, "Agent initialization failed"));
        }
    }

    private void handleEvent(AgentTask task,
                             AtomicInteger stepCounter,
                             AgentTaskMessageProducer messageProducer,
                             StreamEvent event) {
        recordStep(task, stepCounter, event);
        trackIterationAndTokens(task, event);
        observeForMessageProduction(messageProducer, event);
    }

    private void trackIterationAndTokens(AgentTask task,
                                          StreamEvent event) {
        switch (event) {
            case StreamEvent.IterationComplete ignored -> {
                try {
                    taskService.incrementIterationCount(task);
                } catch (Exception e) {
                    log.warn("Failed to increment iteration count for task {}",
                            task.getId());
                }
            }
            case StreamEvent.UsageReport usage -> {
                try {
                    taskService.addTokenUsage(task,
                            usage.inputTokens() == null ? 0 : usage.inputTokens(),
                            usage.outputTokens() == null ? 0 : usage.outputTokens());
                } catch (Exception e) {
                    log.warn("Failed to update token usage for task {}",
                            task.getId());
                }
            }
            default -> {}
        }
    }

    private static ChatCompletionRequest enrichWithTaskId(
            ChatCompletionRequest request, String taskId) {
        Map<String, String> enrichedAux = new HashMap<>(
                request.auxiliaryFields() != null
                        ? request.auxiliaryFields() : Map.of());
        enrichedAux.put("agent_task_id", taskId);
        return new ChatCompletionRequest(
                request.modelIdentifier(), request.messages(),
                request.streaming(), request.samplingParameters(),
                request.maxOutputTokens(), request.tools(),
                request.responseFormat(), request.thinkingBudget(),
                request.routingHints(), request.metadata(),
                Map.copyOf(enrichedAux));
    }

    private void observeForMessageProduction(
            AgentTaskMessageProducer producer, StreamEvent event) {
        try {
            producer.observe(event);
        } catch (Exception e) {
            log.warn("Failed to produce intermediate message "
                    + "(taskId observation): {}", e.getMessage());
        }
    }

    private void flushRemainingMessages(
            AgentTaskMessageProducer producer) {
        try {
            producer.flushRemaining();
        } catch (Exception e) {
            log.warn("Failed to flush remaining messages: {}",
                    e.getMessage());
        }
    }

    private void persistCancellationMessage(
            AgentTaskMessageProducer producer,
            int stepsCompleted, String reason) {
        try {
            producer.persistCancellationMessage(
                    stepsCompleted, reason);
        } catch (Exception e) {
            log.warn("Failed to persist cancellation message");
        }
    }

    private void persistFailureMessage(
            AgentTaskMessageProducer producer,
            int stepsCompleted, String errorDetail) {
        try {
            producer.persistFailureMessage(
                    stepsCompleted, errorDetail);
        } catch (Exception e) {
            log.warn("Failed to persist failure message");
        }
    }

    private void recordStep(AgentTask task, AtomicInteger stepCounter,
                            StreamEvent event) {
        TaskStepType stepType = mapStepType(event);
        if (stepType == null) {
            return;
        }

        int stepNum = stepCounter.incrementAndGet();
        AgentTaskStep step = new AgentTaskStep(
                task.getId(), task.getTenantId(), stepNum,
                stepType, TaskStepStatus.COMPLETED);

        switch (event) {
            case StreamEvent.ToolCallDelta delta -> {
                if (delta.name() != null) {
                    step.setToolName(delta.name());
                    step.setArgumentsSummary(delta.argumentFragment());
                }
            }
            case StreamEvent.ToolResultEvent result ->
                    step.setResultSummary(result.content());
            case StreamEvent.ApprovalRequired approval -> {
                step.setToolName(approval.toolName());
                step.setArgumentsSummary(approval.arguments());
                step.setStatus(TaskStepStatus.STARTED);
            }
            case StreamEvent.FinishEvent finish -> {
                if (finish.reason() == FinishReason.LIMIT_REACHED) {
                    step.setContent(finish.errorDetail());
                } else if (finish.errorDetail() != null) {
                    step.setErrorDetail(finish.errorDetail());
                    step.setStatus(TaskStepStatus.FAILED);
                }
            }
            default -> {}
        }

        switch (step.getStatus()) {
            case STARTED -> {}
            case FAILED -> {
                Instant now = Instant.now();
                step.setCompletedAt(now);
                if (step.getStartedAt() != null) {
                    step.setDurationMs(
                            now.toEpochMilli()
                                    - step.getStartedAt().toEpochMilli());
                }
            }
            default -> step.markCompleted();
        }

        try {
            taskService.recordStep(step, task.getOwnerId());
        } catch (Exception e) {
            log.warn("Failed to record step {} for task {}",
                            stepNum, task.getId());
        }

        if (stepType == TaskStepType.TOOL_CALL) {
            try {
                taskService.incrementToolCalls(task, 1);
            } catch (Exception e) {
                log.warn("Failed to increment tool calls for task {}",
                            task.getId());
            }
        }
    }

    private void recordTranscript(AgentTask task, AtomicInteger transcriptSeq,
                                   StreamEvent event) {
        TranscriptEntryType type;
        String payload;

        switch (event) {
            case StreamEvent.ToolCallDelta delta when delta.name() != null -> {
                type = TranscriptEntryType.TOOL_CALL;
                payload = delta.name() + ": "
                        + (delta.argumentFragment() != null ? delta.argumentFragment() : "");
            }
            case StreamEvent.ToolResultEvent result -> {
                type = TranscriptEntryType.TOOL_RESULT;
                String content = result.content();
                payload = content != null && content.length() > 4000
                        ? content.substring(0, 4000) + "..." : content;
            }
            case StreamEvent.FinishEvent finish
                    when finish.reason() == FinishReason.ERROR
                      || finish.reason() == FinishReason.CONTENT_FILTER -> {
                type = TranscriptEntryType.ERROR;
                payload = finish.reason() + ": "
                        + (finish.errorDetail() != null ? finish.errorDetail() : "unknown");
            }
            case StreamEvent.FinishEvent finish
                    when finish.reason() == FinishReason.LIMIT_REACHED -> {
                type = TranscriptEntryType.SYSTEM;
                payload = "limit_reached: "
                        + (finish.errorDetail() != null ? finish.errorDetail() : "");
            }
            default -> { return; }
        }

        try {
            taskService.recordTranscript(task.getId(), task.getTenantId(),
                    transcriptSeq.incrementAndGet(), type, payload);
        } catch (Exception e) {
            throw new IllegalStateException("Agent transcript persistence failed", e);
        }
    }

    private void maybeRenewLease(AgentTask task,
                                  java.util.concurrent.atomic.AtomicReference<Instant> lastRenewal) {
        Instant now = Instant.now();
        if (now.isAfter(lastRenewal.get().plusSeconds(LEASE_RENEWAL_INTERVAL_SECONDS))) {
            try {
                Instant newExpiry = now.plusSeconds(LEASE_DURATION_SECONDS);
                taskService.renewLease(task.getId(),
                        instanceIdentity.getInstanceId(), newExpiry);
                lastRenewal.set(now);
            } catch (Exception e) {
                log.warn("Failed to renew lease for task {}", task.getId());
            }
        }
    }

    private <T> T withContext(AsyncContextSnapshot snapshot,
                              Callable<T> task) {
        try {
            return snapshot.wrap(task).call();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static TaskStepType mapStepType(StreamEvent event) {
        return switch (event) {
            case StreamEvent.ToolCallDelta delta ->
                    delta.name() != null ? TaskStepType.TOOL_CALL : null;
            case StreamEvent.ToolResultEvent ignored -> TaskStepType.TOOL_RESULT;
            case StreamEvent.ApprovalRequired ignored -> TaskStepType.APPROVAL_REQUEST;
            case StreamEvent.FinishEvent finish -> {
                if (finish.reason() == FinishReason.LIMIT_REACHED) {
                    yield TaskStepType.LIMIT_REACHED;
                }
                yield finish.errorDetail() != null ? TaskStepType.ERROR : null;
            }
            default -> null;
        };
    }
}
