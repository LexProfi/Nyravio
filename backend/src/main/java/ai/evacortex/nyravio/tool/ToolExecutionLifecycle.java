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
package ai.evacortex.nyravio.tool;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.common.AsyncContextSnapshot;
import ai.evacortex.nyravio.llm.AccumulatedToolCall;
import ai.evacortex.nyravio.llm.ExecutionControl;
import ai.evacortex.nyravio.llm.RichToolContent;
import ai.evacortex.nyravio.llm.RichToolOutput;
import ai.evacortex.nyravio.llm.ToolCallResult;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import ai.evacortex.nyravio.llm.ToolExecutionLedger;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Coordinates durable reservations and result accounting across all tool routes. */
final class ToolExecutionLifecycle {
    private static final Logger log = LoggerFactory.getLogger(ToolExecutionLifecycle.class);

    private final ToolExecutionLedger executionLedger;
    private final ToolDispatchAudit audit;

    ToolExecutionLifecycle(ToolExecutionLedger executionLedger, ToolDispatchAudit audit) {
        this.executionLedger = executionLedger;
        this.audit = audit;
    }

    /**
     * Executes a task within the given snapshot's context, ensuring
     * proper install/restore regardless of the calling thread.
     */
    static <T> T withContext(AsyncContextSnapshot snapshot,
                              Callable<T> task) {
        try {
            return snapshot.wrap(task).call();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    CompletableFuture<ToolCallResult> dispatch(
            AccumulatedToolCall call, ToolDispatchContext context, AsyncContextSnapshot snapshot,
            Function<ToolExecutionLedger.Reservation, CompletableFuture<ToolCallResult>> route) {
        final ToolExecutionLedger.Reservation reservation;
        try {
            reservation = executionLedger.reserve(context, call);
        } catch (RuntimeException ledgerUnavailable) {
            log.error("Ledger unavailable for tool '{}' (correlationId={})",
                    call.name(), context.correlationId(), ledgerUnavailable);
            return CompletableFuture.completedFuture(new ToolCallResult.Failure(
                    call.toolCallId(), call.name(),
                    "Tool command was not safely authorized"));
        }

        if (!reservation.created()) {
            if ("web_search".equals(call.name()) && reservation.state() == ToolExecutionLedger.State.SUCCEEDED) {
                return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                        call.toolCallId(), call.name(), "Duplicate search skipped"));
            }
            return CompletableFuture.completedFuture(new ToolCallResult.Failure(
                    call.toolCallId(), call.name(),
                    "Tool command already recorded (" + reservation.state()
                            + "). Never retry a potentially mutating action automatically."));
        }

        final CompletableFuture<ToolCallResult> dispatched;
        try {
            dispatched = route.apply(reservation);
        } catch (RuntimeException dispatchFailed) {
            log.warn("Tool dispatch failed before returning a future (correlationId={})",
                    context.correlationId(), dispatchFailed);
            closeReservation(context, call, reservation,
                    ToolExecutionLedger.State.FAILED);
            recordOutcomeSafely(context, call,
                    ToolExecutionLedger.State.FAILED, "DISPATCH_EXCEPTION");
            return CompletableFuture.completedFuture(new ToolCallResult.Failure(
                    call.toolCallId(), call.name(), "Tool dispatch failed"));
        }
        return dispatched.handle((result, problem) -> withContext(snapshot, () -> {
            if (problem != null) {
                closeReservation(context, call, reservation,
                        ToolExecutionLedger.State.UNKNOWN);
                recordOutcomeSafely(context, call,
                        ToolExecutionLedger.State.UNKNOWN, "ASYNC_DISPATCH_FAILURE");
                audit.lifecycle(context, call, AuditAction.TOOL_TIMED_OUT);
                return new ToolCallResult.Failure(
                        call.toolCallId(), call.name(), "Tool execution failed");
            }
            ToolExecutionLedger.State state;
            String event;
            if (result instanceof ToolCallResult.ApprovalPending) {
                state = ToolExecutionLedger.State.RESERVED;
                event = "APPROVAL_PENDING";
            } else if (result instanceof ToolCallResult.Success
                    || result instanceof ToolCallResult.SideEffectAck) {
                state = ToolExecutionLedger.State.SUCCEEDED;
                event = "DISPATCH_SUCCEEDED";
                audit.lifecycle(context, call, AuditAction.TOOL_INVOKED);
            } else if (result instanceof ToolCallResult.Denied) {
                state = ToolExecutionLedger.State.DENIED;
                event = "DISPATCH_DENIED";
                audit.lifecycle(context, call, AuditAction.TOOL_DENIED);
            } else {
                state = result instanceof ToolCallResult.Failure failure && failure.outcomeUnknown()
                        ? ToolExecutionLedger.State.UNKNOWN
                        : ToolExecutionLedger.State.FAILED;
                event = state == ToolExecutionLedger.State.UNKNOWN
                        ? "OUTCOME_UNDETERMINED" : "DISPATCH_FAILED";
            }
            recordOutcomeSafely(context, call, state, event);
            return result;
        }));
    }

