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
package ai.evacortex.nyravio.llm;

import static org.assertj.core.api.Assertions.assertThat;

import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tool.BuiltInToolRegistry;
import ai.evacortex.nyravio.tool.DefaultToolDispatcher;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

class ToolLoopOrchestratorTest {

    private static final Duration BLOCK_TIMEOUT =
            Duration.ofSeconds(5);

    private static final Duration EXTENDED_BLOCK_TIMEOUT =
            Duration.ofSeconds(10);

    @BeforeEach
    void setTenantContext() {
        TenantContext.set("test-tenant");
    }

    @AfterEach
    void clearTenantContext() {
        TenantContext.clear();
    }

    @Test
    void refusalAfterToolDeltaIsTerminalAndDoesNotExecute() {
        var turns = new AtomicInteger();
        var loop = new ToolLoopOrchestrator((call, context) -> {
            throw new AssertionError("Refused call executed");
        }, new ToolExecutionProperties(5, 5, 10, 120));
        var filtered = new StreamEvent.FinishEvent(FinishReason.CONTENT_FILTER, null);
        var result = loop.execute(minimalRequest(), null, null, minimalContext(), (request, route, adapter) -> {
            turns.incrementAndGet();
            return Flux.just(new StreamEvent.ValidatedToolsEvent(Set.of("fn")),
                    new StreamEvent.ToolCallDelta(0, "id", "fn", "{}"), filtered);
        }).ofType(StreamEvent.FinishEvent.class).collectList().block(BLOCK_TIMEOUT);
        assertThat(result).containsExactly(filtered);
        assertThat(turns.get()).isOne();
    }

    @Test
    void activeAnswerOutlivesToolWindow() {
        var loop = defaultOrchestrator();
        var delta = new StreamEvent.ContentDelta("<p>html</p>");
        var finish = new StreamEvent.FinishEvent(FinishReason.STOP, null);
        reactor.test.StepVerifier.withVirtualTime(() -> loop.execute(minimalRequest(), null, null,
                        minimalContext(), (request, route, adapter) -> Flux.interval(Duration.ofSeconds(50))
                                .take(3).map(i -> (StreamEvent) delta).concatWithValues(finish)))
                .thenAwait(Duration.ofSeconds(151))
                .expectNext(delta, delta, delta, new StreamEvent.UsageReport(null, null, null, null, null, 0), finish)
                .verifyComplete();
    }

