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

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Server-driven tool loop orchestrator. Accumulates tool call
 * fragments from the model's stream, dispatches them, and
 * re-invokes the model with tool results — repeating until the
 * model stops requesting tools or safety bounds are reached.
 *
 * <p>Spec reference: tool-execution.md §3.4–§3.11,
 * llm-provider-abstraction.md §3.13.
 */
@Service
public class ToolLoopOrchestrator {

    private static final Logger log =
            LoggerFactory.getLogger(ToolLoopOrchestrator.class);

    private final ToolDispatcher dispatcher;
    private final ToolExecutionProperties properties;

    public ToolLoopOrchestrator(ToolDispatcher dispatcher,
                                ToolExecutionProperties properties) {
        this.dispatcher = dispatcher;
        this.properties = properties;
        log.info("ToolLoopOrchestrator initialized "
                + "(maxIterations={}, maxCalls={}, "
                + "wallClockTimeout={}s)",
                properties.maxIterations(),
                properties.maxCallsPerResponse(),
                properties.wallClockTimeoutSeconds());
    }

    /**
     * Executes a chat completion with server-driven tool loop
     * support. If the model does not request tools, the stream
     * passes through unchanged.
     */
    public Flux<StreamEvent> execute(
            ChatCompletionRequest request,
            ProviderRoute route,
            LlmAdapter adapter,
            ToolDispatchContext context,
            DispatchFunction dispatchFn) {

        Instant deadline = Instant.now().plus(Duration.ofSeconds(
                properties.wallClockTimeoutSeconds()));

        return executeIteration(request, route, adapter,
                context, dispatchFn, 0, deadline);
    }

    private Flux<StreamEvent> executeIteration(
            ChatCompletionRequest request,
            ProviderRoute route,
            LlmAdapter adapter,
            ToolDispatchContext context,
            DispatchFunction dispatchFn,
            int iteration,
            Instant deadline) {

        if (iteration >= properties.maxIterations()) {
            log.warn("Tool loop iteration limit reached ({}) "
                    + "(correlationId={})",
                    properties.maxIterations(),
                    context.correlationId());
            return Flux.just(new StreamEvent.FinishEvent(
                    FinishReason.ERROR,
                    "Tool execution iteration limit exceeded"));
        }

        if (Instant.now().isAfter(deadline)) {
            log.warn("Tool loop wall-clock timeout "
                    + "(correlationId={})",
                    context.correlationId());
            return Flux.just(new StreamEvent.FinishEvent(
                    FinishReason.ERROR,
                    "Tool execution timed out"));
        }

        ToolCallAccumulator accumulator =
                new ToolCallAccumulator(
                        properties.maxCallsPerResponse());

        return dispatchFn.dispatch(request, route, adapter)
                .doOnNext(accumulator::observe)
                .concatWith(Flux.defer(() ->
                        continueIfToolCalls(
                                request, route, adapter, context,
                                dispatchFn, accumulator,
                                iteration, deadline)));
    }

    private Flux<StreamEvent> continueIfToolCalls(
            ChatCompletionRequest request,
            ProviderRoute route,
            LlmAdapter adapter,
            ToolDispatchContext context,
            DispatchFunction dispatchFn,
            ToolCallAccumulator accumulator,
            int iteration,
            Instant deadline) {

        if (!accumulator.hasToolCalls()) {
            return Flux.empty();
        }

        List<AccumulatedToolCall> calls =
                accumulator.getAccumulatedCalls();

        log.info("Tool loop iteration {} — dispatching {} "
                + "tool call(s) (correlationId={})",
                iteration, calls.size(),
                context.correlationId());

        Flux<StreamEvent> statusEvents = Flux.fromIterable(calls)
                .map(call -> new StreamEvent.StatusEvent(
                        call.toolCallId(),
                        "Executing tool: " + call.name(),
                        null, StatusPhase.STARTED));

        Flux<StreamEvent> dispatchAndRecurse =
                dispatchAllCalls(calls, context)
                .flatMapMany(results -> {
                    Flux<StreamEvent> resultEvents =
                            emitToolResults(results);

                    Flux<StreamEvent> completedStatus = Flux.just(
                            new StreamEvent.StatusEvent(
                                    null, "tool_execution",
                                    "Tool execution completed",
                                    StatusPhase.COMPLETED));

                    ChatCompletionRequest followUp =
                            buildFollowUpRequest(
                                    request, calls, results);

                    Flux<StreamEvent> nextTurn =
                            executeIteration(
                                    followUp, route, adapter,
                                    context, dispatchFn,
                                    iteration + 1, deadline);

                    return Flux.concat(resultEvents,
                            completedStatus, nextTurn);
                });

        return Flux.concat(statusEvents, dispatchAndRecurse);
    }