    private void closeReservation(
            ToolDispatchContext context, AccumulatedToolCall call,
            ToolExecutionLedger.Reservation reservation,
            ToolExecutionLedger.State target) {
        try {
            if (target == ToolExecutionLedger.State.FAILED) {
                executionLedger.markFailed(context, call, reservation);
                executionLedger.markFailedBeforeDispatch(context, call, reservation);
            } else if (target == ToolExecutionLedger.State.UNKNOWN) {
                executionLedger.markUnknown(context, call, reservation);
                executionLedger.markCancelledBeforeDispatch(context, call, reservation);
            }
        } catch (RuntimeException suppressed) {
            log.warn("Could not close reservation for {} (correlationId={})",
                    call.name(), context.correlationId());
        }
    }

    ToolCallResult resolveApprovalFailure(
            ToolDispatchContext context, AccumulatedToolCall call,
            ToolExecutionLedger.Reservation reservation,
            Throwable cause) {
        log.error("Tool approval chain failed for '{}' (correlationId={})",
                call.name(), context.correlationId(), cause);
        try {
            if (executionLedger.markFailedBeforeDispatch(context, call, reservation)) {
                return new ToolCallResult.Failure(call.toolCallId(), call.name(),
                        "Tool approval resolution failed");
            }
            if (executionLedger.markUnknown(context, call, reservation)) {
                return new ToolCallResult.Failure(call.toolCallId(), call.name(),
                        "UNKNOWN: tool may have executed; verify external state before retrying");
            }
            ToolExecutionLedger.State confirmed = executionLedger
                    .confirmedState(reservation.id(), context).orElse(null);
            if (confirmed != null) {
                return resultForConfirmedState(call, confirmed);
            }
        } catch (RuntimeException ledgerFailure) {
            log.warn("Ledger transition failed during approval failure recovery "
                    + "(correlationId={})", context.correlationId());
        }
        return new ToolCallResult.Failure(call.toolCallId(), call.name(),
                "UNKNOWN: tool outcome cannot be determined");
    }

    private ToolCallResult resultForConfirmedState(
            AccumulatedToolCall call, ToolExecutionLedger.State confirmed) {
        return switch (confirmed) {
            case SUCCEEDED -> new ToolCallResult.Success(call.toolCallId(), call.name(),
                    "Tool completed successfully");
            case FAILED -> new ToolCallResult.Failure(call.toolCallId(), call.name(),
                    "Tool execution failed");
            case DENIED -> new ToolCallResult.Denied(call.toolCallId(), call.name(),
                    "Tool execution was denied");
            case CANCELLED -> new ToolCallResult.Denied(call.toolCallId(), call.name(),
                    "Tool execution was cancelled");
            case UNKNOWN -> new ToolCallResult.Failure(call.toolCallId(), call.name(),
                    "UNKNOWN: tool may have executed; verify external state before retrying");
            case RESERVED, STARTED -> new ToolCallResult.Failure(call.toolCallId(),
                    call.name(), "UNKNOWN: tool outcome cannot be determined");
        };
    }

    private void recordOutcomeSafely(
            ToolDispatchContext context, AccumulatedToolCall call,
            ToolExecutionLedger.State state, String event) {
        try {
            executionLedger.recordOutcome(context, call, state, event);
        } catch (RuntimeException auditFailure) {
            log.error("Could not append tool dispatch audit event "
                            + "(correlationId={}, event={})",
                    context.correlationId(), event);
        }
    }

