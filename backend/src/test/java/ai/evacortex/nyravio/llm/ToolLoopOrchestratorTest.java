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

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

class ToolLoopOrchestratorTest {

    // ── serializeToolCallsForHistory ────────────────────────────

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
    void serializeToolCallsForHistory_nullToolCallId() {
        List<AccumulatedToolCall> calls = List.of(
                new AccumulatedToolCall(0, null, "fn", "{}"));

        String json = ToolLoopOrchestrator
                .serializeToolCallsForHistory(calls);

        assertThat(json).contains("\"id\":\"\"");
    }

    // ── buildFollowUpRequest ───────────────────────────────────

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

        // original(1) + assistant(1) + tool(2) = 4
        assertThat(followUp.messages()).hasSize(4);
        assertThat(followUp.messages().get(2).content())
                .isEqualTo("res_a");
        assertThat(followUp.messages().get(3).content())
                .isEqualTo("Error: err_b");
    }

    // ── Reactive chain: pass-through ───────────────────────────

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
                .block(Duration.ofSeconds(5));

        assertThat(events).hasSize(2);
        assertThat(events.get(0)).isInstanceOf(
                StreamEvent.ContentDelta.class);
        assertThat(events.get(1)).isInstanceOf(
                StreamEvent.FinishEvent.class);
        assertThat(((StreamEvent.FinishEvent) events.get(1)).reason())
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
                .block(Duration.ofSeconds(5));

        assertThat(events).hasSize(4);
        assertThat(events.get(0))
                .isEqualTo(new StreamEvent.ContentDelta("A"));
        assertThat(events.get(1))
                .isEqualTo(new StreamEvent.ContentDelta("B"));
        assertThat(events.get(2))
                .isEqualTo(new StreamEvent.ContentDelta("C"));
    }

    // ── Reactive chain: single tool call iteration ─────────────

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
                .block(Duration.ofSeconds(5));

        assertThat(turn.get()).isEqualTo(2);

        assertThat(events.get(0))
                .isInstanceOf(StreamEvent.ToolCallDelta.class);
        assertThat(events.get(1))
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

    // ── Reactive chain: parallel tool calls ────────────────────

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
                .block(Duration.ofSeconds(5));

        assertThat(dispatchCount.get()).isEqualTo(2);

        long toolResults = events.stream()
                .filter(e -> e instanceof StreamEvent.ToolResultEvent)
                .count();
        assertThat(toolResults).isEqualTo(2);
    }

    // ── Reactive chain: two-iteration loop ─────────────────────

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
                .block(Duration.ofSeconds(5));

        assertThat(turn.get()).isEqualTo(3);

        long toolResults = events.stream()
                .filter(e -> e instanceof StreamEvent.ToolResultEvent)
                .count();
        assertThat(toolResults).isEqualTo(2);
    }

    // ── Reactive chain: iteration limit ────────────────────────

    @Test
    void iterationLimitProducesErrorFinish() {
        ToolDispatcher dispatcher = (call, ctx) ->
                CompletableFuture.completedFuture(
                        new ToolCallResult.Success(
                                call.toolCallId(), call.name(), "ok"));

        ToolExecutionProperties props =
                new ToolExecutionProperties(64, 1, 30, 120);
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
                .block(Duration.ofSeconds(5));

        assertThat(turn.get()).isEqualTo(1);

        StreamEvent last = events.get(events.size() - 1);
        assertThat(last).isInstanceOf(StreamEvent.FinishEvent.class);
        StreamEvent.FinishEvent finish =
                (StreamEvent.FinishEvent) last;
        assertThat(finish.reason()).isEqualTo(FinishReason.ERROR);
        assertThat(finish.errorDetail())
                .contains("iteration limit");
    }

    // ── Reactive chain: wall-clock timeout ─────────────────────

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
                new ToolExecutionProperties(64, 10, 30, 1);
        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(slowDispatcher, props);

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
                .block(Duration.ofSeconds(10));

        assertThat(turn.get()).isEqualTo(1);

        StreamEvent last = events.get(events.size() - 1);
        assertThat(last).isInstanceOf(StreamEvent.FinishEvent.class);
        assertThat(((StreamEvent.FinishEvent) last).reason())
                .isEqualTo(FinishReason.ERROR);
        assertThat(((StreamEvent.FinishEvent) last).errorDetail())
                .contains("timed out");
    }

    // ── Reactive chain: dispatcher failure ─────────────────────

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
                .block(Duration.ofSeconds(5));

        assertThat(events).anyMatch(e ->
                e instanceof StreamEvent.ToolResultEvent tre
                && tre.content().contains("Error: tool not found"));
    }

    // ── Reactive chain: per-call timeout ───────────────────────

    @Test
    void perCallTimeoutProducesFailureResult() {
        ToolDispatcher neverCompletes = (call, ctx) ->
                new CompletableFuture<>();

        ToolExecutionProperties props =
                new ToolExecutionProperties(64, 10, 1, 120);
        ToolLoopOrchestrator orchestrator =
                new ToolLoopOrchestrator(neverCompletes, props);

        AtomicInteger turn = new AtomicInteger(0);
        ToolLoopOrchestrator.DispatchFunction dispatchFn =
                (req, rt, adp) -> {
                    if (turn.getAndIncrement() == 0) {
                        return Flux.just(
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
                .block(Duration.ofSeconds(10));

        assertThat(events).anyMatch(e ->
                e instanceof StreamEvent.ToolResultEvent tre
                && tre.content().contains(
                        "Tool execution failed"));
    }

    // ── Reactive chain: async exception ────────────────────────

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
                .block(Duration.ofSeconds(5));

        assertThat(events).anyMatch(e ->
                e instanceof StreamEvent.ToolResultEvent tre
                && tre.content().contains(
                        "Tool execution failed"));
    }

    // ── Reactive chain: synchronous exception ──────────────────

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
                .block(Duration.ofSeconds(5));

        assertThat(events).anyMatch(e ->
                e instanceof StreamEvent.ToolResultEvent tre
                && tre.content().contains(
                        "Tool dispatch failed"));
    }

    // ── Reactive chain: status events ──────────────────────────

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
                .block(Duration.ofSeconds(5));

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

    // ── Reactive chain: empty tool calls ───────────────────────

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
                .block(Duration.ofSeconds(5));

        assertThat(events).noneMatch(e ->
                e instanceof StreamEvent.ToolResultEvent);
        assertThat(events).noneMatch(e ->
                e instanceof StreamEvent.StatusEvent);
    }

    // ── Reactive chain: follow-up request ──────────────────────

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
                .block(Duration.ofSeconds(5));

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

    // ── Reactive chain: mixed content + tool calls ─────────────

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
                .block(Duration.ofSeconds(5));

        assertThat(events.get(0))
                .isInstanceOf(StreamEvent.ContentDelta.class);
        assertThat(events).anyMatch(e ->
                e instanceof StreamEvent.ToolResultEvent);
    }

    // ── Reactive chain: dispatcher context ─────────────────────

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
                .block(Duration.ofSeconds(5));

        assertThat(capturedCall.get().name())
                .isEqualTo("get_weather");
        assertThat(capturedCall.get().arguments())
                .isEqualTo("{\"city\":\"NYC\"}");
        assertThat(capturedCall.get().toolCallId())
                .isEqualTo("c1");
        assertThat(capturedCtx.get()).isSameAs(context);
    }

    // ── helpers ────────────────────────────────────────────────

    private static ToolLoopOrchestrator defaultOrchestrator() {
        return new ToolLoopOrchestrator(
                new DefaultToolDispatcher(), defaultProperties());
    }

    private static ToolExecutionProperties defaultProperties() {
        return new ToolExecutionProperties(64, 10, 30, 120);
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
}