    private Mono<List<ToolCallResult>> dispatchAllCalls(
            List<AccumulatedToolCall> calls,
            ToolDispatchContext context) {

        return Mono.fromCallable(() -> {
            List<CompletableFuture<ToolCallResult>> futures =
                    calls.stream()
                            .map(call -> dispatchWithTimeout(
                                    call, context))
                            .toList();

            CompletableFuture.allOf(
                    futures.toArray(CompletableFuture[]::new))
                    .join();

            return futures.stream()
                    .map(CompletableFuture::join)
                    .toList();
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private CompletableFuture<ToolCallResult> dispatchWithTimeout(
            AccumulatedToolCall call,
            ToolDispatchContext context) {
        try {
            return dispatcher.dispatch(call, context)
                    .orTimeout(
                            properties.perCallTimeoutSeconds(),
                            TimeUnit.SECONDS)
                    .exceptionally(ex -> new ToolCallResult.Failure(
                            call.toolCallId(), call.name(),
                            "Tool execution failed: "
                                    + ex.getMessage()));
        } catch (Exception e) {
            log.warn("Tool dispatch threw for '{}' "
                    + "(correlationId={}): {}",
                    call.name(), context.correlationId(),
                    e.getMessage());
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Failure(
                            call.toolCallId(), call.name(),
                            "Tool dispatch failed: "
                                    + e.getMessage()));
        }
    }

    private Flux<StreamEvent> emitToolResults(
            List<ToolCallResult> results) {
        return Flux.fromIterable(results)
                .map(result -> {
                    String content = switch (result) {
                        case ToolCallResult.Success s ->
                                s.content();
                        case ToolCallResult.Failure f ->
                                "Error: " + f.errorMessage();
                    };
                    return new StreamEvent.ToolResultEvent(
                            result.toolCallId(), content);
                });
    }

    ChatCompletionRequest buildFollowUpRequest(
            ChatCompletionRequest original,
            List<AccumulatedToolCall> calls,
            List<ToolCallResult> results) {

        List<MessageEntry> messages =
                new ArrayList<>(original.messages());

        // Assistant message with tool calls
        String toolCallsJson = serializeToolCallsForHistory(calls);
        messages.add(new MessageEntry(
                LlmRole.ASSISTANT, null, null, toolCallsJson));

        // Tool result messages
        for (ToolCallResult result : results) {
            String content = switch (result) {
                case ToolCallResult.Success s -> s.content();
                case ToolCallResult.Failure f ->
                        "Error: " + f.errorMessage();
            };
            messages.add(new MessageEntry(
                    LlmRole.TOOL, content,
                    result.toolCallId(), null));
        }

        return new ChatCompletionRequest(
                original.modelIdentifier(),
                List.copyOf(messages),
                original.streaming(),
                original.samplingParameters(),
                original.maxOutputTokens(),
                original.tools(),
                original.responseFormat(),
                original.thinkingBudget(),
                original.routingHints(),
                original.metadata(),
                original.auxiliaryFields());
    }

    static String serializeToolCallsForHistory(
            List<AccumulatedToolCall> calls) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < calls.size(); i++) {
            if (i > 0) {
                sb.append(",");
            }
            AccumulatedToolCall call = calls.get(i);
            sb.append("{\"id\":\"");
            sb.append(escapeJson(call.toolCallId()));
            sb.append("\",\"type\":\"function\",\"function\":{\"name\":\"");
            sb.append(escapeJson(call.name()));
            sb.append("\",\"arguments\":\"");
            sb.append(escapeJson(call.arguments()));
            sb.append("\"}}");
        }
        sb.append("]");
        return sb.toString();
    }

    private static String escapeJson(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format(Locale.ROOT,
                                "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    @FunctionalInterface
    public interface DispatchFunction {
        Flux<StreamEvent> dispatch(
                ChatCompletionRequest request,
                ProviderRoute route,
                LlmAdapter adapter);
    }
}