    @Test
    void sequentialToolsDoNotResetGenerationBudgetOrTruncateFinalText() {
        var calls = new AtomicInteger();
        var turns = new AtomicInteger();
        ToolDispatcher dispatcher = (call, context) -> {
            calls.incrementAndGet();
            return CompletableFuture.completedFuture(new ToolCallResult.Success(
                    call.toolCallId(), call.name(), "ok"));
        };
        var loop = new ToolLoopOrchestrator(dispatcher, new ToolExecutionProperties(5, 5, 10, 120),
                new CompletionProperties(0, 0, 0, 0, 0, 180));
        var delta = new StreamEvent.ContentDelta("more");
        reactor.test.StepVerifier.withVirtualTime(() -> loop.execute(minimalRequest(), null, null,
                minimalContext(), (request, route, adapter) -> {
                    int turn = turns.incrementAndGet();
                    if (turn <= 2) {
                        return Flux.<StreamEvent>just(new StreamEvent.ValidatedToolsEvent(Set.of("fn")),
                                new StreamEvent.ToolCallDelta(0, "call-" + turn, "fn", "{}"),
                                new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null))
                                .delaySubscription(Duration.ofSeconds(10));
                    }
                    return Flux.interval(Duration.ofSeconds(45)).map(i -> delta);
                }).filter(event -> event instanceof StreamEvent.ContentDelta
                        || event instanceof StreamEvent.FinishEvent f && f.reason() != FinishReason.TOOL_CALL))
                .thenAwait(Duration.ofSeconds(181))
                .expectNext(delta, delta, delta,
                        new StreamEvent.FinishEvent(FinishReason.LIMIT_REACHED, "Execution deadline exceeded"))
                .expectComplete().verify(Duration.ofSeconds(5));
        assertThat(calls).hasValue(2);
        assertThat(turns).hasValue(3);
    }

    @Test
    void continuousProviderOutputCannotExtendExecutionDeadline() throws Exception {
        var cancelled = new java.util.concurrent.CountDownLatch(1);
        var loop = defaultOrchestrator();
        reactor.test.StepVerifier.create(loop.execute(minimalRequest(), null, null,
                minimalContext(), (request, route, adapter) -> Flux.interval(Duration.ofMillis(100))
                        .map(ignored -> (StreamEvent) new StreamEvent.ContentDelta("x"))
                        .doOnCancel(cancelled::countDown), new ToolLoopLimits(5, 5, 10, 1)))
                .thenConsumeWhile(event -> event instanceof StreamEvent.ContentDelta)
                .expectNextMatches(event -> event instanceof StreamEvent.FinishEvent finish
                        && finish.reason() == FinishReason.LIMIT_REACHED)
                .verifyComplete();
        assertThat(cancelled.await(2, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void serializeToolCallsForHistory_singleCall() {
        List<AccumulatedToolCall> calls = List.of(
                new AccumulatedToolCall(0, "call_1", "get_weather",
                        "{\"city\":\"NYC\"}"));

        String json = ToolLoopOrchestrator
                .serializeToolCallsForHistory(calls);

        assertThat(json).isEqualTo(
                "[{\"id\":\"call_1\",\"type\":\"function\","
                + "\"function\":{\"name\":\"get_weather\","
                + "\"arguments\":\"{\\\"city\\\":\\\"NYC\\\"}\"}}]");
    }

    @Test
    void serializeToolCallsForHistory_multipleCalls() {
        List<AccumulatedToolCall> calls = List.of(
                new AccumulatedToolCall(0, "c1", "fn_a", "{}"),
                new AccumulatedToolCall(1, "c2", "fn_b",
                        "{\"x\":1}"));

        String json = ToolLoopOrchestrator
                .serializeToolCallsForHistory(calls);

        assertThat(json).startsWith("[{").endsWith("}]");
        assertThat(json).contains("\"fn_a\"");
        assertThat(json).contains("\"fn_b\"");
        assertThat(json).contains("},{");
    }

    @Test
    void serializeToolCallsForHistory_escapesSpecialChars() {
        List<AccumulatedToolCall> calls = List.of(
                new AccumulatedToolCall(0, "c1", "fn",
                        "{\"msg\":\"hello\nworld\"}"));

        String json = ToolLoopOrchestrator
                .serializeToolCallsForHistory(calls);

        assertThat(json).contains("hello\\nworld");
        assertThat(json).contains("\\\"msg\\\"");
    }

    @Test
    void serializeToolCallsForHistory_escapesControlChars() {
        List<AccumulatedToolCall> calls = List.of(
                new AccumulatedToolCall(0, "c1", "fn",
                        "{\"\u0001val\u0002\"}"));

        String json = ToolLoopOrchestrator
                .serializeToolCallsForHistory(calls);

        assertThat(json).contains("\\u0001");
        assertThat(json).contains("\\u0002");
        assertThat(json).doesNotContain("\u0001");
        assertThat(json).doesNotContain("\u0002");
    }

    @Test
    void serializeToolCallsForHistory_emptyList() {
        String json = ToolLoopOrchestrator
                .serializeToolCallsForHistory(List.of());

        assertThat(json).isEqualTo("[]");
    }

    @Test
    void serializeToolCallsForHistory_normalizesEmptyArguments() {
        String json = ToolLoopOrchestrator.serializeToolCallsForHistory(
                List.of(new AccumulatedToolCall(0, "id", "no_args", "")));
        assertThat(json).contains("\"arguments\":\"{}\"");
    }

    @Test
    void serializeToolCallsForHistory_normalizesNullArguments() {
        String json = ToolLoopOrchestrator.serializeToolCallsForHistory(
                List.of(new AccumulatedToolCall(0, "id", "no_args", null)));
        assertThat(json).contains("\"arguments\":\"{}\"");
    }

    @Test
    void serializeToolCallsForHistory_nullToolCallId() {
        List<AccumulatedToolCall> calls = List.of(
                new AccumulatedToolCall(0, null, "fn", "{}"));

        String json = ToolLoopOrchestrator
                .serializeToolCallsForHistory(calls);

        assertThat(json).contains("\"id\":\"\"");
    }

    @Test
    void buildFollowUpRequest_preservesOriginalFields() {
        ChatCompletionRequest original = minimalRequest();
        List<AccumulatedToolCall> calls = List.of(
                new AccumulatedToolCall(0, "c1", "fn", "{}"));
        List<ToolCallResult> results = List.of(
                new ToolCallResult.Success("c1", "fn", "result"));

        ChatCompletionRequest followUp = defaultOrchestrator()
                .buildFollowUpRequest(original, calls, results);

        assertThat(followUp.modelIdentifier())
                .isEqualTo(original.modelIdentifier());
        assertThat(followUp.streaming())
                .isEqualTo(original.streaming());
        assertThat(followUp.samplingParameters())
                .isEqualTo(original.samplingParameters());
    }

    @Test
    void buildFollowUpRequest_addsAssistantAndToolMessages() {
        ChatCompletionRequest original = minimalRequest();
        List<AccumulatedToolCall> calls = List.of(
                new AccumulatedToolCall(0, "c1", "fn", "{}"));
        List<ToolCallResult> results = List.of(
                new ToolCallResult.Success("c1", "fn", "output"));

        ChatCompletionRequest followUp = defaultOrchestrator()
                .buildFollowUpRequest(original, calls, results);

        assertThat(followUp.messages()).hasSize(3);
        assertThat(followUp.messages().get(0).role())
                .isEqualTo(LlmRole.USER);
        assertThat(followUp.messages().get(1).role())
                .isEqualTo(LlmRole.ASSISTANT);
        assertThat(followUp.messages().get(1).toolCalls())
                .isNotNull();
        assertThat(followUp.messages().get(2).role())
                .isEqualTo(LlmRole.TOOL);
        assertThat(followUp.messages().get(2).content())
                .isEqualTo("output");
        assertThat(followUp.messages().get(2).toolCallId())
                .isEqualTo("c1");
    }

    @Test
    void sideEffectAckProducesMatchingToolResult() {
        ChatCompletionRequest original = minimalRequest();
        List<AccumulatedToolCall> calls = List.of(
                new AccumulatedToolCall(0, "memory-1", "remember", "{}"));
        List<ToolCallResult> results = List.of(
                new ToolCallResult.SideEffectAck("memory-1", "remember"));

        ChatCompletionRequest followUp = defaultOrchestrator()
                .buildFollowUpRequest(original, calls, results);

        assertThat(followUp.messages()).hasSize(3);
        assertThat(followUp.messages().get(2).role()).isEqualTo(LlmRole.TOOL);
        assertThat(followUp.messages().get(2).toolCallId()).isEqualTo("memory-1");
    }

    @Test
    void buildFollowUpRequest_failureResultHasErrorPrefix() {
        ChatCompletionRequest original = minimalRequest();
        List<AccumulatedToolCall> calls = List.of(
                new AccumulatedToolCall(0, "c1", "fn", "{}"));
        List<ToolCallResult> results = List.of(
                new ToolCallResult.Failure("c1", "fn",
                        "not found"));

        ChatCompletionRequest followUp = defaultOrchestrator()
                .buildFollowUpRequest(original, calls, results);

        MessageEntry toolMsg = followUp.messages().get(
                followUp.messages().size() - 1);
        assertThat(toolMsg.content()).isEqualTo("Error: not found");
    }

    @Test
    void buildFollowUpRequest_multipleToolResults() {
        ChatCompletionRequest original = minimalRequest();
        List<AccumulatedToolCall> calls = List.of(
                new AccumulatedToolCall(0, "c1", "fn_a", "{}"),
                new AccumulatedToolCall(1, "c2", "fn_b", "{}"));
        List<ToolCallResult> results = List.of(
                new ToolCallResult.Success("c1", "fn_a", "res_a"),
                new ToolCallResult.Failure("c2", "fn_b", "err_b"));

        ChatCompletionRequest followUp = defaultOrchestrator()
                .buildFollowUpRequest(original, calls, results);

        assertThat(followUp.messages()).hasSize(4);
        assertThat(followUp.messages().get(2).content())
                .isEqualTo("res_a");
        assertThat(followUp.messages().get(3).content())
                .isEqualTo("Error: err_b");
    }

    @Test
    void coldToolLoopStartsWallClockBudgetOnlyAtSubscription() throws Exception {
        AtomicInteger providerCalls = new AtomicInteger();
        AtomicInteger toolExecutions = new AtomicInteger();
        ToolDispatcher dispatcher = (call, ctx) -> {
            toolExecutions.incrementAndGet();
            return CompletableFuture.completedFuture(new ToolCallResult.Success(
                    call.toolCallId(), call.name(), "ok"));
        };
        ToolLoopOrchestrator orchestrator = new ToolLoopOrchestrator(dispatcher,
                new ToolExecutionProperties(64, 10, 30, 1));

        Flux<StreamEvent> prepared = orchestrator.execute(minimalRequest(),
                null, null, minimalContext(), (req, rt, adapter) -> {
                    int turn = providerCalls.getAndIncrement();
                    if (turn == 0) {
                        return Flux.just(
                                new StreamEvent.ValidatedToolsEvent(Set.of("read")),
                                new StreamEvent.ToolCallDelta(
                                0, "c1", "read", "{}"),
                                new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null));
                    }
                    return Flux.just(new StreamEvent.FinishEvent(
                            FinishReason.STOP, null));
                });
        assertThat(providerCalls.get()).isZero();
        Thread.sleep(1250);
        List<StreamEvent> events = prepared.collectList().block(EXTENDED_BLOCK_TIMEOUT);

        assertThat(providerCalls.get()).isEqualTo(2);
        assertThat(toolExecutions.get()).isEqualTo(1);
        assertThat(events.get(events.size() - 1)).isEqualTo(
                new StreamEvent.FinishEvent(FinishReason.STOP, null));
    }

    @Test
    void secondSubscriptionCannotReplaySideEffectingToolLoop() {
        AtomicInteger providerCalls = new AtomicInteger();
        AtomicInteger sideEffects = new AtomicInteger();
        ToolDispatcher dispatcher = (call, ctx) -> {
            sideEffects.incrementAndGet();
            return CompletableFuture.completedFuture(new ToolCallResult.Success(
                    call.toolCallId(), call.name(), "done"));
        };
        ToolLoopOrchestrator orchestrator = new ToolLoopOrchestrator(
                dispatcher, defaultProperties());
        Flux<StreamEvent> once = orchestrator.execute(minimalRequest(),
                null, null, minimalContext(), (req, rt, adapter) -> {
                    if (providerCalls.getAndIncrement() == 0) {
                        return Flux.just(
                                new StreamEvent.ValidatedToolsEvent(Set.of("write")),
                                new StreamEvent.ToolCallDelta(
                                0, "side-effect", "write", "{}"),
                                new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null));
                    }
                    return Flux.just(new StreamEvent.FinishEvent(FinishReason.STOP, null));
                });

        assertThat(once.collectList().block(BLOCK_TIMEOUT)).isNotEmpty();
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> once.collectList().block(BLOCK_TIMEOUT))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("single-use");
        assertThat(providerCalls.get()).isEqualTo(2);
        assertThat(sideEffects.get()).isEqualTo(1);
    }

    @Test
    void toolExceptionsDoNotLeakConnectorSecretsToToolResults() {
        for (boolean asynchronous : List.of(false, true)) {
            ToolDispatcher dispatcher = (call, ctx) -> {
                if (asynchronous) {
                    return CompletableFuture.failedFuture(new IllegalStateException(
                            "postgres://internal:password=DO_NOT_LEAK"));
                }
                throw new IllegalStateException(
                        "postgres://internal:password=DO_NOT_LEAK");
            };
            ToolLoopOrchestrator orchestrator = new ToolLoopOrchestrator(
                    dispatcher, defaultProperties());
            AtomicInteger turn = new AtomicInteger();
            List<StreamEvent> events = orchestrator.execute(minimalRequest(),
                    null, null, minimalContext(), (req, rt, adapter) -> {
                        if (turn.getAndIncrement() == 0) {
                            return Flux.just(
                                    new StreamEvent.ValidatedToolsEvent(Set.of("lookup")),
                                    new StreamEvent.ToolCallDelta(
                                    0, "tool", "lookup", "{}"),
                                    new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null));
                        }
                        return Flux.just(new StreamEvent.FinishEvent(FinishReason.STOP, null));
                    }).collectList().block(BLOCK_TIMEOUT);
            assertThat(events).anyMatch(event -> event instanceof StreamEvent.ToolResultEvent);
            assertThat(events.stream().filter(event -> event instanceof StreamEvent.ToolResultEvent)
                    .map(event -> ((StreamEvent.ToolResultEvent) event).content()).toList())
                    .allMatch(content -> !content.contains("DO_NOT_LEAK"));
        }
    }

    @Test
    void noToolCalls_passesThrough() {
        ToolLoopOrchestrator orchestrator = defaultOrchestrator();

        ToolLoopOrchestrator.DispatchFunction dispatchFn =
                (req, rt, adp) -> Flux.just(
                        new StreamEvent.ContentDelta("Hello"),
                        new StreamEvent.FinishEvent(
                                FinishReason.STOP, null));

        List<StreamEvent> events = orchestrator.execute(
                minimalRequest(), null, null,
                minimalContext(), dispatchFn)
                .collectList()
                .block(BLOCK_TIMEOUT);

        assertThat(events).hasSize(3);
        assertThat(events.get(0)).isInstanceOf(
                StreamEvent.ContentDelta.class);
        assertThat(events.get(1)).isEqualTo(new StreamEvent.UsageReport(null, null, null, null, null, 0));
        assertThat(events.get(2)).isInstanceOf(StreamEvent.FinishEvent.class);
        assertThat(((StreamEvent.FinishEvent) events.get(2)).reason())
                .isEqualTo(FinishReason.STOP);
    }

    @Test
    void contentDeltasStreamThrough() {
        ToolLoopOrchestrator orchestrator = defaultOrchestrator();

        ToolLoopOrchestrator.DispatchFunction dispatchFn =
                (req, rt, adp) -> Flux.just(
                        new StreamEvent.ContentDelta("A"),
                        new StreamEvent.ContentDelta("B"),
                        new StreamEvent.ContentDelta("C"),
                        new StreamEvent.FinishEvent(
                                FinishReason.STOP, null));

        List<StreamEvent> events = orchestrator.execute(
                minimalRequest(), null, null,
                minimalContext(), dispatchFn)
                .collectList()
                .block(BLOCK_TIMEOUT);

        assertThat(events).hasSize(5);
        assertThat(events.get(3)).isEqualTo(new StreamEvent.UsageReport(null, null, null, null, null, 0));
        assertThat(events.get(4)).isInstanceOf(StreamEvent.FinishEvent.class);
        assertThat(events.get(0))
                .isEqualTo(new StreamEvent.ContentDelta("A"));
        assertThat(events.get(1))
                .isEqualTo(new StreamEvent.ContentDelta("B"));
        assertThat(events.get(2))
                .isEqualTo(new StreamEvent.ContentDelta("C"));
    }

    @Test
    void unsolicitedBackgroundToolCallsCannotExecuteSideEffects() {
        AtomicInteger executions = new AtomicInteger();
        ToolDispatcher dispatcher = (call, ctx) -> {
            executions.incrementAndGet();
            return CompletableFuture.completedFuture(new ToolCallResult.Success(
                    call.toolCallId(), call.name(), "executed"));
        };
        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(dispatcher, defaultProperties());

        var request = new ChatCompletionRequest("model", minimalRequest().messages(), true,
                null, null, null, null, null, null, null,
                java.util.Map.of(PipelineRequestKeys.BACKGROUND_TASK, "true"));
        List<StreamEvent> events = orchestrator.execute(request,
                null, null, minimalContext(),
                (req, rt, adapter) -> Flux.just(
                        new StreamEvent.ValidatedToolsEvent(Set.of()),
                        new StreamEvent.ToolCallDelta(0, "single", "effect_a", "{}"),
                        new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null)))
                .collectList().block(BLOCK_TIMEOUT);

        assertThat(executions.get()).isZero();
        assertThat(events).anyMatch(event -> event instanceof StreamEvent.FinishEvent finish
                && finish.reason() == FinishReason.ERROR);
        assertThat(events).noneMatch(event -> event instanceof StreamEvent.ToolResultEvent);
    }

    @Test
    void invalidToolCallBatchProducesErrorWithoutExecutingSideEffects() {
        AtomicInteger executions = new AtomicInteger();
        ToolDispatcher dispatcher = (call, ctx) -> {
            executions.incrementAndGet();
            return CompletableFuture.completedFuture(new ToolCallResult.Success(
                    call.toolCallId(), call.name(), "executed"));
        };
        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(dispatcher, defaultProperties());

        List<StreamEvent> events = orchestrator.execute(minimalRequest(),
                null, null, minimalContext(),
                (req, rt, adapter) -> Flux.just(
                        new StreamEvent.ToolCallDelta(0, "same-id", "effect_a", "{}"),
                        new StreamEvent.ToolCallDelta(1, "same-id", "effect_b", "{}"),
                        new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null)))
                .collectList().block(BLOCK_TIMEOUT);

        assertThat(executions.get()).isZero();
        assertThat(events).anyMatch(event -> event instanceof StreamEvent.FinishEvent finish
                && finish.reason() == FinishReason.ERROR);
        assertThat(events).noneMatch(event -> event instanceof StreamEvent.ToolResultEvent);
    }

    @Test
    void malformedToolArgumentsCannotExecuteEvenAnOtherwiseValidTool() {
        AtomicInteger executions = new AtomicInteger();
        ToolDispatcher dispatcher = (call, ctx) -> {
            executions.incrementAndGet();
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Success(call.toolCallId(), call.name(), "executed"));
        };
        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(dispatcher, defaultProperties());
        List<StreamEvent> events = orchestrator.execute(minimalRequest(),
                null, null, minimalContext(),
                (request, route, adapter) -> Flux.just(
                        new StreamEvent.ToolCallDelta(
                                0, "safe-call", "read", "{\"q\":\"ok\"}"),
                        new StreamEvent.ToolCallDelta(
                                1, "broken-call", "write", "{\"q\":"),
                        new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null)))
                .collectList().block(BLOCK_TIMEOUT);

        assertThat(executions.get()).isZero();
        assertThat(events).anyMatch(event -> event instanceof StreamEvent.FinishEvent finish
                && finish.reason() == FinishReason.ERROR);
        assertThat(events).noneMatch(
                event -> event instanceof StreamEvent.ToolResultEvent);
    }

    @Test
    void toolCallWithStopInsteadOfToolFinishFailsWithoutDispatch() {
        AtomicInteger executions = new AtomicInteger();
        ToolDispatcher dispatcher = (call, ctx) -> {
            executions.incrementAndGet();
            return CompletableFuture.completedFuture(new ToolCallResult.Success(
                    call.toolCallId(), call.name(), "executed"));
        };
        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(dispatcher, defaultProperties());

        List<StreamEvent> events = orchestrator.execute(minimalRequest(),
                null, null, minimalContext(),
                (req, rt, adapter) -> Flux.just(
                        new StreamEvent.ToolCallDelta(
                                0, "call", "delete_file", "{\"path\":\"x\"}"),
                        new StreamEvent.FinishEvent(FinishReason.STOP, null)))
                .collectList().block(BLOCK_TIMEOUT);

        assertThat(executions.get()).isZero();
        assertThat(events).anyMatch(event -> event instanceof StreamEvent.FinishEvent finish
                && finish.reason() == FinishReason.ERROR);
        assertThat(events).noneMatch(event -> event instanceof StreamEvent.ToolResultEvent);
    }

    @Test
    void finalIterationDoesNotDispatchSideEffectWithoutFollowUpBudget() {
        AtomicInteger executions = new AtomicInteger();
        ToolDispatcher dispatcher = (call, ctx) -> {
            executions.incrementAndGet();
            return CompletableFuture.completedFuture(new ToolCallResult.Success(
                    call.toolCallId(), call.name(), "executed"));
        };
        ToolLoopOrchestrator orchestrator = new ToolLoopOrchestrator(
                dispatcher, new ToolExecutionProperties(64, 1, 30, 120));
        List<StreamEvent> events = orchestrator.execute(minimalRequest(),
                null, null, minimalContext(),
                (req, rt, adapter) -> Flux.just(
                        new StreamEvent.ToolCallDelta(
                                0, "call-1", "side_effect", "{}"),
                        new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null)))
                .collectList().block(BLOCK_TIMEOUT);

        assertThat(executions.get()).isZero();
        assertThat(events).anyMatch(event -> event instanceof StreamEvent.FinishEvent finish
                && finish.reason() == FinishReason.LIMIT_REACHED);
        assertThat(events).noneMatch(event -> event instanceof StreamEvent.ToolResultEvent);
    }

    @Test
    void providerTimeoutBeforeToolFinishPreventsLateSideEffectExecution() {
        AtomicInteger executions = new AtomicInteger();
        ToolDispatcher dispatcher = (call, ctx) -> {
            executions.incrementAndGet();
            return CompletableFuture.completedFuture(new ToolCallResult.Success(
                    call.toolCallId(), call.name(), "executed"));
        };
        ToolLoopOrchestrator orchestrator = new ToolLoopOrchestrator(
                dispatcher, new ToolExecutionProperties(64, 10, 30, 1));
        List<StreamEvent> events = orchestrator.execute(minimalRequest(),
                null, null, minimalContext(),
                (req, rt, adapter) -> Flux.<StreamEvent>just(
                        new StreamEvent.ToolCallDelta(
                                0, "call-1", "side_effect", "{}"),
                        new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null))
                        .delaySubscription(Duration.ofMillis(1250)))
                .collectList().block(EXTENDED_BLOCK_TIMEOUT);

        assertThat(executions.get()).isZero();
        assertThat(events).anyMatch(event -> event instanceof StreamEvent.FinishEvent finish
                && finish.reason() == FinishReason.LIMIT_REACHED);
        assertThat(events).noneMatch(event -> event instanceof StreamEvent.ToolResultEvent);
    }

    @Test
    void expiredBatchDoesNotStartSecondSideEffectAfterSlowFirstDispatch() {
        AtomicInteger secondExecutions = new AtomicInteger();
        ToolDispatcher dispatcher = (call, ctx) -> {
            if ("first".equals(call.name())) {
                try {
                    Thread.sleep(1250);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
            } else {
                secondExecutions.incrementAndGet();
            }
            return CompletableFuture.completedFuture(new ToolCallResult.Success(
                    call.toolCallId(), call.name(), "done"));
        };
        ToolLoopOrchestrator orchestrator = new ToolLoopOrchestrator(
                dispatcher, new ToolExecutionProperties(64, 10, 30, 1, 1,
                        4L * 1024 * 1024, 64));
        List<StreamEvent> events = orchestrator.execute(minimalRequest(),
                null, null, minimalContext(),
                (req, rt, adapter) -> Flux.just(
                        new StreamEvent.ValidatedToolsEvent(Set.of("first", "second")),
                        new StreamEvent.ToolCallDelta(0, "c1", "first", "{}"),
                        new StreamEvent.ToolCallDelta(1, "c2", "second", "{}"),
                        new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null)))
                .collectList().block(EXTENDED_BLOCK_TIMEOUT);

        assertThat(secondExecutions.get()).isZero();
        assertThat(events).anyMatch(event -> event instanceof StreamEvent.FinishEvent finish
                && finish.reason() == FinishReason.LIMIT_REACHED);
    }

    @Test
    void duplicateFinishReasonDoesNotDispatchToolOrSideEffect() {
        AtomicInteger executions = new AtomicInteger();
        ToolDispatcher dispatcher = (call, ctx) -> {
            executions.incrementAndGet();
            return CompletableFuture.completedFuture(new ToolCallResult.Success(
                    call.toolCallId(), call.name(), "executed"));
        };
        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(dispatcher, defaultProperties());
        List<StreamEvent> events = orchestrator.execute(minimalRequest(),
                null, null, minimalContext(),
                (req, rt, adapter) -> Flux.just(
                        new StreamEvent.ToolCallDelta(
                                0, "tool-1", "delete_file", "{}"),
                        new StreamEvent.FinishEvent(FinishReason.STOP, null),
                        new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null)))
                .collectList().block(BLOCK_TIMEOUT);

        assertThat(executions.get()).isZero();
        assertThat(events).anyMatch(event -> event instanceof StreamEvent.FinishEvent finish
                && finish.reason() == FinishReason.ERROR);
        assertThat(events).noneMatch(event -> event instanceof StreamEvent.ToolResultEvent);
    }

    @Test
    void singleToolCallIteration() {
        AtomicInteger turn = new AtomicInteger(0);

        ToolDispatcher dispatcher = (call, ctx) ->
                CompletableFuture.completedFuture(
                        new ToolCallResult.Success(
                                call.toolCallId(), call.name(),
                                "result data"));

        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(dispatcher,
                        defaultProperties());

        ToolLoopOrchestrator.DispatchFunction dispatchFn =
                (req, rt, adp) -> {
                    if (turn.getAndIncrement() == 0) {
                        return Flux.just(
                                new StreamEvent.ValidatedToolsEvent(Set.of("fn")),
                                new StreamEvent.ToolCallDelta(
                                        0, "c1", "fn", "{}"),
                                new StreamEvent.FinishEvent(
                                        FinishReason.TOOL_CALL, null));
                    }
                    return Flux.just(
                            new StreamEvent.ContentDelta("Final"),
                            new StreamEvent.FinishEvent(
                                    FinishReason.STOP, null));
                };

        List<StreamEvent> events = orchestrator.execute(
                minimalRequest(), null, null,
                minimalContext(), dispatchFn)
                .collectList()
                .block(BLOCK_TIMEOUT);

        assertThat(turn.get()).isEqualTo(2);

        assertThat(events.get(0))
                .isInstanceOf(StreamEvent.ValidatedToolsEvent.class);
        assertThat(events.get(1))
                .isInstanceOf(StreamEvent.ToolCallDelta.class);
        assertThat(events.get(2))
                .isEqualTo(new StreamEvent.UsageReport(null, null, null, null, null, 0));
        assertThat(events.get(3))
                .isInstanceOf(StreamEvent.FinishEvent.class);

        assertThat(events).anyMatch(e ->
                e instanceof StreamEvent.StatusEvent se
                && se.phase() == StatusPhase.STARTED);
        assertThat(events).anyMatch(e ->
                e instanceof StreamEvent.ToolResultEvent tre
                && "result data".equals(tre.content()));
        assertThat(events).anyMatch(e ->
                e instanceof StreamEvent.StatusEvent se
                && se.phase() == StatusPhase.COMPLETED);
        assertThat(events).anyMatch(e ->
                e instanceof StreamEvent.ContentDelta cd
                && "Final".equals(cd.text()));

        StreamEvent last = events.get(events.size() - 1);
        assertThat(last).isInstanceOf(StreamEvent.FinishEvent.class);
        assertThat(((StreamEvent.FinishEvent) last).reason())
                .isEqualTo(FinishReason.STOP);
    }

    @Test
    void parallelToolCallsDispatched() {
        AtomicInteger dispatchCount = new AtomicInteger(0);
        AtomicInteger turn = new AtomicInteger(0);

        ToolDispatcher dispatcher = (call, ctx) -> {
            dispatchCount.incrementAndGet();
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Success(
                            call.toolCallId(), call.name(), "ok"));
        };

        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(dispatcher,
                        defaultProperties());

        ToolLoopOrchestrator.DispatchFunction dispatchFn =
                (req, rt, adp) -> {
                    if (turn.getAndIncrement() == 0) {
                        return Flux.just(
                                new StreamEvent.ValidatedToolsEvent(Set.of("fn_a", "fn_b")),
                                new StreamEvent.ToolCallDelta(
                                        0, "c1", "fn_a", "{}"),
                                new StreamEvent.ToolCallDelta(
                                        1, "c2", "fn_b", "{}"),
                                new StreamEvent.FinishEvent(
                                        FinishReason.TOOL_CALL, null));
                    }
                    return Flux.just(
                            new StreamEvent.FinishEvent(
                                    FinishReason.STOP, null));
                };

        List<StreamEvent> events = orchestrator.execute(
                minimalRequest(), null, null,
                minimalContext(), dispatchFn)
                .collectList()
                .block(BLOCK_TIMEOUT);

        assertThat(dispatchCount.get()).isEqualTo(2);

        long toolResults = events.stream()
                .filter(e -> e instanceof StreamEvent.ToolResultEvent)
                .count();
        assertThat(toolResults).isEqualTo(2);
    }

    @Test
    void twoIterationToolLoop() {
        AtomicInteger turn = new AtomicInteger(0);

        ToolDispatcher dispatcher = (call, ctx) ->
                CompletableFuture.completedFuture(
                        new ToolCallResult.Success(
                                call.toolCallId(), call.name(), "ok"));

        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(dispatcher,
                        defaultProperties());

        ToolLoopOrchestrator.DispatchFunction dispatchFn =
                (req, rt, adp) -> {
                    int t = turn.getAndIncrement();
                    if (t < 2) {
                        return Flux.just(
                                new StreamEvent.ValidatedToolsEvent(Set.of("fn0", "fn1")),
                                new StreamEvent.ToolCallDelta(
                                        0, "c" + t, "fn" + t, "{}"),
                                new StreamEvent.FinishEvent(
                                        FinishReason.TOOL_CALL, null));
                    }
                    return Flux.just(
                            new StreamEvent.FinishEvent(
                                    FinishReason.STOP, null));
                };

        List<StreamEvent> events = orchestrator.execute(
                minimalRequest(), null, null,
                minimalContext(), dispatchFn)
                .collectList()
                .block(BLOCK_TIMEOUT);

        assertThat(turn.get()).isEqualTo(3);

        long toolResults = events.stream()
                .filter(e -> e instanceof StreamEvent.ToolResultEvent)
                .count();
        assertThat(toolResults).isEqualTo(2);
    }

    @Test
    void iterationLimitProducesErrorFinish() {
        ToolDispatcher dispatcher = (call, ctx) ->
                CompletableFuture.completedFuture(
                        new ToolCallResult.Success(
                                call.toolCallId(), call.name(), "ok"));

        ToolExecutionProperties props =
                new ToolExecutionProperties(
                        ToolExecutionProperties.DEFAULT_MAX_CALLS, 1,
                        ToolExecutionProperties.DEFAULT_PER_CALL_TIMEOUT,
                        ToolExecutionProperties.DEFAULT_WALL_CLOCK_TIMEOUT);
        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(dispatcher, props);

        AtomicInteger turn = new AtomicInteger(0);
        ToolLoopOrchestrator.DispatchFunction dispatchFn =
                (req, rt, adp) -> {
                    turn.getAndIncrement();
                    return Flux.just(
                            new StreamEvent.ToolCallDelta(
                                    0, "c1", "fn", "{}"),
                            new StreamEvent.FinishEvent(
                                    FinishReason.TOOL_CALL, null));
                };

        List<StreamEvent> events = orchestrator.execute(
                minimalRequest(), null, null,
                minimalContext(), dispatchFn)
                .collectList()
                .block(BLOCK_TIMEOUT);

        assertThat(turn.get()).isEqualTo(1);

        StreamEvent last = events.get(events.size() - 1);
        assertThat(last).isInstanceOf(StreamEvent.FinishEvent.class);
        StreamEvent.FinishEvent finish =
                (StreamEvent.FinishEvent) last;
        assertThat(finish.reason()).isEqualTo(FinishReason.LIMIT_REACHED);
        assertThat(finish.errorDetail())
                .contains("Iteration limit reached");
    }

    @Test
    void wallClockTimeoutProducesErrorFinish() {
        ToolDispatcher slowDispatcher = (call, ctx) -> {
            CompletableFuture<ToolCallResult> future =
                    new CompletableFuture<>();
            CompletableFuture.delayedExecutor(2, TimeUnit.SECONDS)
                    .execute(() -> future.complete(
                            new ToolCallResult.Success(
                                    call.toolCallId(), call.name(),
                                    "ok")));
            return future;
        };

        ToolExecutionProperties props =
                new ToolExecutionProperties(
                        ToolExecutionProperties.DEFAULT_MAX_CALLS,
                        ToolExecutionProperties.DEFAULT_MAX_ITERATIONS,
                        ToolExecutionProperties.DEFAULT_PER_CALL_TIMEOUT,
                        1);
        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(slowDispatcher, props);

        AtomicInteger turn = new AtomicInteger(0);
        ToolLoopOrchestrator.DispatchFunction dispatchFn =
                (req, rt, adp) -> {
                    turn.getAndIncrement();
                    return Flux.just(
                            new StreamEvent.ValidatedToolsEvent(Set.of("fn")),
                            new StreamEvent.ToolCallDelta(
                                    0, "c1", "fn", "{}"),
                            new StreamEvent.FinishEvent(
                                    FinishReason.TOOL_CALL, null));
                };

        List<StreamEvent> events = orchestrator.execute(
                minimalRequest(), null, null,
                minimalContext(), dispatchFn)
                .collectList()
                .block(EXTENDED_BLOCK_TIMEOUT);

        assertThat(turn.get()).isEqualTo(1);

        StreamEvent last = events.get(events.size() - 1);
        assertThat(last).isInstanceOf(StreamEvent.FinishEvent.class);
        assertThat(((StreamEvent.FinishEvent) last).reason())
                .isEqualTo(FinishReason.LIMIT_REACHED);
        assertThat(((StreamEvent.FinishEvent) last).errorDetail())
                .contains("deadline exceeded");
    }

    @Test
    void dispatcherFailureIncludedInToolResults() {
        AtomicInteger turn = new AtomicInteger(0);

        ToolDispatcher dispatcher = (call, ctx) ->
                CompletableFuture.completedFuture(
                        new ToolCallResult.Failure(
                                call.toolCallId(), call.name(),
                                "tool not found"));

        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(dispatcher,
                        defaultProperties());

        ToolLoopOrchestrator.DispatchFunction dispatchFn =
                (req, rt, adp) -> {
                    if (turn.getAndIncrement() == 0) {
                        return Flux.just(
                                new StreamEvent.ValidatedToolsEvent(Set.of("fn")),
                                new StreamEvent.ToolCallDelta(
                                        0, "c1", "fn", "{}"),
                                new StreamEvent.FinishEvent(
                                        FinishReason.TOOL_CALL, null));
                    }
                    return Flux.just(
                            new StreamEvent.FinishEvent(
                                    FinishReason.STOP, null));
                };

        List<StreamEvent> events = orchestrator.execute(
                minimalRequest(), null, null,
                minimalContext(), dispatchFn)
                .collectList()
                .block(BLOCK_TIMEOUT);

        assertThat(events).anyMatch(e ->
                e instanceof StreamEvent.ToolResultEvent tre
                && tre.failed() && tre.content().contains("Error: tool not found"));
    }

    @Test
    void unknownImageOutcomeStopsWithoutRetryOrMisleadingLimitMessage() {
        ToolDispatcher uncertain = (call, ctx) -> CompletableFuture.completedFuture(
                new ToolCallResult.Failure("c1", "generate_image", "UNKNOWN: image outcome"));
        var orchestrator = new ToolLoopOrchestrator(uncertain,
                new ToolExecutionProperties(4, 4, 5, ToolExecutionProperties.DEFAULT_WALL_CLOCK_TIMEOUT));
        var calls = new AtomicInteger();
        var events = orchestrator.execute(minimalRequest(), null, null, minimalContext(), (req, rt, adp) -> {
            calls.incrementAndGet();
            return Flux.just(new StreamEvent.ValidatedToolsEvent(Set.of("generate_image")),
                    new StreamEvent.ToolCallDelta(0, "c1", "generate_image", "{}"),
                    new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null));
        }).collectList().block(EXTENDED_BLOCK_TIMEOUT);
        assertThat(events).anyMatch(e -> e instanceof StreamEvent.FinishEvent end && end.reason() == FinishReason.STOP);
        assertThat(calls.get()).isOne();
    }

    @Test
    void perCallTimeoutProducesFailureResult() {
        ToolDispatcher neverCompletes = (call, ctx) ->
                new CompletableFuture<>();

        ToolExecutionProperties props =
                new ToolExecutionProperties(
                        ToolExecutionProperties.DEFAULT_MAX_CALLS,
                        ToolExecutionProperties.DEFAULT_MAX_ITERATIONS,
                        1,
                        ToolExecutionProperties.DEFAULT_WALL_CLOCK_TIMEOUT);
        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(neverCompletes, props);

        AtomicInteger turn = new AtomicInteger(0);
        ToolLoopOrchestrator.DispatchFunction dispatchFn =
                (req, rt, adp) -> {
                    if (turn.getAndIncrement() == 0) {
                        return Flux.just(
                                new StreamEvent.ValidatedToolsEvent(Set.of("fn")),
                                new StreamEvent.ToolCallDelta(
                                        0, "c1", "fn", "{}"),
                                new StreamEvent.FinishEvent(
                                        FinishReason.TOOL_CALL, null));
                    }
                    return Flux.just(
                            new StreamEvent.FinishEvent(
                                    FinishReason.STOP, null));
                };

        List<StreamEvent> events = orchestrator.execute(
                minimalRequest(), null, null,
                minimalContext(), dispatchFn)
                .collectList()
                .block(EXTENDED_BLOCK_TIMEOUT);

        assertThat(events).anyMatch(e ->
                e instanceof StreamEvent.ToolResultEvent tre
                && tre.content().contains("UNKNOWN: tool timed out"));
        assertThat(events).anyMatch(e ->
                e instanceof StreamEvent.FinishEvent finish
                && finish.reason() == FinishReason.LIMIT_REACHED);
        assertThat(turn.get()).isEqualTo(1);
    }

    @Test
    void dispatcherAsyncExceptionHandled() {
        AtomicInteger turn = new AtomicInteger(0);

        ToolDispatcher failingDispatcher = (call, ctx) ->
                CompletableFuture.failedFuture(
                        new RuntimeException("async boom"));

        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(failingDispatcher,
                        defaultProperties());

        ToolLoopOrchestrator.DispatchFunction dispatchFn =
                (req, rt, adp) -> {
                    if (turn.getAndIncrement() == 0) {
                        return Flux.just(
                                new StreamEvent.ValidatedToolsEvent(Set.of("fn")),
                                new StreamEvent.ToolCallDelta(
                                        0, "c1", "fn", "{}"),
                                new StreamEvent.FinishEvent(
                                        FinishReason.TOOL_CALL, null));
                    }
                    return Flux.just(
                            new StreamEvent.FinishEvent(
                                    FinishReason.STOP, null));
                };

        List<StreamEvent> events = orchestrator.execute(
                minimalRequest(), null, null,
                minimalContext(), dispatchFn)
                .collectList()
                .block(BLOCK_TIMEOUT);

        assertThat(events).anyMatch(e ->
                e instanceof StreamEvent.ToolResultEvent tre
                && tre.content().contains(
                        "Tool execution failed"));
    }

    @Test
    void dispatcherSynchronousExceptionHandled() {
        AtomicInteger turn = new AtomicInteger(0);

        ToolDispatcher throwingDispatcher = (call, ctx) -> {
            throw new RuntimeException("sync failure");
        };

        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(throwingDispatcher,
                        defaultProperties());

        ToolLoopOrchestrator.DispatchFunction dispatchFn =
                (req, rt, adp) -> {
                    if (turn.getAndIncrement() == 0) {
                        return Flux.just(
                                new StreamEvent.ValidatedToolsEvent(Set.of("fn")),
                                new StreamEvent.ToolCallDelta(
                                        0, "c1", "fn", "{}"),
                                new StreamEvent.FinishEvent(
                                        FinishReason.TOOL_CALL, null));
                    }
                    return Flux.just(
                            new StreamEvent.FinishEvent(
                                    FinishReason.STOP, null));
                };

        List<StreamEvent> events = orchestrator.execute(
                minimalRequest(), null, null,
                minimalContext(), dispatchFn)
                .collectList()
                .block(BLOCK_TIMEOUT);

        assertThat(events).anyMatch(e ->
                e instanceof StreamEvent.ToolResultEvent tre
                && tre.content().contains(
                        "Tool dispatch failed"));
    }

    @Test
    void statusEventsEmittedForEachToolCall() {
        AtomicInteger turn = new AtomicInteger(0);

        ToolDispatcher dispatcher = (call, ctx) ->
                CompletableFuture.completedFuture(
                        new ToolCallResult.Success(
                                call.toolCallId(), call.name(), "ok"));

        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(dispatcher,
                        defaultProperties());

        ToolLoopOrchestrator.DispatchFunction dispatchFn =
                (req, rt, adp) -> {
                    if (turn.getAndIncrement() == 0) {
                        return Flux.just(
                                new StreamEvent.ValidatedToolsEvent(Set.of("fn_a", "fn_b")),
                                new StreamEvent.ToolCallDelta(
                                        0, "c1", "fn_a", "{}"),
                                new StreamEvent.ToolCallDelta(
                                        1, "c2", "fn_b", "{}"),
                                new StreamEvent.FinishEvent(
                                        FinishReason.TOOL_CALL, null));
                    }
                    return Flux.just(
                            new StreamEvent.FinishEvent(
                                    FinishReason.STOP, null));
                };

        List<StreamEvent> events = orchestrator.execute(
                minimalRequest(), null, null,
                minimalContext(), dispatchFn)
                .collectList()
                .block(BLOCK_TIMEOUT);

        long started = events.stream()
                .filter(e -> e instanceof StreamEvent.StatusEvent se
                        && se.phase() == StatusPhase.STARTED)
                .count();
        assertThat(started).isEqualTo(2);

        long completed = events.stream()
                .filter(e -> e instanceof StreamEvent.StatusEvent se
                        && se.phase() == StatusPhase.COMPLETED)
                .count();
        assertThat(completed).isEqualTo(1);
    }

    @Test
    void emptyCallsDespiteToolCallFinish_noRecursion() {
        ToolLoopOrchestrator orchestrator = defaultOrchestrator();

        ToolLoopOrchestrator.DispatchFunction dispatchFn =
                (req, rt, adp) -> Flux.just(
                        new StreamEvent.ToolCallDelta(
                                0, "c1", null, "{}"),
                        new StreamEvent.FinishEvent(
                                FinishReason.TOOL_CALL, null));

        List<StreamEvent> events = orchestrator.execute(
                minimalRequest(), null, null,
                minimalContext(), dispatchFn)
                .collectList()
                .block(BLOCK_TIMEOUT);

        assertThat(events).noneMatch(e ->
                e instanceof StreamEvent.ToolResultEvent);
        assertThat(events).noneMatch(e ->
                e instanceof StreamEvent.StatusEvent);
    }

    @Test
    void dispatchFunctionReceivesFollowUpRequest() {
        AtomicReference<ChatCompletionRequest> captured =
                new AtomicReference<>();
        AtomicInteger turn = new AtomicInteger(0);

        ToolDispatcher dispatcher = (call, ctx) ->
                CompletableFuture.completedFuture(
                        new ToolCallResult.Success(
                                call.toolCallId(), call.name(),
                                "data"));

        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(dispatcher,
                        defaultProperties());

        ToolLoopOrchestrator.DispatchFunction dispatchFn =
                (req, rt, adp) -> {
                    int t = turn.getAndIncrement();
                    if (t == 0) {
                        return Flux.just(
                                new StreamEvent.ValidatedToolsEvent(Set.of("fn")),
                                new StreamEvent.ToolCallDelta(
                                        0, "c1", "fn", "{}"),
                                new StreamEvent.FinishEvent(
                                        FinishReason.TOOL_CALL, null));
                    }
                    captured.set(req);
                    return Flux.just(
                            new StreamEvent.FinishEvent(
                                    FinishReason.STOP, null));
                };

        orchestrator.execute(
                minimalRequest(), null, null,
                minimalContext(), dispatchFn)
                .collectList()
                .block(BLOCK_TIMEOUT);

        ChatCompletionRequest followUp = captured.get();
        assertThat(followUp).isNotNull();
        assertThat(followUp.messages()).hasSize(3);
        assertThat(followUp.messages().get(1).role())
                .isEqualTo(LlmRole.ASSISTANT);
        assertThat(followUp.messages().get(2).role())
                .isEqualTo(LlmRole.TOOL);
        assertThat(followUp.messages().get(2).content())
                .isEqualTo("data");
    }

    @Test
    void validatedAuxPropagatedToFollowUpRequest() {
        // Verify that post-validation aux fields (e.g., excluded facts)
        // propagate to the follow-up request via ValidatedAuxEvent
        AtomicReference<ChatCompletionRequest> captured =
                new AtomicReference<>();
        AtomicInteger turn = new AtomicInteger(0);

        ToolDispatcher dispatcher = (call, ctx) ->
                CompletableFuture.completedFuture(
                        new ToolCallResult.Success(
                                call.toolCallId(), call.name(), "ok"));

        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(dispatcher,
                        defaultProperties());

        // Dispatch emits a ValidatedAuxEvent with updated memory state
        ToolLoopOrchestrator.DispatchFunction dispatchFn =
                (req, rt, adp) -> {
                    int t = turn.getAndIncrement();
                    if (t == 0) {
                        return Flux.just(
                                new StreamEvent.ValidatedToolsEvent(Set.of("fn")),
                                new StreamEvent.ValidatedAuxEvent(new ChatCompletionRequest(
                                        "gpt-4o", List.of(new MessageEntry(LlmRole.USER, "Hello", null, null)),
                                        true, null, 512, List.of(new ToolDefinition("fn", "validated schema", "{}")),
                                        null, null, null, null, java.util.Map.of(
                                                "nyravio.memory_excluded_fact_ids", "f2",
                                                "nyravio.memory_fact_ids", "f1:1",
                                                "nyravio.memory_facts_count", "1"))),
                                new StreamEvent.ToolCallDelta(
                                        0, "c1", "fn", "{}"),
                                new StreamEvent.FinishEvent(
                                        FinishReason.TOOL_CALL, null));
                    }
                    captured.set(req);
                    return Flux.just(
                            new StreamEvent.FinishEvent(
                                    FinishReason.STOP, null));
                };

        // Original request has pre-validation aux (both f1 and f2)
        ChatCompletionRequest original = new ChatCompletionRequest(
                "gpt-4o",
                List.of(new MessageEntry(LlmRole.USER, "Hello", null, null)),
                true, null, null, List.of(new ToolDefinition("fn", "original", "{}"),
                        new ToolDefinition("excluded", "removed", "{}")), null, null, null, null,
                java.util.Map.of(
                        "nyravio.memory_fact_ids", "f1:1,f2:1",
                        "nyravio.memory_facts_count", "2"));

        orchestrator.execute(
                original, null, null,
                minimalContext(), dispatchFn)
                .collectList()
                .block(BLOCK_TIMEOUT);

        ChatCompletionRequest followUp = captured.get();
        assertThat(followUp).isNotNull();
        assertThat(followUp.tools()).containsExactly(new ToolDefinition("fn", "validated schema", "{}"));
        assertThat(followUp.maxOutputTokens()).isEqualTo(512);
        // Follow-up should use validated aux (f2 excluded), not original
        assertThat(followUp.auxiliaryFields().get("nyravio.memory_excluded_fact_ids"))
                .isEqualTo("f2");
        assertThat(followUp.auxiliaryFields().get("nyravio.memory_fact_ids"))
                .isEqualTo("f1:1");
        assertThat(followUp.auxiliaryFields().get("nyravio.memory_facts_count"))
                .isEqualTo("1");
        // Follow-up messages must use validated (stripped) messages, not original
        // Original had 1 user message; validated also has 1 user message.
        // Follow-up adds assistant + tool = 3 total.
        assertThat(followUp.messages()).hasSize(3);
        assertThat(followUp.messages().get(0).role()).isEqualTo(LlmRole.USER);
        assertThat(followUp.messages().get(0).content()).isEqualTo("Hello");
    }

    @Test
    void continuationUsesValidatedMessagesAfterPartialInvalidation() {
        // Verifies that when the pipeline strips a memory block from messages,
        // the follow-up request does not leak the original (pre-validation) messages.
        AtomicReference<ChatCompletionRequest> captured =
                new AtomicReference<>();
        AtomicInteger turn = new AtomicInteger(0);

        ToolDispatcher dispatcher = (call, ctx) ->
                CompletableFuture.completedFuture(
                        new ToolCallResult.Success(
                                call.toolCallId(), call.name(), "ok"));

        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(dispatcher, defaultProperties());

        // Original request includes a memory block message
        ChatCompletionRequest original = new ChatCompletionRequest(
                "gpt-4o",
                List.of(
                        new MessageEntry(LlmRole.SYSTEM, "system", null, null),
                        new MessageEntry(LlmRole.USER,
                                "===MEMORY===\nFacts:\n- Fact A\n- Fact B\n===END===",
                                null, null),
                        new MessageEntry(LlmRole.USER, "user query", null, null)),
                true, null, null, null, null, null, null, null,
                java.util.Map.of(
                        "nyravio.memory_fact_ids", "f1:1,f2:1",
                        "nyravio.memory_facts_count", "2"));

        // Dispatch simulates pipeline stripping the memory message (full invalidation)
        ToolLoopOrchestrator.DispatchFunction dispatchFn =
                (req, rt, adp) -> {
                    int t = turn.getAndIncrement();
                    if (t == 0) {
                        // Pipeline strips memory: validated messages lack the memory block
                        List<MessageEntry> validatedMsgs = List.of(
                                new MessageEntry(LlmRole.SYSTEM, "system", null, null),
                                new MessageEntry(LlmRole.USER, "user query", null, null));
                        return Flux.just(
                                new StreamEvent.ValidatedToolsEvent(Set.of("fn")),
                                new StreamEvent.ValidatedAuxEvent(
                                        java.util.Map.of(
                                                "nyravio.memory_excluded_fact_ids", "f1,f2"),
                                        validatedMsgs),
                                new StreamEvent.ToolCallDelta(
                                        0, "c1", "fn", "{}"),
                                new StreamEvent.FinishEvent(
                                        FinishReason.TOOL_CALL, null));
                    }
                    captured.set(req);
                    return Flux.just(
                            new StreamEvent.FinishEvent(
                                    FinishReason.STOP, null));
                };

        orchestrator.execute(
                original, null, null,
                minimalContext(), dispatchFn)
                .collectList()
                .block(BLOCK_TIMEOUT);

        ChatCompletionRequest followUp = captured.get();
        assertThat(followUp).isNotNull();
        // The memory message must not appear in the follow-up
        assertThat(followUp.messages()).noneMatch(m ->
                m.content() != null && m.content().contains("===MEMORY==="));
        // Messages: system + user query + assistant (tool calls) + tool (result)
        assertThat(followUp.messages()).hasSize(4);
        assertThat(followUp.messages().get(0).content()).isEqualTo("system");
        assertThat(followUp.messages().get(1).content()).isEqualTo("user query");
        assertThat(followUp.messages().get(2).role()).isEqualTo(LlmRole.ASSISTANT);
        assertThat(followUp.messages().get(3).role()).isEqualTo(LlmRole.TOOL);
        // Excluded facts persisted
        assertThat(followUp.auxiliaryFields().get("nyravio.memory_excluded_fact_ids"))
                .isEqualTo("f1,f2");
    }

    @Test
    void contentAndToolCallsInSameStream() {
        AtomicInteger turn = new AtomicInteger(0);

        ToolDispatcher dispatcher = (call, ctx) ->
                CompletableFuture.completedFuture(
                        new ToolCallResult.Success(
                                call.toolCallId(), call.name(), "ok"));

        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(dispatcher,
                        defaultProperties());

        ToolLoopOrchestrator.DispatchFunction dispatchFn =
                (req, rt, adp) -> {
                    if (turn.getAndIncrement() == 0) {
                        return Flux.just(
                                new StreamEvent.ValidatedToolsEvent(Set.of("fn")),
                                new StreamEvent.ContentDelta(
                                        "Thinking..."),
                                new StreamEvent.ToolCallDelta(
                                        0, "c1", "fn", "{}"),
                                new StreamEvent.FinishEvent(
                                        FinishReason.TOOL_CALL, null));
                    }
                    return Flux.just(
                            new StreamEvent.FinishEvent(
                                    FinishReason.STOP, null));
                };

        List<StreamEvent> events = orchestrator.execute(
                minimalRequest(), null, null,
                minimalContext(), dispatchFn)
                .collectList()
                .block(BLOCK_TIMEOUT);

        assertThat(events.get(0))
                .isInstanceOf(StreamEvent.ValidatedToolsEvent.class);
        assertThat(events.get(1))
                .isInstanceOf(StreamEvent.ContentDelta.class);
        assertThat(events).anyMatch(e ->
                e instanceof StreamEvent.ToolResultEvent);
    }

    @Test
    void toolDispatcherReceivesCorrectCallAndContext() {
        AtomicReference<AccumulatedToolCall> capturedCall =
                new AtomicReference<>();
        AtomicReference<ToolDispatchContext> capturedCtx =
                new AtomicReference<>();
        AtomicInteger turn = new AtomicInteger(0);

        ToolDispatcher dispatcher = (call, ctx) -> {
            capturedCall.set(call);
            capturedCtx.set(ctx);
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Success(
                            call.toolCallId(), call.name(), "ok"));
        };

        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(dispatcher,
                        defaultProperties());

        ToolDispatchContext context = minimalContext();

        ToolLoopOrchestrator.DispatchFunction dispatchFn =
                (req, rt, adp) -> {
                    if (turn.getAndIncrement() == 0) {
                        return Flux.just(
                                new StreamEvent.ValidatedToolsEvent(Set.of("get_weather")),
                                new StreamEvent.ToolCallDelta(
                                        0, "c1", "get_weather",
                                        "{\"city\":\"NYC\"}"),
                                new StreamEvent.FinishEvent(
                                        FinishReason.TOOL_CALL, null));
                    }
                    return Flux.just(
                            new StreamEvent.FinishEvent(
                                    FinishReason.STOP, null));
                };

        orchestrator.execute(
                minimalRequest(), null, null,
                context, dispatchFn)
                .collectList()
                .block(BLOCK_TIMEOUT);

        assertThat(capturedCall.get().name())
                .isEqualTo("get_weather");
        assertThat(capturedCall.get().arguments())
                .isEqualTo("{\"city\":\"NYC\"}");
        assertThat(capturedCall.get().toolCallId())
                .isEqualTo("c1");
        assertThat(capturedCtx.get().tenantId()).isEqualTo(context.tenantId());
        assertThat(capturedCtx.get().userId()).isEqualTo(context.userId());
        assertThat(capturedCtx.get().correlationId()).isEqualTo(context.correlationId());
        assertThat(capturedCtx.get().toolInvocationCounters()).isNotNull();
    }

    @Test
    void singleToolCallEmitsIterationComplete() {
        AtomicInteger turn = new AtomicInteger(0);

        ToolDispatcher dispatcher = (call, ctx) ->
                CompletableFuture.completedFuture(
                        new ToolCallResult.Success(
                                call.toolCallId(), call.name(),
                                "result"));

        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(dispatcher,
                        defaultProperties());

        ToolLoopOrchestrator.DispatchFunction dispatchFn =
                (req, rt, adp) -> {
                    if (turn.getAndIncrement() == 0) {
                        return Flux.just(
                                new StreamEvent.ValidatedToolsEvent(Set.of("fn")),
                                new StreamEvent.ToolCallDelta(
                                        0, "c1", "fn", "{}"),
                                new StreamEvent.FinishEvent(
                                        FinishReason.TOOL_CALL, null));
                    }
                    return Flux.just(
                            new StreamEvent.ContentDelta("Done"),
                            new StreamEvent.FinishEvent(
                                    FinishReason.STOP, null));
                };

        List<StreamEvent> events = orchestrator.execute(
                minimalRequest(), null, null,
                minimalContext(), dispatchFn)
                .collectList()
                .block(BLOCK_TIMEOUT);

        List<StreamEvent.IterationComplete> iterations = events
                .stream()
                .filter(e -> e instanceof
                        StreamEvent.IterationComplete)
                .map(e -> (StreamEvent.IterationComplete) e)
                .toList();
        assertThat(iterations).hasSize(1);
        assertThat(iterations.get(0).iteration()).isZero();
    }

    @Test
    void twoIterationsEmitTwoIterationCompleteEvents() {
        AtomicInteger turn = new AtomicInteger(0);

        ToolDispatcher dispatcher = (call, ctx) ->
                CompletableFuture.completedFuture(
                        new ToolCallResult.Success(
                                call.toolCallId(), call.name(), "ok"));

        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(dispatcher,
                        defaultProperties());

        ToolLoopOrchestrator.DispatchFunction dispatchFn =
                (req, rt, adp) -> {
                    int t = turn.getAndIncrement();
                    if (t < 2) {
                        return Flux.just(
                                new StreamEvent.ValidatedToolsEvent(Set.of("fn0", "fn1")),
                                new StreamEvent.ToolCallDelta(
                                        0, "c" + t, "fn" + t, "{}"),
                                new StreamEvent.FinishEvent(
                                        FinishReason.TOOL_CALL, null));
                    }
                    return Flux.just(
                            new StreamEvent.FinishEvent(
                                    FinishReason.STOP, null));
                };

        List<StreamEvent> events = orchestrator.execute(
                minimalRequest(), null, null,
                minimalContext(), dispatchFn)
                .collectList()
                .block(BLOCK_TIMEOUT);

        List<StreamEvent.IterationComplete> iterations = events
                .stream()
                .filter(e -> e instanceof
                        StreamEvent.IterationComplete)
                .map(e -> (StreamEvent.IterationComplete) e)
                .toList();
        assertThat(iterations).hasSize(2);
        assertThat(iterations.get(0).iteration()).isEqualTo(0);
        assertThat(iterations.get(1).iteration()).isEqualTo(1);
    }

    @Test
    void explicitLimitsOverrideProperties() {
        AtomicInteger turn = new AtomicInteger(0);

        ToolDispatcher dispatcher = (call, ctx) ->
                CompletableFuture.completedFuture(
                        new ToolCallResult.Success(
                                call.toolCallId(), call.name(), "ok"));

        // Default properties allow 10 iterations
        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(dispatcher,
                        defaultProperties());

        // Override limits to only 1 iteration
        ToolLoopLimits limits = new ToolLoopLimits(1, 64, 30, 300);

        ToolLoopOrchestrator.DispatchFunction dispatchFn =
                (req, rt, adp) -> {
                    turn.getAndIncrement();
                    return Flux.just(
                            new StreamEvent.ToolCallDelta(
                                    0, "c1", "fn", "{}"),
                            new StreamEvent.FinishEvent(
                                    FinishReason.TOOL_CALL, null));
                };

        List<StreamEvent> events = orchestrator.execute(
                minimalRequest(), null, null,
                minimalContext(), dispatchFn, limits)
                .collectList()
                .block(BLOCK_TIMEOUT);

        // Should only dispatch once (iteration 0), then hit limit
        assertThat(turn.get()).isEqualTo(1);

        StreamEvent last = events.get(events.size() - 1);
        assertThat(last).isInstanceOf(StreamEvent.FinishEvent.class);
        StreamEvent.FinishEvent finish =
                (StreamEvent.FinishEvent) last;
        assertThat(finish.reason())
                .isEqualTo(FinishReason.LIMIT_REACHED);
        assertThat(finish.errorDetail())
                .contains("Iteration limit reached (1)");
    }

    @Test
    void missingValidatedToolsEventBlocksDispatch() {
        AtomicInteger executions = new AtomicInteger();
        ToolDispatcher dispatcher = (call, ctx) -> {
            executions.incrementAndGet();
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Success(call.toolCallId(), call.name(), "ok"));
        };
        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(dispatcher, defaultProperties());

        List<StreamEvent> events = orchestrator.execute(minimalRequest(),
                null, null, minimalContext(),
                (req, rt, adapter) -> Flux.just(
                        new StreamEvent.ToolCallDelta(0, "c1", "effect", "{}"),
                        new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null)))
                .collectList().block(BLOCK_TIMEOUT);

        assertThat(executions.get()).isZero();
        assertThat(events).anyMatch(event -> event instanceof StreamEvent.FinishEvent finish
                && finish.reason() == FinishReason.ERROR
                && finish.errorDetail() != null
                && finish.errorDetail().contains("tool authorization"));
        assertThat(events).noneMatch(event -> event instanceof StreamEvent.ToolResultEvent);
    }

    @Test
    void onlyIndependentReadsFromTheValidatedParallelRegistrationCanOverlap() {
        var dispatcher = mock(ToolDispatcher.class);
        when(dispatcher.canRunConcurrently("lookup")).thenReturn(true);
        var loop = new ToolLoopOrchestrator(dispatcher, defaultProperties());
        var reads = List.of(new AccumulatedToolCall(0, "a", "lookup", "{}"),
                new AccumulatedToolCall(1, "b", "lookup", "{}"));
        var parallel = new ChatCompletionRequest("registered", List.of(), true, null, null, null,
                null, null, null, new RequestMetadata("user", null, "request").withCapabilities(
                        Set.of(ai.evacortex.nyravio.model.ModelCapability.PARALLEL_FUNCTION_CALLING)), null);
        assertThat(loop.dispatchConcurrency(reads, parallel)).isGreaterThan(1);
        assertThat(loop.dispatchConcurrency(reads, minimalRequest())).isEqualTo(1);
        assertThat(loop.dispatchConcurrency(reads, null)).isEqualTo(1);
        assertThat(loop.dispatchConcurrency(List.of(reads.getFirst(),
                new AccumulatedToolCall(1, "b", "external", "{}")), parallel)).isEqualTo(1);
    }

    private Flux<StreamEvent> batch(ToolDispatcher dispatcher, boolean parallel) {
        var turn = new AtomicInteger();
        var request = new ChatCompletionRequest("registered", List.of(), true, null, null, null,
                null, null, null, new RequestMetadata("user", null, "request").withCapabilities(
                        parallel ? Set.of(ai.evacortex.nyravio.model.ModelCapability.PARALLEL_FUNCTION_CALLING)
                                : Set.of()), null);
        return new ToolLoopOrchestrator(dispatcher, defaultProperties()).execute(
                request, null, null, minimalContext(), (req, route, adapter) ->
                        turn.getAndIncrement() == 0 ? Flux.just(
                                new StreamEvent.ValidatedAuxEvent(request),
                                new StreamEvent.ValidatedToolsEvent(Set.of("first", "second")),
                                new StreamEvent.ToolCallDelta(0, "a", "first", "{}"),
                                new StreamEvent.ToolCallDelta(1, "b", "second", "{}"),
                                new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null))
                                : Flux.just(new StreamEvent.FinishEvent(FinishReason.STOP, null)));
    }

    @Test
    void approvalCompletesBeforeNextDispatch() throws Exception {
        var order = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var resolution = new CompletableFuture<ToolCallResult>();
        var notified = new CompletableFuture<Void>();
        var done = batch((call, context) -> {
            order.add(call.name());
            return CompletableFuture.completedFuture(call.index() == 0
                    ? new ToolCallResult.ApprovalPending("a", "first", "id",
                            new ToolApprovalInfo("id", "chat", "tenant", "user", "first",
                                    "description", "{}", "server", false), resolution)
                    : new ToolCallResult.Success("b", "second", "ok"));
        }, false).doOnNext(event -> {
            if (event instanceof StreamEvent.ApprovalRequired) {
                order.add("approval");
                notified.complete(null);
            }
        }).collectList().toFuture();
        notified.get(5, TimeUnit.SECONDS);
        order.add("resolved");
        resolution.complete(new ToolCallResult.Success("a", "first", "ok"));
        done.get(5, TimeUnit.SECONDS);
        assertThat(order).containsExactly("first", "approval", "resolved", "second");
    }
    @Test
    void onlyIndependentReadsOverlapAndResultsStayInProviderOrder() throws Exception {
        var a = new CompletableFuture<ToolCallResult>();
        var b = new CompletableFuture<ToolCallResult>();
        var bothStarted = new java.util.concurrent.CountDownLatch(2);
        var done = batch(new ToolDispatcher() {
            public boolean canRunConcurrently(String name) { return true; }

            public CompletableFuture<ToolCallResult> dispatch(AccumulatedToolCall call, ToolDispatchContext context) {
                bothStarted.countDown();
                return call.index() == 0 ? a : b;
            }
        }, true).ofType(StreamEvent.ToolResultEvent.class).collectList().toFuture();
        assertThat(bothStarted.await(5, TimeUnit.SECONDS)).isTrue();
        b.complete(new ToolCallResult.Success("b", "second", "B"));
        assertThat(done).isNotDone();
        a.complete(new ToolCallResult.Success("a", "first", "A"));
        assertThat(done.get(5, TimeUnit.SECONDS)).extracting(StreamEvent.ToolResultEvent::toolCallId)
                .containsExactly("a", "b");
    }

    @Test
    void serialFailureFencesUnknownOperationsButAllowsIndependentReads() {
        for (boolean read : List.of(true, false)) {
            for (ToolCallResult failure : List.of(new ToolCallResult.Denied("a", "first", "rejected"),
                    new ToolCallResult.Failure("a", "first", "failed"))) {
                var starts = new AtomicInteger();
                var results = batch(new ToolDispatcher() {
                    public boolean canRunConcurrently(String name) { return read && "second".equals(name); }

                    public CompletableFuture<ToolCallResult> dispatch(AccumulatedToolCall call, ToolDispatchContext ctx) {
                        starts.incrementAndGet();
                        return CompletableFuture.completedFuture(call.index() == 0 ? failure
                                : new ToolCallResult.Success("b", "second", "B"));
                    }
                }, true).ofType(StreamEvent.ToolResultEvent.class).collectList().block(BLOCK_TIMEOUT);
                assertThat(starts.get()).isEqualTo(read ? 2 : 1);
                assertThat(results).extracting(StreamEvent.ToolResultEvent::failed).containsExactly(true, !read);
            }
        }
    }

    @Test
    void disconnectCancelsApprovalAndPreventsLaterStarts() throws Exception {
        var stopped = new CompletableFuture<Void>();
        var approval = new CompletableFuture<ToolCallResult>();
        var starts = new AtomicInteger();
        batch((call, ctx) -> {
            starts.incrementAndGet();
            ctx.executionControl().onCancel(() -> {
                approval.complete(new ToolCallResult.Denied("a", "first", "cancelled"));
                stopped.complete(null);
            });
            return CompletableFuture.completedFuture(new ToolCallResult.ApprovalPending("a", "first", "id",
                    new ToolApprovalInfo("id", "chat", "tenant", "user", "first",
                            "description", "{}", "server", false), approval));
        }, false).ofType(StreamEvent.ApprovalRequired.class).next().block(BLOCK_TIMEOUT);
        stopped.get(5, TimeUnit.SECONDS);
        assertThat(approval).isDone();
        assertThat(starts.get()).isOne();
    }

    @Test
    void sharedThenPersonalApprovalWaitsForRemoteCompletionAndRechecksTrust() throws Exception {
        var port = mock(ExternalToolDispatchPort.class);
        var ledger = mock(ToolExecutionLedger.class);
        var mapper = new tools.jackson.databind.ObjectMapper();
        var serializer = new SseEventSerializer(mapper);
        var client = mock(ExternalToolDispatchPort.ToolClient.class);
        var shared = new CompletableFuture<ExternalToolDispatchPort.ApprovalOutcome>();
        var personal = new CompletableFuture<ExternalToolDispatchPort.ApprovalOutcome>();
        var remote = new CompletableFuture<RichToolOutput>();
        var notices = new java.util.concurrent.LinkedBlockingQueue<String>();
        var order = new java.util.concurrent.CopyOnWriteArrayList<String>();
        when(ledger.reserve(any(), any())).thenAnswer(invocation ->
                new ToolExecutionLedger.Reservation(invocation.<AccumulatedToolCall>getArgument(1).toolCallId(),
                        true, ToolExecutionLedger.State.RESERVED));
        when(ledger.markStarted(any(), any(), any())).thenReturn(true);
        when(ledger.markSucceeded(any(), any(), any())).thenReturn(true);
        when(port.evaluateSharedPolicy(any(), any(), any()))
                .thenReturn(ExternalToolDispatchPort.PolicyDecision.REQUIRE_APPROVAL);
        when(port.sharedFingerprint(any(), any(), any())).thenReturn(java.util.Optional.of("shared"));
        when(port.resolveSharedClient(any(), any(), any())).thenReturn(java.util.Optional.of(client));
        when(client.callTool(any(), any(), any())).thenAnswer(invocation -> {
            order.add("remote");
            return remote;
        });
        String second = "personal::test::write";
        when(port.isPersonalTool(second)).thenReturn(true);
        when(port.extractPersonalServerName("personal::test")).thenReturn("test");
        when(port.personalFingerprint(any(), any(), any())).thenReturn(java.util.Optional.of("original"));
        when(port.isBlanketApprovalRequired()).thenReturn(true);
        when(port.requestApproval(any())).thenAnswer(invocation -> {
            var info = invocation.<ToolApprovalInfo>getArgument(0);
            order.add(info.qualifiedToolName());
            return new ExternalToolDispatchPort.PendingApproval(info.personal() ? "two" : "one",
                    info.personal() ? personal : shared);
        });
        var dispatcher = new DefaultToolDispatcher(new BuiltInToolRegistry(List.of()), port,
                mock(AuditService.class), mapper, ledger);
        var turns = new AtomicInteger();
        var done = new ToolLoopOrchestrator(dispatcher, defaultProperties()).execute(
                minimalRequest(), null, null, minimalContext(), (req, route, adapter) ->
                        turns.getAndIncrement() == 0 ? Flux.just(
                                new StreamEvent.ValidatedToolsEvent(Set.of("shared::write", second)),
                                new StreamEvent.ToolCallDelta(0, "a", "shared::write", "{}"),
                                new StreamEvent.ToolCallDelta(1, "b", second, "{}"),
                                new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null))
                                : Flux.just(new StreamEvent.FinishEvent(FinishReason.STOP, null)))
                .doOnNext(event -> {
                    if (event instanceof StreamEvent.ApprovalRequired) {
                        notices.add(serializer.serialize(event, "id", "model", 1));
                    }
                    if (event instanceof StreamEvent.ToolResultEvent result) order.add(result.toolCallId());
                }).collectList().toFuture();
        assertThat(notices.poll(5, TimeUnit.SECONDS)).contains("\"approval_id\":\"one\"", "\"tool_call_id\":\"a\"");
        assertThat(order).containsExactly("shared::write");
        shared.complete(ExternalToolDispatchPort.ApprovalOutcome.APPROVED);
        assertThat(order).containsExactly("shared::write", "remote");
        remote.complete(new RichToolOutput(List.of(new RichToolContent("text", "saved")), false));
        assertThat(notices.poll(5, TimeUnit.SECONDS)).contains("\"approval_id\":\"two\"", "\"tool_call_id\":\"b\"");
        when(port.personalFingerprint(any(), any(), any())).thenReturn(java.util.Optional.empty());
        personal.complete(ExternalToolDispatchPort.ApprovalOutcome.APPROVED);
        var events = done.get(5, TimeUnit.SECONDS);
        assertThat(order).containsExactly("shared::write", "remote", "a", second, "b");
        assertThat(turns.get()).isEqualTo(2);
        assertThat(events).anyMatch(e -> e instanceof StreamEvent.ToolResultEvent r
                && r.toolCallId().equals("b") && r.failed());
        org.mockito.Mockito.verify(ledger).markDeniedBeforeDispatch(any(), any(), any());
        org.mockito.Mockito.verify(port, org.mockito.Mockito.never()).resolvePersonalClient(any(), any(), any());
    }

    @Test
    void automaticOperationsWaitForTerminalResultAndNeverFollowAnAmbiguousTimeout() throws Exception {
        for (boolean timeout : List.of(false, true)) {
            var operation = new CompletableFuture<ToolCallResult>();
            var started = new CompletableFuture<Void>();
            var order = new java.util.concurrent.CopyOnWriteArrayList<String>();
            var done = batch((call, ctx) -> {
                order.add(call.name());
                if (call.index() == 0) {
                    started.complete(null);
                    return operation;
                }
                return CompletableFuture.completedFuture(new ToolCallResult.Success("b", "second", "done"));
            }, false).collectList().toFuture();
            started.get(5, TimeUnit.SECONDS);
            order.add("terminal");
            if (timeout) operation.completeExceptionally(new java.util.concurrent.TimeoutException());
            else operation.complete(new ToolCallResult.Success("a", "first", "done"));
            var events = done.get(5, TimeUnit.SECONDS);
            if (timeout) {
                assertThat(order).containsExactly("first", "terminal");
                assertThat(events.getLast()).isInstanceOfSatisfying(StreamEvent.FinishEvent.class,
                        finish -> assertThat(finish.reason()).isEqualTo(FinishReason.LIMIT_REACHED));
            } else {
                assertThat(order).containsExactly("first", "terminal", "second");
            }
        }
    }

    private static ToolLoopOrchestrator defaultOrchestrator() {
        var ledger = mock(ToolExecutionLedger.class);
        when(ledger.reserve(any(), any())).thenReturn(
                new ToolExecutionLedger.Reservation(
                        "test-reservation", true,
                        ToolExecutionLedger.State.RESERVED));
        when(ledger.markStarted(any(), any(), any())).thenReturn(true);
        when(ledger.markSucceeded(any(), any(), any())).thenReturn(true);
        return new ToolLoopOrchestrator(
                new DefaultToolDispatcher(
                        new BuiltInToolRegistry(List.of()),
                        mock(ExternalToolDispatchPort.class),
                        mock(AuditService.class),
                        new tools.jackson.databind.ObjectMapper(),
                        ledger),
                defaultProperties());
    }

    private static ToolExecutionProperties defaultProperties() {
        return new ToolExecutionProperties(
                ToolExecutionProperties.DEFAULT_MAX_CALLS,
                ToolExecutionProperties.DEFAULT_MAX_ITERATIONS,
                ToolExecutionProperties.DEFAULT_PER_CALL_TIMEOUT,
                ToolExecutionProperties.DEFAULT_WALL_CLOCK_TIMEOUT);
    }

    private static ChatCompletionRequest minimalRequest() {
        return new ChatCompletionRequest(
                "gpt-4o",
                List.of(new MessageEntry(
                        LlmRole.USER, "Hello", null, null)),
                true, null, null, null, null, null,
                null, null, null);
    }

    private static ToolDispatchContext minimalContext() {
        return new ToolDispatchContext(
                "test-tenant", "user-1", null, "corr-1", null);
    }

    @Test
    void cancelledSequenceNeverDispatchesQueuedCalls() {
        var calls = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var events = batch((call, context) -> {
            calls.add(call.name());
            return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                    call.toolCallId(), call.name(), "Tool execution was cancelled", true));
        }, false).collectList().block();
        assertThat(calls).containsExactly("first");
        assertThat(events).anyMatch(event -> event instanceof StreamEvent.ContentDelta content
                && content.text().contains("sequence cancelled"));
        assertThat(events.getLast()).isEqualTo(new StreamEvent.FinishEvent(FinishReason.STOP, null));
    }
}
