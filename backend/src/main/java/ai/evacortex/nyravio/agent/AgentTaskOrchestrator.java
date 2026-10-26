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

import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.LlmAdapter;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.StreamEvent;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import ai.evacortex.nyravio.llm.ToolLoopOrchestrator;
import java.time.Instant;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

/**
 * Agent-mode orchestrator that wraps {@link ToolLoopOrchestrator}.
 *
 * <p>Creates a persistent {@link AgentTask}, intercepts the underlying
 * stream to record step history and emit task lifecycle SSE events
 * ({@code TaskStarted}, {@code TaskStep}, {@code TaskStateChange}).
 * The inner tool loop is completely unchanged — this layer adds
 * observability and persistence on top.
 */
@Service
public class AgentTaskOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(AgentTaskOrchestrator.class);

    private final ToolLoopOrchestrator toolLoopOrchestrator;
    private final AgentTaskService taskService;
    private final AgentOrchestrationConfig config;

    public AgentTaskOrchestrator(ToolLoopOrchestrator toolLoopOrchestrator,
                                 AgentTaskService taskService,
                                 AgentOrchestrationConfig config) {
        this.toolLoopOrchestrator = toolLoopOrchestrator;
        this.taskService = taskService;
        this.config = config;
    }

    /**
     * Executes a chat completion in agent mode: creates a task, delegates
     * to the tool loop, intercepts events for step recording, and emits
     * task lifecycle events.
     */
    public Flux<StreamEvent> execute(ChatCompletionRequest request,
                                     ProviderRoute route,
                                     LlmAdapter adapter,
                                     ToolDispatchContext context,
                                     ToolLoopOrchestrator.DispatchFunction dispatchFn) {

        String tenantId = context.tenantId();
        String userId = context.userId();
        String threadId = context.conversationId();
        String parentMessageId = request.auxiliaryFields() != null
                ? request.auxiliaryFields().get("parent_message_id") : null;

        AgentTask task = taskService.createTask(
                tenantId, userId, threadId, parentMessageId,
                request.modelIdentifier(), TaskExecutionMode.INLINE,
                config.getMaxIterations(), config.getWallClockSeconds(),
                config.getMaxToolCalls());

        taskService.startTask(task);

        AtomicInteger stepCounter = new AtomicInteger(0);
        Instant executionStart = Instant.now();

        StreamEvent.TaskStarted startedEvent = new StreamEvent.TaskStarted(
                task.getId(), "running",
                task.getExecutionMode().name().toLowerCase(Locale.ROOT));

        Flux<StreamEvent> innerStream = toolLoopOrchestrator.execute(
                request, route, adapter, context, dispatchFn);

        Flux<StreamEvent> intercepted = innerStream
                .doOnNext(event -> recordStep(task, stepCounter, event))
                .concatWith(Flux.defer(() -> {
                    taskService.completeTask(task);
                    long totalDuration = Instant.now().toEpochMilli()
                            - executionStart.toEpochMilli();
                    return Flux.just(new StreamEvent.TaskStateChange(
                            task.getId(), "completed", "natural_completion",
                            stepCounter.get(), totalDuration));
                }))
                .onErrorResume(error -> {
                    log.error("Agent task failed (id={}): {}",
                            task.getId(), error.getMessage());
                    taskService.failTask(task, error.getMessage());
                    long totalDuration = Instant.now().toEpochMilli()
                            - executionStart.toEpochMilli();
                    return Flux.just(new StreamEvent.TaskStateChange(
                            task.getId(), "failed", error.getMessage(),
                            stepCounter.get(), totalDuration));
                });

        return Flux.concat(Flux.just(startedEvent), intercepted);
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
            case StreamEvent.ToolResultEvent result -> {
                step.setResultSummary(result.content());
            }
            case StreamEvent.ContentDelta delta ->
                    step.setContent(delta.text());
            case StreamEvent.ThinkingDelta delta ->
                    step.setContent(delta.text());
            case StreamEvent.ApprovalRequired approval -> {
                step.setToolName(approval.toolName());
                step.setArgumentsSummary(approval.arguments());
                step.setStatus(TaskStepStatus.STARTED);
            }
            case StreamEvent.FinishEvent finish -> {
                if (finish.errorDetail() != null) {
                    step.setErrorDetail(finish.errorDetail());
                    step.setStatus(TaskStepStatus.FAILED);
                }
            }
            default -> {}
        }

        step.markCompleted();

        try {
            taskService.recordStep(step, task.getOwnerId());
        } catch (Exception e) {
            log.warn("Failed to record step {} for task {}: {}",
                    stepNum, task.getId(), e.getMessage());
        }

        if (stepType == TaskStepType.TOOL_CALL) {
            try {
                taskService.incrementToolCalls(task, 1);
            } catch (Exception e) {
                log.warn("Failed to increment tool calls for task {}: {}",
                        task.getId(), e.getMessage());
            }
        }
    }

    private static TaskStepType mapStepType(StreamEvent event) {
        return switch (event) {
            case StreamEvent.ThinkingDelta ignored -> TaskStepType.THINKING;
            case StreamEvent.ToolCallDelta delta ->
                    delta.name() != null ? TaskStepType.TOOL_CALL : null;
            case StreamEvent.ToolResultEvent ignored -> TaskStepType.TOOL_RESULT;
            case StreamEvent.ContentDelta ignored -> TaskStepType.CONTENT;
            case StreamEvent.ApprovalRequired ignored -> TaskStepType.APPROVAL_REQUEST;
            case StreamEvent.FinishEvent finish ->
                    finish.errorDetail() != null ? TaskStepType.ERROR : null;
            default -> null;
        };
    }
}