    CompletableFuture<ToolCallResult> execute(
            AccumulatedToolCall call, ToolDispatchContext context,
            ToolExecutionLedger.Reservation reservation,
            AsyncContextSnapshot snapshot,
            Supplier<CompletableFuture<ToolCallResult>> operation) {
        final ExecutionControl.Permit permit;
        try {
            permit = context.executionControl() != null
                    ? context.executionControl().reserveOperation(1) : null;
        } catch (RuntimeException budgetExceeded) {
            executionLedger.markDeniedBeforeDispatch(context, call, reservation);
            executionLedger.recordDenied(context, call, "RESOURCE_BUDGET");
            return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                    call.toolCallId(), call.name(), "Tool execution resource budget exhausted"));
        }
        try {
            if (context.executionControl() != null
                    && !context.executionControl().isActive()) {
                executionLedger.markCancelledBeforeDispatch(context, call, reservation);
                if (permit != null) permit.close();
                return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                        call.toolCallId(), call.name(), "Tool execution cancelled"));
            }
            if (!executionLedger.markStarted(context, call, reservation)) {
                if (permit != null) permit.close();
                return CompletableFuture.completedFuture(new ToolCallResult.Failure(
                        call.toolCallId(), call.name(), "Tool command was not dispatched"));
            }
            if (context.executionControl() != null) {
                context.executionControl().onCancel(snapshot.wrap((Runnable)
                        () -> executionLedger.markUnknown(context, call, reservation)));
            }
        } catch (RuntimeException ledgerFailure) {
            if (permit != null) permit.close();
            log.error("Failed to start durable tool execution for {}",
                    call.name(), ledgerFailure);
            return CompletableFuture.completedFuture(new ToolCallResult.Failure(
                    call.toolCallId(), call.name(), "Tool command was not safely authorized"));
        }

        final CompletableFuture<ToolCallResult> started;
        try {
            started = context.executionControl() == null
                    ? operation.get()
                    : context.executionControl().boundOperation(context.executionControl().startIfActive(operation));
        } catch (RuntimeException startFailure) {
            executionLedger.markUnknown(context, call, reservation);
            if (permit != null) permit.close();
            return CompletableFuture.completedFuture(new ToolCallResult.Failure(
                    call.toolCallId(), call.name(), "UNKNOWN: tool command outcome cannot be determined"));
        }
        return started.handle((result, failure) -> withContext(snapshot, () -> {
            boolean stillActive = context.executionControl() == null
                    || context.executionControl().isActive();
            if (failure == null && stillActive
                    && (result instanceof ToolCallResult.Success
                        || result instanceof ToolCallResult.SideEffectAck)) {
                return acknowledge(context, call, reservation, result);
            }
            if (failure == null && result != null) {
                if (result instanceof ToolCallResult.Success
                        || result instanceof ToolCallResult.SideEffectAck) {
                    // Operation completed but execution was cancelled or
                    // durable acknowledgement was not confirmed. The remote
                    // side-effect may have committed — classify as UNKNOWN.
                    executionLedger.markUnknown(context, call, reservation);
                    return new ToolCallResult.Failure(call.toolCallId(), call.name(),
                            "UNKNOWN: tool completed after cancellation; "
                                    + "verify external state before retrying");
                }
                if (result instanceof ToolCallResult.Denied) {
                    executionLedger.markDenied(context, call, reservation);
                } else if (result instanceof ToolCallResult.Failure error && error.outcomeUnknown()) {
                    executionLedger.markUnknown(context, call, reservation);
                } else {
                    executionLedger.markFailed(context, call, reservation);
                }
                return result;
            }
            executionLedger.markUnknown(context, call, reservation);
            return new ToolCallResult.Failure(call.toolCallId(), call.name(),
                    "UNKNOWN: remote action may have completed. Verify external state before retrying.");
        })).whenComplete((result, failure) -> snapshot.wrap(() -> {
            if (permit != null) {
                permit.close();
            }
        }).run());
    }

    ToolCallResult sideEffectResult(AccumulatedToolCall call, ToolDispatchContext context,
                                    ToolCallResult result) {
        if (!(result instanceof ToolCallResult.Success success)) {
            return result;
        }
        String content = success.content();
        if (content != null && context.executionControl() != null
                && !context.executionControl().reserveResultBytes(estimateResultBytes(success))) {
            content = null;
        }
        return new ToolCallResult.SideEffectAck(call.toolCallId(), call.name(), content);
    }

    // Evidence must fit before committing success. For other completed operations
    // acknowledge the side effect even when its result body exceeds the budget.
    private ToolCallResult acknowledge(ToolDispatchContext context, AccumulatedToolCall call,
                                       ToolExecutionLedger.Reservation reservation, ToolCallResult result) {
        if (result instanceof ToolCallResult.Success success && success.evidence() != null
                && context.executionControl() != null
                && !context.executionControl().reserveResultBytes(estimateResultBytes(success))) {
            executionLedger.markFailed(context, call, reservation);
            return new ToolCallResult.Failure(call.toolCallId(), call.name(),
                    "Knowledge search unavailable: result byte budget exhausted", true);
        }
        final boolean durableSuccess;
        try {
            durableSuccess = executionLedger.markSucceeded(
                    context, call, reservation);
        } catch (RuntimeException persistenceFailure) {
            log.error("MCP ledger could not acknowledge completed command "
                            + "(correlationId={})", context.correlationId());
            return new ToolCallResult.Failure(
                    call.toolCallId(), call.name(),
                    "UNKNOWN: remote command completed, but its ledger acknowledgement failed");
        }
        if (!durableSuccess) {
            return new ToolCallResult.Failure(
                    call.toolCallId(), call.name(),
                    "UNKNOWN: tool completed, but durable success was not confirmed");
        }
        if (result instanceof ToolCallResult.Success success && success.evidence() == null
                && context.executionControl() != null
                && !context.executionControl().reserveResultBytes(
                        estimateResultBytes(success))) {
            return new ToolCallResult.SideEffectAck(
                    call.toolCallId(), call.name());
        }
        return result;
    }

    private static long estimateResultBytes(ToolCallResult.Success result) {
        long bytes = utf8Size(result.content());
        var evidence = result.evidence();
        if (evidence != null) {
            bytes += utf8Size(evidence.tenantId()) + utf8Size(evidence.template()) + utf8Size(evidence.diagnostic()) + 1;
            for (var hit : evidence.hits()) {
                bytes += utf8Size(hit.chunkId()) + utf8Size(hit.fileId()) + utf8Size(hit.corpusId())
                        + utf8Size(hit.textContent()) + utf8Size(hit.corpusName()) + utf8Size(hit.fileName())
                        + utf8Size(hit.extractionVersion()) + 4L * Integer.BYTES + 2L * Double.BYTES;
            }
            for (String identity : evidence.rejected()) {
                bytes += utf8Size(identity);
            }
            for (var end : evidence.admittedEnds().entrySet()) {
                bytes += utf8Size(end.getKey()) + Integer.BYTES;
            }
        }
        RichToolOutput rich = result.richContent();
        if (rich == null) return bytes;
        if (rich.structuredContent() != null) {
            bytes += rich.structuredContent().toString().getBytes(
                    java.nio.charset.StandardCharsets.UTF_8).length;
        }
        if (rich.content() != null) {
            for (RichToolContent part : rich.content()) {
                if (part != null && part.raw() != null) {
                    bytes += part.raw().toString().getBytes(
                            java.nio.charset.StandardCharsets.UTF_8).length;
                }
            }
        }
        return bytes;
    }

    private static long utf8Size(String value) {
        if (value == null) {
            return 0;
        }
        long bytes = 0;
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch < 0x80) {
                bytes++;
            } else if (ch < 0x800) {
                bytes += 2;
            } else if (Character.isHighSurrogate(ch) && i + 1 < value.length()
                    && Character.isLowSurrogate(value.charAt(i + 1))) {
                bytes += 4;
                i++;
            } else {
                bytes += Character.isSurrogate(ch) ? 1 : 3;
            }
        }
        return bytes;
    }
}
