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

import ai.evacortex.nyravio.common.AsyncContextSnapshot;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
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

    private static final String TOTAL_CALLS_KEY = "__total_request_tool_calls__";

    private final ToolDispatcher dispatcher;
    private final ToolExecutionProperties properties;
    private final long maxGenerationSeconds;

    public ToolLoopOrchestrator(ToolDispatcher dispatcher,
                                ToolExecutionProperties properties) {
        this(dispatcher, properties, new CompletionProperties(0, 0, 0, 0, 0));
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ToolLoopOrchestrator(ToolDispatcher dispatcher, ToolExecutionProperties properties,
                                CompletionProperties completion) {
        this.maxGenerationSeconds = completion.maxGenerationSeconds();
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

        // Capture authoritative context snapshot once, before any thread hops.
        // All downstream lifecycle steps use this snapshot rather than
        // re-capturing from ambient ThreadLocal, which may be empty on
        // Reactor continuation threads.
        AsyncContextSnapshot authSnapshot =
                AsyncContextSnapshot.captureRequiringTenant();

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

        // Tool execution is a command, not a replayable observable. Even a
        // stateless completion without chat persistence must not re-execute
        // external side-effects on a second subscription to this publisher.
        AtomicBoolean subscribed = new AtomicBoolean();
        return Flux.defer(() -> {
            if (!subscribed.compareAndSet(false, true)) {
                return Flux.error(new IllegalStateException(
                        "Tool-loop execution is single-use"));
            }
            // Both clocks start at subscription. Expiry of tool authority must
            // prevent late side effects without truncating an active answer.
            long generationSeconds = limits == null ? maxGenerationSeconds
                    : Math.min(maxGenerationSeconds, wallClock);
            Instant deadline = Instant.now().plusSeconds(Math.min(wallClock, generationSeconds));

            ExecutionControl control = new ExecutionControl(
                    deadline, properties.maxConcurrentCalls(),
                    properties.maxTotalResultBytes(), properties.maxCostUnits());
            ToolDispatchContext effectiveContext = (context.toolInvocationCounters() != null
                    ? context
                    : context.withToolInvocationCounters(
                            new ConcurrentHashMap<String, AtomicInteger>()))
                    .withExecutionControl(control);

            AtomicBoolean completed = new AtomicBoolean();
            var state = new ProviderContinuation(route, request.modelIdentifier());
            var scoped = route == null ? null : new ProviderRoute(
                    route.connection(), route.tenantId(), route.correlationId(), state);
            return executeIteration(request, scoped, adapter,
                    effectiveContext, dispatchFn, 0, deadline,
                    maxIter, maxCalls, perCallTimeout, authSnapshot)
                    .doOnComplete(() -> completed.set(true))
                    .take(Duration.ofSeconds(generationSeconds))
                    .concatWith(Flux.defer(() -> {
                        if (completed.get()) return Flux.empty();
                        control.cancel();
                        return Flux.just(new StreamEvent.FinishEvent(
                                FinishReason.LIMIT_REACHED, "Execution deadline exceeded"));
                    }))
                    .doFinally(signal -> { state.close(); control.cancel(); });
        });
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
            long perCallTimeout,
            AsyncContextSnapshot snapshot) {

        // An ambiguous remote timeout cancels the request-wide execution.
        // Never start another provider turn after that cancellation.
        if (context.executionControl() != null
                && !context.executionControl().isActive()) {
            return Flux.just(new StreamEvent.FinishEvent(
                    FinishReason.LIMIT_REACHED,
                    "Tool execution cancelled or deadline exceeded"));
        }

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

        // Install authoritative context before invoking the dispatch function.
        // CompletionService.dispatch() captures its own snapshot internally;
        // wrapping the call ensures that capture sees the correct tenant
        // even when this method runs on a Reactor continuation thread.
        Flux<StreamEvent> modelStream;
        try {
            modelStream = snapshot.wrap(
                    () -> dispatchFn.dispatch(request, route, adapter)).call();
        } catch (RuntimeException e) {
            return Flux.error(e);
        } catch (Exception e) {
            return Flux.error(e);
        }

        return LlmAdapter.normalizeTurn(modelStream)
                .doOnNext(accumulator::observe)
                .concatWith(Flux.defer(() ->
                        continueIfToolCalls(
                                request, route, adapter, context,
                                dispatchFn, accumulator,
                                iteration, deadline,
                                maxIter, maxCalls,
                                perCallTimeout, snapshot)));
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
            long perCallTimeout,
            AsyncContextSnapshot snapshot) {

        // Refusal terminates the turn even if a partial tool call preceded it.
        if (accumulator.finishReason() == FinishReason.CONTENT_FILTER) return Flux.empty();
        if (accumulator.hasMalformedToolCalls()) {
            log.warn("Provider returned an invalid tool-call envelope "
                    + "(correlationId={})", context.correlationId());
            return Flux.just(new StreamEvent.FinishEvent(
                    FinishReason.ERROR, "Invalid provider tool-call response"));
        }
        if (!accumulator.hasToolCalls()) {
            return Flux.empty();
        }
        if (request.isBackgroundTask()) {
            return Flux.just(new StreamEvent.FinishEvent(
                    FinishReason.ERROR, "Background generation cannot invoke tools"));
        }
        // A provider can take longer than the entire tool-loop deadline to
        // produce its function arguments. Never begin a new external action
        // after that deadline, even if the iteration started in time.
        if (!Instant.now().isBefore(deadline)) {
            return Flux.just(new StreamEvent.FinishEvent(
                    FinishReason.LIMIT_REACHED,
                    "Wall-clock timeout exceeded before tool dispatch"));
        }
        // Reserve one final model turn to interpret tool results. Running a
        // side-effect tool on the last permitted turn would strand its result
        // without a chance to generate a final answer.
        if (iteration + 1 >= maxIter) {
            return Flux.just(new StreamEvent.FinishEvent(
                    FinishReason.LIMIT_REACHED,
                    "Iteration limit reached (" + maxIter
                            + ") before tool dispatch"));
        }

        List<AccumulatedToolCall> calls =
                accumulator.getAccumulatedCalls();

        java.util.Set<String> validatedTools = accumulator.validatedToolNames();
        if (validatedTools == null) {
            log.warn("No validated tool set for iteration {} "
                    + "(correlationId={})", iteration, context.correlationId());
            return Flux.just(new StreamEvent.FinishEvent(
                    FinishReason.ERROR,
                    "Pipeline did not confirm tool authorization for this iteration"));
        }
        ToolDispatchContext iterationContext =
                context.withAllowedToolNames(validatedTools);

        AtomicInteger cumulative = iterationContext.toolInvocationCounters()
                .computeIfAbsent(TOTAL_CALLS_KEY, ignored -> new AtomicInteger());
        while (true) {
            int used = cumulative.get();
            if (calls.size() > maxCalls - used) {
                return Flux.just(new StreamEvent.FinishEvent(
                        FinishReason.LIMIT_REACHED,
                        "Request-wide tool call limit reached (" + maxCalls + ")"));
            }
            if (cumulative.compareAndSet(used, used + calls.size())) {
                break;
            }
        }

        log.info("Tool loop iteration {} — dispatching {} "
                + "tool call(s) (correlationId={})",
                iteration, calls.size(),
                iterationContext.correlationId());

        Flux<StreamEvent> statusEvents = Flux.fromIterable(calls)
                .map(call -> new StreamEvent.StatusEvent(
                        call.toolCallId(),
                        "Executing tool: " + call.name(),
                        null, StatusPhase.STARTED));

        Flux<StreamEvent> dispatchAndRecurse =
                withinToolWindow(dispatchInitialCalls(calls, iterationContext, perCallTimeout, deadline,
                        snapshot, accumulator.validatedRequest()), deadline)
                .flatMapMany(initialResults -> {
                    Flux<StreamEvent> approvalEvents =
                            emitApprovalRequired(initialResults);

                    Flux<StreamEvent> resolveAndContinue =
                            withinToolWindow(resolveApprovalsAsync(
                                    initialResults, perCallTimeout,
                                    iterationContext.executionControl(), deadline,
                                    snapshot), deadline)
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

                                ChatCompletionRequest validated = accumulator.validatedRequest();
                                ChatCompletionRequest followUp = validated != null
                                        ? buildFollowUpRequest(validated, calls, results)
                                        : buildFollowUpRequest(withValidatedTools(request, validatedTools), calls, results,
                                                accumulator.validatedAux(), accumulator.validatedMessages());

                                if (route != null) route.continuation().bind(followUp.messages(), results);
                                Flux<StreamEvent> nextTurn =
                                        executeIteration(
                                                followUp, route,
                                                adapter, context,
                                                dispatchFn,
                                                iteration + 1,
                                                deadline,
                                                maxIter, maxCalls,
                                                perCallTimeout,
                                                snapshot);

                                return Flux.concat(resultEvents,
                                        completedStatus,
                                        iterationDone, nextTurn);
                            });

                    return Flux.concat(approvalEvents,
                            resolveAndContinue);
                });

        // A scheduler can begin the dispatch worker after the checked
        // deadline. Preserve the typed terminal status, not a generic 500,
        // when that worker refuses to start any external operation.
        return Flux.concat(statusEvents, dispatchAndRecurse
                .onErrorResume(ToolLoopDeadlineExceeded.class,
                        ignored -> Flux.just(new StreamEvent.FinishEvent(
                                FinishReason.LIMIT_REACHED,
                                "Tool execution deadline exceeded"))));
    }

    private static <T> Mono<T> withinToolWindow(Mono<T> work, Instant deadline) {
        return Mono.defer(() -> {
            Duration remaining = Duration.between(Instant.now(), deadline);
            if (!remaining.isPositive()) return Mono.error(new ToolLoopDeadlineExceeded());
            return work.timeout(remaining, Mono.error(new ToolLoopDeadlineExceeded()));
        });
    }

    /** A typed deadline failure, distinct from an external tool failure. */
    private static final class ToolLoopDeadlineExceeded extends RuntimeException {
        ToolLoopDeadlineExceeded() {
            super("Tool-loop deadline exceeded before dispatch");
        }
    }

    int dispatchConcurrency(List<AccumulatedToolCall> calls, ChatCompletionRequest validated) {
        if (validated == null || !validated.capabilities().contains(
                ai.evacortex.nyravio.model.ModelCapability.PARALLEL_FUNCTION_CALLING)) return 1;
        return calls.stream().allMatch(call -> dispatcher.canRunConcurrently(call.name()))
                ? properties.maxConcurrentCalls() : 1;
    }

    private Mono<List<ToolCallResult>> dispatchInitialCalls(
            List<AccumulatedToolCall> calls,
            ToolDispatchContext context,
            long perCallTimeout,
            Instant deadline,
            AsyncContextSnapshot snapshot,
            ChatCompletionRequest validated) {

        int concurrency = dispatchConcurrency(calls, validated);
        return Flux.fromIterable(calls)
                .flatMapSequential(call -> Mono.defer(() -> {
                    if (!Instant.now().isBefore(deadline)
                            || context.executionControl() != null
                            && !context.executionControl().isActive()) {
                        return Mono.error(new ToolLoopDeadlineExceeded());
                    }
                    return Mono.fromCallable(snapshot.wrap(() ->
                            dispatchWithTimeout(call, context, perCallTimeout)))
                            .flatMap(Mono::fromFuture)
                            .subscribeOn(Schedulers.boundedElastic());
                }), concurrency, 1)
                .collectList();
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
                            ap.request().personal(), ap.toolCallId());
                });
    }

    private Mono<List<ToolCallResult>> resolveApprovalsAsync(
            List<ToolCallResult> initialResults,
            long perCallTimeout, ExecutionControl control, Instant deadline,
            AsyncContextSnapshot snapshot) {
        boolean hasPending = initialResults.stream()
                .anyMatch(r -> r instanceof
                        ToolCallResult.ApprovalPending);
        if (!hasPending) {
            return Mono.just(initialResults);
        }
        return Mono.fromCallable(snapshot.wrap(() ->
                resolveApprovals(initialResults, perCallTimeout, control, deadline)))
                .subscribeOn(Schedulers.boundedElastic());
    }

    private List<ToolCallResult> resolveApprovals(
            List<ToolCallResult> results,
            long perCallTimeout, ExecutionControl control, Instant deadline) {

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
                    long remainingMillis = java.time.Duration.between(
                            Instant.now(), deadline).toMillis();
                    if (remainingMillis <= 0 || control != null && !control.isActive()) {
                        if (control != null) control.cancel();
                        throw new ToolLoopDeadlineExceeded();
                    }
                    long permittedMillis = Math.min(remainingMillis,
                            TimeUnit.SECONDS.toMillis(perCallTimeout + 130));
                    ToolCallResult finalResult = ap.resolvedFuture()
                            .get(Math.max(1, permittedMillis), TimeUnit.MILLISECONDS);
                    if (control != null && !control.isActive()) {
                        throw new ToolLoopDeadlineExceeded();
                    }
                    resolved.add(finalResult);
                } catch (ToolLoopDeadlineExceeded overdue) {
                    throw overdue;
                } catch (java.util.concurrent.TimeoutException e) {
                    if (control != null) control.cancel();
                    throw new ToolLoopDeadlineExceeded();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    if (control != null) control.cancel();
                    throw new ToolLoopDeadlineExceeded();
                } catch (Exception e) {
                    log.warn("Approval future failed for '{}'",
                            ap.toolName());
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
                    .exceptionally(ex -> {
                        // A timed-out mutating HTTP call may have committed on
                        // the remote side. Cancel the entire execution and
                        // never silently retry under a new tool-call ID.
                        Throwable root = ex instanceof java.util.concurrent.CompletionException
                                && ex.getCause() != null ? ex.getCause() : ex;
                        if (root instanceof java.util.concurrent.TimeoutException) {
                            if (context.executionControl() != null) {
                                context.executionControl().cancel();
                            }
                            return new ToolCallResult.Failure(
                                    call.toolCallId(), call.name(),
                                    "UNKNOWN: tool timed out; remote side effects may have completed");
                        }
                        // Never return connector internals, credentials or
                        // remote diagnostic payloads as tool data.
                        log.warn("Tool '{}' failed (correlationId={})",
                                call.name(), context.correlationId());
                        return new ToolCallResult.Failure(
                                call.toolCallId(), call.name(), "Tool execution failed");
                    });
        } catch (Exception e) {
            log.warn("Tool dispatch threw for '{}' (correlationId={})",
                    call.name(), context.correlationId());
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Failure(
                            call.toolCallId(), call.name(),
                            "Tool dispatch failed"));
        }
    }

    private Flux<StreamEvent> emitToolResults(
            List<ToolCallResult> results) {
        return Flux.fromIterable(results)
                .flatMapIterable(result -> {
                    List<StreamEvent> events = new ArrayList<>();
                    String content = switch (result) {
                        case ToolCallResult.Success s -> s.publicContent();
                        case ToolCallResult.Failure f ->
                                "Error: " + f.errorMessage();
                        case ToolCallResult.Denied d ->
                                "Denied: " + d.reason();
                        case ToolCallResult.SideEffectAck a ->
                                a.content() != null ? a.content()
                                        : "Action dispatched";
                        case ToolCallResult.ApprovalPending ap ->
                                "Tool approval pending";
                    };
                    events.add(new StreamEvent.ToolResultEvent(
                            result.toolCallId(), content,
                            result instanceof ToolCallResult.Failure || result instanceof ToolCallResult.Denied));
                    return events;
                });
    }

    private static ChatCompletionRequest withValidatedTools(ChatCompletionRequest request, java.util.Set<String> names) {
        var tools = request.tools() == null ? List.<ToolDefinition>of()
                : request.tools().stream().filter(tool -> names.contains(tool.name())).toList();
        return new ChatCompletionRequest(request.modelIdentifier(), request.messages(), request.streaming(),
                request.samplingParameters(), request.maxOutputTokens(), tools, request.responseFormat(),
                request.thinkingBudget(), request.routingHints(), request.metadata(), request.auxiliaryFields());
    }

    ChatCompletionRequest buildFollowUpRequest(
            ChatCompletionRequest original,
            List<AccumulatedToolCall> calls,
            List<ToolCallResult> results) {
        return buildFollowUpRequest(original, calls, results, null, null);
    }

    /**
     * Builds the follow-up request for the next model turn. When
     * {@code validatedAux} is non-null, it replaces {@code original.auxiliaryFields()}
     * so that post-validation state (excluded facts, corrected counts) persists
     * across tool continuations. When {@code validatedMessages} is non-null,
     * it replaces {@code original.messages()} so that stripped or rebuilt
     * memory blocks are not leaked into continuations.
     */
    ChatCompletionRequest buildFollowUpRequest(
            ChatCompletionRequest original,
            List<AccumulatedToolCall> calls,
            List<ToolCallResult> results,
            java.util.Map<String, String> validatedAux,
            java.util.List<MessageEntry> validatedMessages) {

        // Use post-validation messages when available to prevent leaking
        // excluded memory blocks into continuations.
        List<MessageEntry> messages = new ArrayList<>(
                validatedMessages != null ? validatedMessages : original.messages());

        String toolCallsJson = serializeToolCalls(calls, AccumulatedToolCall::arguments);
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
                case ToolCallResult.Denied d ->
                        "Denied: " + d.reason();
                case ToolCallResult.SideEffectAck a ->
                        a.content() != null ? a.content()
                                : "Action dispatched";
                case ToolCallResult.ApprovalPending ap ->
                        "Tool approval pending";
            };
            messages.add(new MessageEntry(
                    LlmRole.TOOL, content,
                    result.toolCallId(), null,
                    result instanceof ToolCallResult.Success success
                            ? success.richContent() : null,
                    result instanceof ToolCallResult.Success success ? success.serverTag() : null,
                    result instanceof ToolCallResult.Success success
                            ? success.evidence() : null));
        }

        // Use validated aux fields from pipeline revalidation if available,
        // preserving monotonic exclusion state and corrected memory counts
        // across dispatch iterations.
        java.util.Map<String, String> effectiveAux =
                validatedAux != null ? validatedAux : original.auxiliaryFields();
        if (results.stream().anyMatch(result -> result instanceof ToolCallResult.Failure failure
                && failure.documentEvidenceBudgetExceeded())) {
            var withEvidenceBudget = new java.util.HashMap<>(
                    effectiveAux == null ? java.util.Map.of() : effectiveAux);
            withEvidenceBudget.put(DispatchedDocumentEvidence.RESULT_BUDGET_EXHAUSTED, "true");
            effectiveAux = java.util.Map.copyOf(withEvidenceBudget);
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
                effectiveAux);
    }

    public static String serializeToolCallsForHistory(
            List<AccumulatedToolCall> calls) {
        return serializeToolCalls(calls, WorkspaceHistory::storedArguments);
    }

    private static String serializeToolCalls(List<AccumulatedToolCall> calls,
                                             java.util.function.Function<AccumulatedToolCall, String> arguments) {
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
            String value = arguments.apply(call);
            sb.append(escapeJson(value == null || value.isBlank() ? "{}" : value));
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
