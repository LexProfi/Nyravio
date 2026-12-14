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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.chat.ChatMessage;
import ai.evacortex.nyravio.chat.MessageRole;
import ai.evacortex.nyravio.chat.MessageService;
import java.time.Instant;
import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.FinishReason;
import ai.evacortex.nyravio.llm.LlmAdapter;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.StatusPhase;
import ai.evacortex.nyravio.llm.StreamEvent;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import ai.evacortex.nyravio.llm.ToolExecutionProperties;
import ai.evacortex.nyravio.llm.ToolLoopLimits;
import ai.evacortex.nyravio.llm.ToolLoopOrchestrator;
import java.util.List;
import java.util.Map;
import ai.evacortex.nyravio.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class AgentTaskOrchestratorTest {

    private static final String TENANT = "tenant-1";
    private static final String USER = "user-1";
    private static final String THREAD = "thread-1";

    @Mock private ToolLoopOrchestrator toolLoopOrchestrator;
    @Mock private AgentTaskService taskService;
    @Mock private AgentOrchestrationConfig config;
    @Mock private MessageService messageService;
    @Mock private InstanceIdentity instanceIdentity;

    private final ToolExecutionProperties toolProperties =
            new ToolExecutionProperties(64, 10, 30, 120);

    private AgentTaskOrchestrator orchestrator;
    private ToolDispatchContext context;
    private ChatCompletionRequest request;
    private LlmAdapter adapter;
    private ProviderRoute route;
    private ToolLoopOrchestrator.DispatchFunction dispatchFn;

    @BeforeEach
    void setUp() {
        TenantContext.set(TENANT);
        lenient().when(taskService.cancellationSignal(any(), any())).thenReturn(reactor.core.publisher.Mono.never());
        lenient().when(instanceIdentity.getInstanceId()).thenReturn("test-instance-1");

        orchestrator = new AgentTaskOrchestrator(
                toolLoopOrchestrator, taskService, config,
                toolProperties, messageService, instanceIdentity);

        context = new ToolDispatchContext(TENANT, USER, null, "corr-1", THREAD);
        request = new ChatCompletionRequest(
                "gpt-4o",
                List.of(new MessageEntry(LlmRole.USER, "Hello", null, null)),
                true, null, null, null, null, null, null, null,
                Map.of("chat_id", THREAD));
        adapter = mock(LlmAdapter.class);
        route = mock(ProviderRoute.class);
        dispatchFn = mock(ToolLoopOrchestrator.DispatchFunction.class);

        lenient().doAnswer(invocation -> {
            ((Runnable) invocation.getArgument(3)).run();
            return null;
        }).when(taskService).persistMessages(any(), any(), any(), any());

        lenient().when(config.getMaxIterations()).thenReturn(25);
        lenient().when(config.getWallClockSeconds()).thenReturn(300L);
        lenient().when(config.getMaxToolCalls()).thenReturn(50);

        lenient().when(messageService.createMessage(anyString(),
                anyString(), anyString(), any(MessageRole.class),
                any(), any(), any(), any(), any(), any(), any(),
                any(), any()))
                .thenReturn(new ChatMessage(THREAD, TENANT,
                        MessageRole.ASSISTANT, "stub", "text/plain"));
    }

    @AfterEach
    void clearContext() {
        orchestrator.shutdownLeaseScheduler();
        TenantContext.clear();
    }

    @Test
    void creatingPublisherDoesNotCreateOrStartTask() {
        orchestrator.execute(request, route, adapter, context, dispatchFn);
        org.mockito.Mockito.verifyNoInteractions(taskService, toolLoopOrchestrator);
    }

    @Test
    void secondSubscriptionCannotCreateAnotherTask() {
        stubTask();
        when(toolLoopOrchestrator.execute(any(), any(), any(), any(), any(), any()))
                .thenReturn(Flux.just(new StreamEvent.FinishEvent(FinishReason.STOP, null)));
        var execution = orchestrator.execute(request, route, adapter, context, dispatchFn);
        execution.collectList().block();
        StepVerifier.create(execution).expectError(IllegalStateException.class).verify();
        verify(taskService, org.mockito.Mockito.times(1)).createTask(any(), any(), any(), any(), any(), any(),
                org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void initializationFailureFailsCreatedTask() {
        AgentTask task = stubTask();
        when(toolLoopOrchestrator.execute(any(), any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("initialization failed"));
        StepVerifier.create(orchestrator.execute(request, route, adapter, context, dispatchFn))
                .expectNext(new StreamEvent.FinishEvent(FinishReason.ERROR, "Agent initialization failed"))
                .verifyComplete();
        verify(taskService).failInitialization(task, "Agent initialization failed");
    }

    private AgentTask stubTask() {
        AgentTask task = new AgentTask(TENANT, USER, THREAD, null, "gpt-4o",
                TaskExecutionMode.INLINE, 25, 300L, 50);
        when(taskService.createTask(anyString(), anyString(), anyString(),
                any(), anyString(), any(TaskExecutionMode.class),
                anyInt(), anyLong(), anyInt()))
                .thenReturn(task);
        when(taskService.startTask(any(AgentTask.class), anyString(), any(Instant.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        lenient().when(taskService.completeTask(any(AgentTask.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        lenient().when(taskService.failTask(any(AgentTask.class), anyString()))
                .thenAnswer(inv -> inv.getArgument(0));
        lenient().when(taskService.cancelTask(any(AgentTask.class), any()))
                .thenAnswer(inv -> inv.getArgument(0));
        lenient().when(taskService.recordStep(any(AgentTaskStep.class), anyString()))
                .thenAnswer(inv -> inv.getArgument(0));
        return task;
    }

    @Test
    void emitsTaskStartedThenInnerStreamThenTaskStateChange() {
        AgentTask task = stubTask();

        when(toolLoopOrchestrator.execute(any(), any(), any(), any(), any(), any()))
                .thenReturn(Flux.just(
                        new StreamEvent.ContentDelta("Hello"),
                        new StreamEvent.FinishEvent(FinishReason.STOP, null)));

        StepVerifier.create(orchestrator.execute(request, route, adapter, context, dispatchFn))
                .assertNext(event -> {
                    assertThat(event).isInstanceOf(StreamEvent.TaskStarted.class);
                    StreamEvent.TaskStarted ts = (StreamEvent.TaskStarted) event;
                    assertThat(ts.taskId()).isEqualTo(task.getId());
                    assertThat(ts.state()).isEqualTo("running");
                    assertThat(ts.mode()).isEqualTo("inline");
                })
                .assertNext(event ->
                        assertThat(event).isInstanceOf(StreamEvent.ContentDelta.class))
                .assertNext(event ->
                        assertThat(event).isInstanceOf(StreamEvent.FinishEvent.class))
                .assertNext(event ->
                        assertThat(event).isInstanceOf(StreamEvent.AgentParentResolved.class))
                .assertNext(event -> {
                    assertThat(event).isInstanceOf(StreamEvent.TaskStateChange.class);
                    StreamEvent.TaskStateChange tsc = (StreamEvent.TaskStateChange) event;
                    assertThat(tsc.taskId()).isEqualTo(task.getId());
                    assertThat(tsc.state()).isEqualTo("finalizing");
                    assertThat(tsc.reason()).isEqualTo("natural_completion");
                    assertThat(tsc.totalSteps()).isNotNull();
                    assertThat(tsc.totalDurationMs()).isNotNull();
                })
                .verifyComplete();

        verify(taskService).createTask(eq(TENANT), eq(USER), eq(THREAD),
                any(), eq("gpt-4o"), eq(TaskExecutionMode.INLINE),
                eq(25), eq(300L), eq(50));
        verify(taskService).startTask(any(), eq("test-instance-1"), any(Instant.class));
        // Task completion is deferred to ChatCompletionHandler persistence gate
        verify(taskService, never()).completeTask(any());
    }

    @Test
    void passesCorrectLimitsToToolLoop() {
        stubTask();

        ArgumentCaptor<ToolLoopLimits> limitsCaptor =
                ArgumentCaptor.forClass(ToolLoopLimits.class);

        when(toolLoopOrchestrator.execute(any(), any(), any(), any(), any(),
                limitsCaptor.capture()))
                .thenReturn(Flux.just(
                        new StreamEvent.ContentDelta("ok"),
                        new StreamEvent.FinishEvent(FinishReason.STOP, null)));

        StepVerifier.create(orchestrator.execute(request, route, adapter, context, dispatchFn))
                .expectNextCount(5)
                .verifyComplete();

        ToolLoopLimits limits = limitsCaptor.getValue();
        // maxIterations from AgentOrchestrationConfig (25)
        assertThat(limits.maxIterations()).isEqualTo(25);
        // maxCallsPerResponse from ToolExecutionProperties (64), NOT config.getMaxToolCalls (50)
        assertThat(limits.maxCallsPerResponse()).isEqualTo(64);
        // perCallTimeoutSeconds from ToolExecutionProperties (30)
        assertThat(limits.perCallTimeoutSeconds()).isEqualTo(30);
        // wallClockTimeoutSeconds from AgentOrchestrationConfig (300)
        assertThat(limits.wallClockTimeoutSeconds()).isEqualTo(300);
    }

    @Test
    void contentOnlyStreamDoesNotRecordSteps() {
        stubTask();

        when(toolLoopOrchestrator.execute(any(), any(), any(), any(), any(), any()))
                .thenReturn(Flux.just(
                        new StreamEvent.ContentDelta("Hi"),
                        new StreamEvent.FinishEvent(FinishReason.STOP, null)));

        StepVerifier.create(orchestrator.execute(request, route, adapter, context, dispatchFn))
                .expectNextCount(5)
                .verifyComplete();

        verify(taskService, never()).recordStep(
                any(AgentTaskStep.class), anyString());
    }

    @Test
    void handlesToolCallEventsAndRecordsSteps() {
        stubTask();

        when(toolLoopOrchestrator.execute(any(), any(), any(), any(), any(), any()))
                .thenReturn(Flux.just(
                        new StreamEvent.ToolCallDelta(0, "tc-1", "search", "{\"q\":\"test\"}"),
                        new StreamEvent.ToolResultEvent("tc-1", "Found 5 results"),
                        new StreamEvent.ContentDelta("Based on the search..."),
                        new StreamEvent.FinishEvent(FinishReason.STOP, null)));

        StepVerifier.create(orchestrator.execute(request, route, adapter, context, dispatchFn))
                .assertNext(e -> assertThat(e).isInstanceOf(StreamEvent.TaskStarted.class))
                .assertNext(e -> assertThat(e).isInstanceOf(StreamEvent.ToolCallDelta.class))
                .assertNext(e -> assertThat(e).isInstanceOf(StreamEvent.ToolResultEvent.class))
                .assertNext(e -> assertThat(e).isInstanceOf(StreamEvent.ContentDelta.class))
                .assertNext(e -> assertThat(e).isInstanceOf(StreamEvent.FinishEvent.class))
                .assertNext(e -> assertThat(e).isInstanceOf(StreamEvent.AgentParentResolved.class))
                .assertNext(e -> {
                    assertThat(e).isInstanceOf(StreamEvent.TaskStateChange.class);
                    StreamEvent.TaskStateChange tsc = (StreamEvent.TaskStateChange) e;
                    assertThat(tsc.state()).isEqualTo("finalizing");
                })
                .verifyComplete();

        verify(taskService).incrementToolCalls(any(), eq(1));

        ArgumentCaptor<AgentTaskStep> stepCaptor =
                ArgumentCaptor.forClass(AgentTaskStep.class);
        verify(taskService, atLeastOnce()).recordStep(
                stepCaptor.capture(), anyString());
        assertThat(stepCaptor.getAllValues().stream()
                .map(AgentTaskStep::getStepType).toList())
                .contains(TaskStepType.TOOL_CALL, TaskStepType.TOOL_RESULT);
    }

    @Test
    void handlesProviderError() {
        AgentTask task = stubTask();

        when(toolLoopOrchestrator.execute(any(), any(), any(), any(), any(), any()))
                .thenReturn(Flux.error(new RuntimeException("Provider crashed")));

        StepVerifier.create(orchestrator.execute(request, route, adapter, context, dispatchFn))
                .assertNext(e -> assertThat(e).isInstanceOf(StreamEvent.TaskStarted.class))
                .expectNextMatches(e -> e instanceof StreamEvent.FinishEvent finish
                        && finish.reason() == FinishReason.ERROR)
                .assertNext(e -> {
                    assertThat(e).isInstanceOf(StreamEvent.TaskStateChange.class);
                    StreamEvent.TaskStateChange tsc = (StreamEvent.TaskStateChange) e;
                    assertThat(tsc.state()).isEqualTo("failed");
                    assertThat(tsc.reason()).isEqualTo("Agent execution failed; inspect server-side diagnostics");
                })
                .verifyComplete();

        verify(taskService).failTask(eq(task), eq("Agent execution failed; inspect server-side diagnostics"));
    }

    @Test
    void emptyInnerStreamFailsWithoutSuccessfulCompletion() {
        AgentTask task = stubTask();

        when(toolLoopOrchestrator.execute(any(), any(), any(), any(), any(), any()))
                .thenReturn(Flux.empty());

        StepVerifier.create(orchestrator.execute(request, route, adapter, context, dispatchFn))
                .assertNext(e -> assertThat(e).isInstanceOf(StreamEvent.TaskStarted.class))
                .expectNext(new StreamEvent.FinishEvent(FinishReason.ERROR, "Incomplete provider response"))
                .assertNext(e -> assertThat(e).isInstanceOf(StreamEvent.AgentParentResolved.class))
                .assertNext(e -> {
                    assertThat(e).isInstanceOf(StreamEvent.TaskStateChange.class);
                    StreamEvent.TaskStateChange tsc = (StreamEvent.TaskStateChange) e;
                    assertThat(tsc.state()).isEqualTo("failed");
                })
                .verifyComplete();

        verify(taskService).failTask(task, "provider_execution_failed");
        verify(taskService, never()).completeTask(any());
    }

    @Test
    void thinkingAndContentDeltasDoNotRecordSteps() {
        stubTask();

        when(toolLoopOrchestrator.execute(any(), any(), any(), any(), any(), any()))
                .thenReturn(Flux.just(
                        new StreamEvent.ThinkingDelta("Let me think..."),
                        new StreamEvent.ContentDelta("Answer"),
                        new StreamEvent.FinishEvent(FinishReason.STOP, null)));

        StepVerifier.create(orchestrator.execute(request, route, adapter, context, dispatchFn))
                .expectNextCount(6)
                .verifyComplete();

        verify(taskService, never()).recordStep(
                any(AgentTaskStep.class), anyString());
    }

    @Test
    void producesIntermediateMessagesForToolCallIteration() {
        stubTask();

        when(toolLoopOrchestrator.execute(any(), any(), any(), any(), any(), any()))
                .thenReturn(Flux.just(
                        new StreamEvent.ToolCallDelta(0, "tc-1", "search",
                                "{\"q\":\"test\"}"),
                        new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null),
                        new StreamEvent.ToolResultEvent("tc-1", "5 results"),
                        new StreamEvent.StatusEvent(null, "tool_execution",
                                "Tool execution completed",
                                StatusPhase.COMPLETED),
                        new StreamEvent.ContentDelta("Based on search..."),
                        new StreamEvent.FinishEvent(FinishReason.STOP, null)));

        StepVerifier.create(orchestrator.execute(request, route, adapter, context, dispatchFn))
                .expectNextCount(9)
                .verifyComplete();

        ArgumentCaptor<MessageRole> roleCaptor =
                ArgumentCaptor.forClass(MessageRole.class);
        verify(messageService, atLeastOnce()).createMessage(
                eq(THREAD), eq(TENANT), eq(USER),
                roleCaptor.capture(), any(), isNull(),
                any(), any(), any(), isNull(),
                any(), any(), anyString());

        assertThat(roleCaptor.getAllValues())
                .contains(MessageRole.ASSISTANT, MessageRole.TOOL);
    }

    @Test
    void producesFailureMessageOnError() {
        stubTask();

        when(toolLoopOrchestrator.execute(any(), any(), any(), any(), any(), any()))
                .thenReturn(Flux.error(
                        new RuntimeException("Provider crashed")));

        StepVerifier.create(orchestrator.execute(request, route, adapter, context, dispatchFn))
                .expectNextCount(3)
                .verifyComplete();

        ArgumentCaptor<String> contentCaptor =
                ArgumentCaptor.forClass(String.class);
        verify(messageService).createMessage(
                eq(THREAD), eq(TENANT), eq(USER),
                eq(MessageRole.ASSISTANT),
                contentCaptor.capture(), isNull(),
                isNull(), isNull(), isNull(), isNull(),
                eq("gpt-4o"), isNull(), anyString());

        assertThat(contentCaptor.getValue())
                .contains("Task failed")
                .contains("Agent execution failed; inspect server-side diagnostics");
    }

    @Test
    void enrichesRequestWithAgentTaskId() {
        stubTask();

        ArgumentCaptor<ChatCompletionRequest> requestCaptor =
                ArgumentCaptor.forClass(ChatCompletionRequest.class);

        when(toolLoopOrchestrator.execute(
                requestCaptor.capture(), any(), any(), any(), any(), any()))
                .thenReturn(Flux.just(
                        new StreamEvent.FinishEvent(FinishReason.STOP, null)));

        StepVerifier.create(orchestrator.execute(request, route, adapter, context, dispatchFn))
                .expectNextCount(4)
                .verifyComplete();

        ChatCompletionRequest captured = requestCaptor.getValue();
        assertThat(captured.auxiliaryFields())
                .containsKey("agent_task_id");
        assertThat(captured.auxiliaryFields().get("chat_id"))
                .isEqualTo(THREAD);
    }

    @Test
    void cancellationUpdatesTaskStateAndPersistsMessage() {
        AgentTask task = stubTask();
        lenient().when(taskService.cancelTask(any(AgentTask.class), anyString()))
                .thenAnswer(inv -> inv.getArgument(0));

        Flux<StreamEvent> slowStream = Flux.just(
                new StreamEvent.ContentDelta("partial"),
                new StreamEvent.ContentDelta("response"));

        when(toolLoopOrchestrator.execute(any(), any(), any(), any(), any(), any()))
                .thenReturn(slowStream);

        StepVerifier.create(
                        orchestrator.execute(request, route, adapter,
                                context, dispatchFn).take(2))
                .expectNextCount(2)
                .verifyComplete();

        verify(taskService).cancelTask(eq(task), eq("Stream cancelled"));

        ArgumentCaptor<String> contentCaptor =
                ArgumentCaptor.forClass(String.class);
        verify(messageService).createMessage(
                eq(THREAD), eq(TENANT), eq(USER),
                eq(MessageRole.ASSISTANT),
                contentCaptor.capture(), isNull(),
                isNull(), isNull(), isNull(), isNull(),
                eq("gpt-4o"), isNull(), anyString());

        assertThat(contentCaptor.getValue())
                .contains("Task cancelled");
    }

    @Test
    void errorAfterPartialEventsPersistsFailureMessage() {
        stubTask();

        when(toolLoopOrchestrator.execute(any(), any(), any(), any(), any(), any()))
                .thenReturn(Flux.just(
                                (StreamEvent) new StreamEvent.ContentDelta(
                                        "partial"))
                        .concatWith(Flux.error(
                                new RuntimeException("Mid-stream error"))));

        StepVerifier.create(orchestrator.execute(request, route, adapter,
                        context, dispatchFn))
                .assertNext(e -> assertThat(e)
                        .isInstanceOf(StreamEvent.TaskStarted.class))
                .assertNext(e -> assertThat(e)
                        .isInstanceOf(StreamEvent.ContentDelta.class))
                .expectNextMatches(e -> e instanceof StreamEvent.FinishEvent finish
                        && finish.reason() == FinishReason.ERROR)
                .assertNext(e -> {
                    assertThat(e).isInstanceOf(
                            StreamEvent.TaskStateChange.class);
                    StreamEvent.TaskStateChange tsc =
                            (StreamEvent.TaskStateChange) e;
                    assertThat(tsc.state()).isEqualTo("failed");
                    assertThat(tsc.reason())
                            .isEqualTo("Agent execution failed; inspect server-side diagnostics");
                })
                .verifyComplete();

        verify(taskService).failTask(any(), eq("Agent execution failed; inspect server-side diagnostics"));

        ArgumentCaptor<String> contentCaptor =
                ArgumentCaptor.forClass(String.class);
        verify(messageService).createMessage(
                eq(THREAD), eq(TENANT), eq(USER),
                eq(MessageRole.ASSISTANT),
                contentCaptor.capture(), isNull(),
                isNull(), isNull(), isNull(), isNull(),
                eq("gpt-4o"), isNull(), anyString());
        assertThat(contentCaptor.getValue())
                .contains("Task failed")
                .contains("Agent execution failed; inspect server-side diagnostics");
    }

    @Test
    void requestWithNullAuxiliaryFieldsDoesNotThrow() {
        stubTask();

        ChatCompletionRequest nullAuxRequest =
                new ChatCompletionRequest(
                        "gpt-4o",
                        List.of(new MessageEntry(LlmRole.USER,
                                "Hello", null, null)),
                        true, null, null, null, null, null,
                        null, null, null);

        when(toolLoopOrchestrator.execute(any(), any(), any(),
                any(), any(), any()))
                .thenReturn(Flux.just(
                        new StreamEvent.FinishEvent(
                                FinishReason.STOP, null)));

        StepVerifier.create(orchestrator.execute(
                        nullAuxRequest, route, adapter,
                        context, dispatchFn))
                .assertNext(e -> assertThat(e)
                        .isInstanceOf(StreamEvent.TaskStarted.class))
                .assertNext(e -> assertThat(e)
                        .isInstanceOf(StreamEvent.FinishEvent.class))
                .assertNext(e -> assertThat(e)
                        .isInstanceOf(StreamEvent.AgentParentResolved.class))
                .assertNext(e -> assertThat(e)
                        .isInstanceOf(
                                StreamEvent.TaskStateChange.class))
                .verifyComplete();

        ArgumentCaptor<ChatCompletionRequest> requestCaptor =
                ArgumentCaptor.forClass(ChatCompletionRequest.class);
        verify(toolLoopOrchestrator).execute(
                requestCaptor.capture(), any(), any(), any(), any(), any());
        assertThat(requestCaptor.getValue().auxiliaryFields())
                .containsKey("agent_task_id");
    }

    @Test
    void approvalRequestStepRecordedAsStarted() {
        stubTask();

        when(toolLoopOrchestrator.execute(any(), any(), any(),
                any(), any(), any()))
                .thenReturn(Flux.just(
                        new StreamEvent.ApprovalRequired(
                                "apr-1", "execute_code",
                                "Run code", "{}",
                                "my-server", true),
                        new StreamEvent.FinishEvent(
                                FinishReason.STOP, null)));

        StepVerifier.create(orchestrator.execute(
                        request, route, adapter, context, dispatchFn))
                .expectNextCount(5)
                .verifyComplete();

        ArgumentCaptor<AgentTaskStep> stepCaptor =
                ArgumentCaptor.forClass(AgentTaskStep.class);
        verify(taskService, atLeastOnce()).recordStep(
                stepCaptor.capture(), anyString());

        AgentTaskStep approvalStep = stepCaptor.getAllValues().stream()
                .filter(s -> s.getStepType()
                        == TaskStepType.APPROVAL_REQUEST)
                .findFirst().orElseThrow();
        assertThat(approvalStep.getStatus())
                .isEqualTo(TaskStepStatus.STARTED);
        assertThat(approvalStep.getToolName())
                .isEqualTo("execute_code");
    }

    @Test
    void iterationCompleteIncrementsIterationCount() {
        AgentTask task = stubTask();

        when(toolLoopOrchestrator.execute(any(), any(), any(), any(), any(), any()))
                .thenReturn(Flux.just(
                        new StreamEvent.IterationComplete(0),
                        new StreamEvent.IterationComplete(1),
                        new StreamEvent.ContentDelta("result"),
                        new StreamEvent.FinishEvent(FinishReason.STOP, null)));

        StepVerifier.create(orchestrator.execute(request, route, adapter, context, dispatchFn))
                .expectNextCount(7)
                .verifyComplete();

        verify(taskService, org.mockito.Mockito.times(2))
                .incrementIterationCount(eq(task));
    }

    @Test
    void usageReportTracksTokenUsage() {
        AgentTask task = stubTask();

        when(toolLoopOrchestrator.execute(any(), any(), any(), any(), any(), any()))
                .thenReturn(Flux.just(
                        new StreamEvent.ContentDelta("text"),
                        new StreamEvent.UsageReport(100, 50, null, null, null),
                        new StreamEvent.FinishEvent(FinishReason.STOP, null)));

        StepVerifier.create(orchestrator.execute(request, route, adapter, context, dispatchFn))
                .expectNextCount(6)
                .verifyComplete();

        verify(taskService).addTokenUsage(eq(task), eq(100), eq(50));
    }

    @Test
    void toolCallPersistenceFailureCausesTaskFailed() {
        AgentTask task = stubTask();

        // Make intermediate message persistence fail when creating
        // the ASSISTANT tool-call message
        when(messageService.createMessage(anyString(), anyString(),
                anyString(), eq(MessageRole.ASSISTANT), any(), isNull(),
                any(), any(), any(), isNull(), any(), any(), anyString()))
                .thenThrow(new RuntimeException("DB down"));

        when(toolLoopOrchestrator.execute(any(), any(), any(), any(), any(), any()))
                .thenReturn(Flux.just(
                        new StreamEvent.ToolCallDelta(0, "tc-1", "search",
                                "{\"q\":\"test\"}"),
                        new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null),
                        new StreamEvent.ToolResultEvent("tc-1", "5 results"),
                        new StreamEvent.StatusEvent(null, "tool_execution",
                                "Tool execution completed",
                                StatusPhase.COMPLETED),
                        new StreamEvent.ContentDelta("Based on search..."),
                        new StreamEvent.FinishEvent(FinishReason.STOP, null)));

        StepVerifier.create(orchestrator.execute(request, route, adapter, context, dispatchFn))
                .assertNext(e -> assertThat(e).isInstanceOf(StreamEvent.TaskStarted.class))
                // Inner stream events pass through
                .thenConsumeWhile(e -> !(e instanceof StreamEvent.AgentParentResolved))
                .assertNext(e -> assertThat(e).isInstanceOf(StreamEvent.AgentParentResolved.class))
                .assertNext(e -> {
                    assertThat(e).isInstanceOf(StreamEvent.TaskStateChange.class);
                    StreamEvent.TaskStateChange tsc = (StreamEvent.TaskStateChange) e;
                    assertThat(tsc.state()).isEqualTo("failed");
                    assertThat(tsc.reason()).contains("Incomplete transcript");
                })
                .verifyComplete();

        verify(taskService).failTask(eq(task),
                eq("Incomplete transcript: intermediate message persistence failed"));
        verify(taskService, never()).completeTask(any());
    }

    @Test
    void toolResultPersistenceFailureCausesTaskFailed() {
        AgentTask task = stubTask();

        // ASSISTANT tool-call message succeeds
        ChatMessage assistantMsg = new ChatMessage(THREAD, TENANT,
                MessageRole.ASSISTANT, "stub", "text/plain");
        when(messageService.createMessage(anyString(), anyString(),
                anyString(), eq(MessageRole.ASSISTANT), any(), isNull(),
                any(), any(), any(), isNull(), any(), any(), anyString()))
                .thenReturn(assistantMsg);
        // TOOL result message fails
        when(messageService.createMessage(anyString(), anyString(),
                anyString(), eq(MessageRole.TOOL), any(), isNull(),
                any(), any(), any(), isNull(), any(), any(), anyString()))
                .thenThrow(new RuntimeException("DB down"));

        when(toolLoopOrchestrator.execute(any(), any(), any(), any(), any(), any()))
                .thenReturn(Flux.just(
                        new StreamEvent.ToolCallDelta(0, "tc-1", "search",
                                "{\"q\":\"test\"}"),
                        new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null),
                        new StreamEvent.ToolResultEvent("tc-1", "5 results"),
                        new StreamEvent.StatusEvent(null, "tool_execution",
                                "Tool execution completed",
                                StatusPhase.COMPLETED),
                        new StreamEvent.ContentDelta("Based on search..."),
                        new StreamEvent.FinishEvent(FinishReason.STOP, null)));

        StepVerifier.create(orchestrator.execute(request, route, adapter, context, dispatchFn))
                .assertNext(e -> assertThat(e).isInstanceOf(StreamEvent.TaskStarted.class))
                .thenConsumeWhile(e -> !(e instanceof StreamEvent.AgentParentResolved))
                .assertNext(e -> assertThat(e).isInstanceOf(StreamEvent.AgentParentResolved.class))
                .assertNext(e -> {
                    assertThat(e).isInstanceOf(StreamEvent.TaskStateChange.class);
                    StreamEvent.TaskStateChange tsc = (StreamEvent.TaskStateChange) e;
                    assertThat(tsc.state()).isEqualTo("failed");
                    assertThat(tsc.reason()).contains("Incomplete transcript");
                })
                .verifyComplete();

        verify(taskService).failTask(eq(task),
                eq("Incomplete transcript: intermediate message persistence failed"));
        verify(taskService, never()).completeTask(any());
    }

    @Test
    void successfulMultiIterationTaskReachesFinalizingState() {
        stubTask();

        when(toolLoopOrchestrator.execute(any(), any(), any(), any(), any(), any()))
                .thenReturn(Flux.just(
                        // First tool iteration
                        new StreamEvent.ToolCallDelta(0, "tc-1", "search",
                                "{\"q\":\"test\"}"),
                        new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null),
                        new StreamEvent.ToolResultEvent("tc-1", "5 results"),
                        new StreamEvent.StatusEvent(null, "tool_execution",
                                "Tool execution completed",
                                StatusPhase.COMPLETED),
                        new StreamEvent.IterationComplete(0),
                        // Second tool iteration
                        new StreamEvent.ToolCallDelta(0, "tc-2", "fetch",
                                "{\"url\":\"http://example.com\"}"),
                        new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null),
                        new StreamEvent.ToolResultEvent("tc-2", "page content"),
                        new StreamEvent.StatusEvent(null, "tool_execution",
                                "Tool execution completed",
                                StatusPhase.COMPLETED),
                        new StreamEvent.IterationComplete(1),
                        // Final answer
                        new StreamEvent.ContentDelta("Here are the results..."),
                        new StreamEvent.FinishEvent(FinishReason.STOP, null)));

        StepVerifier.create(orchestrator.execute(request, route, adapter, context, dispatchFn))
                .assertNext(e -> assertThat(e).isInstanceOf(StreamEvent.TaskStarted.class))
                // Consume all inner events
                .thenConsumeWhile(e -> !(e instanceof StreamEvent.AgentParentResolved))
                .assertNext(e -> assertThat(e).isInstanceOf(StreamEvent.AgentParentResolved.class))
                .assertNext(e -> {
                    assertThat(e).isInstanceOf(StreamEvent.TaskStateChange.class);
                    StreamEvent.TaskStateChange tsc = (StreamEvent.TaskStateChange) e;
                    assertThat(tsc.state()).isEqualTo("finalizing");
                    assertThat(tsc.reason()).isEqualTo("natural_completion");
                })
                .verifyComplete();

        // Task completion is deferred — not called here
        verify(taskService, never()).completeTask(any());
    }

    @Test
    void limitReachedRecordsStepWithContent() {
        stubTask();

        when(toolLoopOrchestrator.execute(any(), any(), any(), any(), any(), any()))
                .thenReturn(Flux.just(
                        new StreamEvent.FinishEvent(
                                FinishReason.LIMIT_REACHED,
                                "Iteration limit reached (25)")));

        StepVerifier.create(orchestrator.execute(request, route, adapter, context, dispatchFn))
                .assertNext(event -> assertThat(event)
                        .isInstanceOf(StreamEvent.TaskStarted.class))
                .assertNext(event -> assertThat(event)
                        .isInstanceOf(StreamEvent.FinishEvent.class))
                .assertNext(event -> assertThat(event)
                        .isInstanceOf(StreamEvent.AgentParentResolved.class))
                .assertNext(event -> {
                    assertThat(event).isInstanceOf(StreamEvent.TaskStateChange.class);
                    var state = (StreamEvent.TaskStateChange) event;
                    assertThat(state.state()).isEqualTo("failed");
                    assertThat(state.reason()).isEqualTo("execution_limit_reached");
                })
                .verifyComplete();
        verify(taskService).failTask(any(), eq("execution_limit_reached"));
        verify(taskService, never()).completeTask(any());

        ArgumentCaptor<AgentTaskStep> stepCaptor =
                ArgumentCaptor.forClass(AgentTaskStep.class);
        verify(taskService, atLeastOnce()).recordStep(
                stepCaptor.capture(), anyString());

        AgentTaskStep limitStep = stepCaptor.getAllValues().stream()
                .filter(s -> s.getStepType() == TaskStepType.LIMIT_REACHED)
                .findFirst().orElseThrow();
        assertThat(limitStep.getContent())
                .isEqualTo("Iteration limit reached (25)");
        assertThat(limitStep.getErrorDetail()).isNull();
    }
}
