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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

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

    public Flux<StreamEvent> execute(
            ChatCompletionRequest request,
            ProviderRoute route,
            LlmAdapter adapter,
            ToolDispatchContext context,
            DispatchFunction dispatchFn) {

        return execute(request, route, adapter, context,
                dispatchFn, null);
    }

    public Flux<StreamEvent> execute(
            ChatCompletionRequest request,
            ProviderRoute route,
            LlmAdapter adapter,
            ToolDispatchContext context,
            DispatchFunction dispatchFn,
            ToolLoopLimits limits) {

        int maxIter = limits != null
                ? limits.maxIterations()
                : properties.maxIterations();
        int maxCalls = limits != null
                ? limits.maxCallsPerResponse()
                : properties.maxCallsPerResponse();
        long perCallTimeout = limits != null
                ? limits.perCallTimeoutSeconds()
                : properties.perCallTimeoutSeconds();
        long wallClock = limits != null
                ? limits.wallClockTimeoutSeconds()
                : properties.wallClockTimeoutSeconds();

        Instant deadline = Instant.now().plus(
                Duration.ofSeconds(wallClock));

        ToolDispatchContext effectiveContext = context.toolInvocationCounters() != null
                ? context
                : context.withToolInvocationCounters(
                        new ConcurrentHashMap<String, AtomicInteger>());

        return executeIteration(request, route, adapter,
                effectiveContext, dispatchFn, 0, deadline,
                maxIter, maxCalls, perCallTimeout);
    }

    private Flux<StreamEvent> executeIteration(
            ChatCompletionRequest request,
            ProviderRoute route,
            LlmAdapter adapter,
            ToolDispatchContext context,
            DispatchFunction dispatchFn,
            int iteration,
            Instant deadline,
            int maxIter,
            int maxCalls,
            long perCallTimeout) {

        if (iteration >= maxIter) {
            log.warn("Tool loop iteration limit reached ({}) "
                    + "(correlationId={})",
                    maxIter, context.correlationId());
            return Flux.just(new StreamEvent.FinishEvent(
                    FinishReason.LIMIT_REACHED,
                    "Iteration limit reached (" + maxIter + ")"));
        }

        if (Instant.now().isAfter(deadline)) {
            log.warn("Tool loop wall-clock timeout "
                    + "(correlationId={})",
                    context.correlationId());
            return Flux.just(new StreamEvent.FinishEvent(
                    FinishReason.LIMIT_REACHED,
                    "Wall-clock timeout exceeded"));
        }

        ToolCallAccumulator accumulator =
                new ToolCallAccumulator(maxCalls);

        return dispatchFn.dispatch(request, route, adapter)
                .doOnNext(accumulator::observe)
                .concatWith(Flux.defer(() ->
                        continueIfToolCalls(
                                request, route, adapter, context,
                                dispatchFn, accumulator,
                                iteration, deadline,
                                maxIter, maxCalls,
                                perCallTimeout)));
    }

    private Flux<StreamEvent> continueIfToolCalls(
            ChatCompletionRequest request,
            ProviderRoute route,
            LlmAdapter adapter,
            ToolDispatchContext context,
            DispatchFunction dispatchFn,
            ToolCallAccumulator accumulator,
            int iteration,
            Instant deadline,
            int maxIter,
            int maxCalls,
            long perCallTimeout) {

        if (accumulator.hasMalformedToolCalls()) {
            log.warn("Provider returned an invalid tool-call envelope "
                    + "(correlationId={})", context.correlationId());
            return Flux.just(new StreamEvent.FinishEvent(
                    FinishReason.ERROR, "Invalid provider tool-call response"));
        }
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
                dispatchInitialCalls(calls, context, perCallTimeout)
                .flatMapMany(initialResults -> {
                    Flux<StreamEvent> approvalEvents =
                            emitApprovalRequired(initialResults);

                    Flux<StreamEvent> resolveAndContinue =
                            resolveApprovalsAsync(
                                    initialResults, perCallTimeout)
                            .flatMapMany(results -> {
                                Flux<StreamEvent> resultEvents =
                                        emitToolResults(results);

                                Flux<StreamEvent> completedStatus =
                                        Flux.just(
                                        new StreamEvent.StatusEvent(
                                                null,
                                                "tool_execution",
                                                "Tool execution "
                                                        + "completed",
                                                StatusPhase
                                                        .COMPLETED));

                                Flux<StreamEvent> iterationDone =
                                        Flux.just(
                                        new StreamEvent
                                                .IterationComplete(
                                                iteration));

                                ChatCompletionRequest followUp =
                                        buildFollowUpRequest(
                                                request, calls,
                                                results);

                                Flux<StreamEvent> nextTurn =
                                        executeIteration(
                                                followUp, route,
                                                adapter, context,
                                                dispatchFn,
                                                iteration + 1,
                                                deadline,
                                                maxIter, maxCalls,
                                                perCallTimeout);

                                return Flux.concat(resultEvents,
                                        completedStatus,
                                        iterationDone, nextTurn);
                            });

                    return Flux.concat(approvalEvents,
                            resolveAndContinue);
                });

        return Flux.concat(statusEvents, dispatchAndRecurse);
    }

    private Mono<List<ToolCallResult>> dispatchInitialCalls(
            List<AccumulatedToolCall> calls,
            ToolDispatchContext context,
            long perCallTimeout) {

        return Mono.fromCallable(() -> {
            List<CompletableFuture<ToolCallResult>> futures =
                    calls.stream()
                            .map(call -> dispatchWithTimeout(
                                    call, context, perCallTimeout))
                            .toList();

            CompletableFuture.allOf(
                    futures.toArray(CompletableFuture[]::new))
                    .join();

            return futures.stream()
                    .map(CompletableFuture::join)
                    .toList();
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private Flux<StreamEvent> emitApprovalRequired(
            List<ToolCallResult> results) {
        return Flux.fromIterable(results)
                .filter(r -> r instanceof
                        ToolCallResult.ApprovalPending)
                .map(r -> {
                    ToolCallResult.ApprovalPending ap =
                            (ToolCallResult.ApprovalPending) r;
                    return (StreamEvent) new StreamEvent
                            .ApprovalRequired(
                            ap.approvalId(),
                            ap.toolName(),
                            ap.request().toolDescription(),
                            ap.request().arguments(),
                            ap.request().serverDisplayName(),
                            ap.request().personal());
                });
    }

    private Mono<List<ToolCallResult>> resolveApprovalsAsync(
            List<ToolCallResult> initialResults,
            long perCallTimeout) {
        boolean hasPending = initialResults.stream()
                .anyMatch(r -> r instanceof
                        ToolCallResult.ApprovalPending);
        if (!hasPending) {
            return Mono.just(initialResults);
        }
        return Mono.fromCallable(() ->
                resolveApprovals(initialResults, perCallTimeout))
                .subscribeOn(Schedulers.boundedElastic());
    }

    private List<ToolCallResult> resolveApprovals(
            List<ToolCallResult> results,
            long perCallTimeout) {

        boolean hasPending = results.stream()
                .anyMatch(r -> r instanceof
                        ToolCallResult.ApprovalPending);
        if (!hasPending) {
            return results;
        }

        List<ToolCallResult> resolved = new ArrayList<>(
                results.size());

        for (ToolCallResult result : results) {
            if (result instanceof ToolCallResult.ApprovalPending ap) {
                log.info("Awaiting approval for tool '{}' "
                        + "(approvalId={})",
                        ap.toolName(), ap.approvalId());
                try {
                    ToolCallResult finalResult =
                            ap.resolvedFuture()
                                    .orTimeout(
                                            perCallTimeout + 130,
                                            TimeUnit.SECONDS)
                                    .join();
                    resolved.add(finalResult);
                } catch (Exception e) {
                    log.warn("Approval future failed for '{}': {}",
                            ap.toolName(), e.getMessage());
                    resolved.add(new ToolCallResult.Failure(
                            ap.toolCallId(), ap.toolName(),
                            "Tool approval timed out or failed"));
                }
            } else {
                resolved.add(result);
            }
        }

        return resolved;
    }

    private CompletableFuture<ToolCallResult> dispatchWithTimeout(
            AccumulatedToolCall call,
            ToolDispatchContext context,
            long perCallTimeout) {
        try {
            return dispatcher.dispatch(call, context)
                    .orTimeout(perCallTimeout, TimeUnit.SECONDS)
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
                .flatMapIterable(result -> {
                    List<StreamEvent> events = new ArrayList<>();
                    String content = switch (result) {
                        case ToolCallResult.Success s ->
                                s.content();
                        case ToolCallResult.Failure f ->
                                "Error: " + f.errorMessage();
                        case ToolCallResult.SideEffectAck a ->
                                "Action dispatched";
                        case ToolCallResult.ApprovalPending ap ->
                                "Tool approval pending";
                    };
                    events.add(new StreamEvent.ToolResultEvent(
                            result.toolCallId(), content));
                    return events;
                });
    }

    ChatCompletionRequest buildFollowUpRequest(
            ChatCompletionRequest original,
            List<AccumulatedToolCall> calls,
            List<ToolCallResult> results) {

        List<MessageEntry> messages =
                new ArrayList<>(original.messages());

        String toolCallsJson = serializeToolCallsForHistory(calls);
        messages.add(new MessageEntry(
                LlmRole.ASSISTANT, null, null, toolCallsJson));

        for (ToolCallResult result : results) {
            if (result instanceof ToolCallResult.ApprovalPending) {
                // A pending approval cannot be presented as a completed tool call.
                throw new IllegalStateException("Unresolved tool approval in model continuation");
            }
            String content = switch (result) {
                case ToolCallResult.Success s -> s.content();
                case ToolCallResult.Failure f ->
                        "Error: " + f.errorMessage();
                case ToolCallResult.SideEffectAck a ->
                        "Action dispatched";
                case ToolCallResult.ApprovalPending ap ->
                        "Tool approval pending";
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

    public static String serializeToolCallsForHistory(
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
            sb.append(escapeJson(call.arguments() == null
                    || call.arguments().isBlank() ? "{}" : call.arguments()));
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
