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
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.common.AsyncContextSnapshot;
import ai.evacortex.nyravio.llm.AccumulatedToolCall;
import ai.evacortex.nyravio.llm.ExecutionControl;
import ai.evacortex.nyravio.llm.ExternalToolDispatchPort;
import ai.evacortex.nyravio.llm.RichToolContent;
import ai.evacortex.nyravio.llm.RichToolOutput;
import ai.evacortex.nyravio.llm.ToolApprovalInfo;
import ai.evacortex.nyravio.llm.ToolCallResult;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import ai.evacortex.nyravio.llm.ToolDispatcher;
import ai.evacortex.nyravio.llm.ToolExecutionLedger;
import ai.evacortex.nyravio.llm.ToolNameRouter;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class DefaultToolDispatcher implements ToolDispatcher {

    private static final Logger log =
            LoggerFactory.getLogger(DefaultToolDispatcher.class);

    private final BuiltInToolRegistry registry;
    private final ExternalToolDispatchPort toolPort;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final ToolExecutionLedger executionLedger;

    @Autowired
    public DefaultToolDispatcher(
            BuiltInToolRegistry registry,
            ExternalToolDispatchPort toolPort,
            AuditService auditService,
            ObjectMapper objectMapper,
            ToolExecutionLedger executionLedger) {
        this.registry = registry;
        this.toolPort = toolPort;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.executionLedger = executionLedger;
    }

    /**
     * Executes a task within the given snapshot's context, ensuring
     * proper install/restore regardless of the calling thread.
     */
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

    @Override
    public CompletableFuture<ToolCallResult> dispatch(
            AccumulatedToolCall call,
            ToolDispatchContext context) {

        // Authoritative snapshot captured once at entry — TenantContext is
        // installed by ToolLoopOrchestrator's snapshot.wrap() around dispatch.
        // All async callbacks use this snapshot rather than re-capturing.
        AsyncContextSnapshot snapshot =
                AsyncContextSnapshot.captureRequiringTenant();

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
            return CompletableFuture.completedFuture(new ToolCallResult.Failure(
                    call.toolCallId(), call.name(),
                    "Tool command already recorded (" + reservation.state()
                            + "). Never retry a potentially mutating action automatically."));
        }

        final CompletableFuture<ToolCallResult> dispatched;
        try {
            dispatched = dispatchInternal(call, context, reservation, snapshot);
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
                auditToolLifecycle(context, call, AuditAction.TOOL_TIMED_OUT);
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
                auditToolLifecycle(context, call, AuditAction.TOOL_INVOKED);
            } else if (result instanceof ToolCallResult.Denied) {
                state = ToolExecutionLedger.State.DENIED;
                event = "DISPATCH_DENIED";
                auditToolLifecycle(context, call, AuditAction.TOOL_DENIED);
            } else {
                String error = result instanceof ToolCallResult.Failure failure
                        ? failure.errorMessage() : "";
                state = error.startsWith("UNKNOWN:")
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
            if (target == ToolExecutionLedger.State.DENIED) {
                if (!executionLedger.markDenied(context, call, reservation)) {
                    executionLedger.markDeniedBeforeDispatch(context, call, reservation);
                }
            } else if (target == ToolExecutionLedger.State.CANCELLED) {
                executionLedger.markCancelledBeforeDispatch(context, call, reservation);
            } else if (target == ToolExecutionLedger.State.FAILED) {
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

    private ToolCallResult resolveApprovalFailure(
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

    private CompletableFuture<ToolCallResult> dispatchInternal(
            AccumulatedToolCall call,
            ToolDispatchContext context,
            ToolExecutionLedger.Reservation reservation,
            AsyncContextSnapshot snapshot) {

        if (context.executionControl() != null
                && !context.executionControl().isActive()) {
            executionLedger.markCancelledBeforeDispatch(context, call, reservation);
            return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                    call.toolCallId(), call.name(),
                    "Tool request has expired or been cancelled"));
        }

        if (context.allowedToolNames() != null
                && !context.allowedToolNames().contains(call.name())) {
            executionLedger.markDeniedBeforeDispatch(context, call, reservation);
            return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                    call.toolCallId(), call.name(),
                    "Tool is not authorized for the current model request"));
        }

        ToolNameRouter.ParsedName parsed =
                ToolNameRouter.parse(call.name());

        if (parsed.isExternal()
                && toolPort.isPersonalTool(call.name())) {
            return dispatchPersonal(call, context, parsed, reservation, snapshot);
        }

        if (parsed.isExternal()) {
            return dispatchExternal(call, context, parsed, reservation, snapshot);
        }

        Optional<BuiltInToolHandler> handler =
                registry.handler(call.name());
        if (handler.isPresent()) {
            BuiltInToolHandler h = handler.get();
            log.debug("Dispatching built-in tool '{}' "
                            + "(executionType={}, correlationId={})",
                    call.name(), h.executionType(),
                    context.correlationId());

            if (h.executionType() == ToolExecutionType.SIDE_EFFECT) {
                return executeWithLedger(call, context, reservation, snapshot, () ->
                        h.execute(call, context)
                        .thenApply(result -> {
                            if (!(result instanceof ToolCallResult.Success success)) {
                                return result;
                            }
                            // SideEffectAck content counts against the result
                            // byte budget — strip when the budget is exhausted.
                            if (success.content() != null
                                    && context.executionControl() != null
                                    && !context.executionControl().reserveResultBytes(
                                            estimateResultBytes(success))) {
                                return new ToolCallResult.SideEffectAck(
                                        call.toolCallId(), call.name());
                            }
                            return new ToolCallResult.SideEffectAck(
                                    call.toolCallId(), call.name(),
                                    success.content());
                        }));
            }
            return executeWithLedger(call, context, reservation, snapshot,
                    () -> h.execute(call, context));
        }

        log.info("Built-in tool '{}' — no handler "
                        + "(correlationId={})",
                call.name(), context.correlationId());
        executionLedger.markFailedBeforeDispatch(context, call, reservation);
        return CompletableFuture.completedFuture(
                new ToolCallResult.Failure(
                        call.toolCallId(), call.name(),
                        "Tool '" + call.name()
                                + "' is not available"));
    }

    private CompletableFuture<ToolCallResult> dispatchExternal(
            AccumulatedToolCall call,
            ToolDispatchContext context,
            ToolNameRouter.ParsedName parsed,
            ToolExecutionLedger.Reservation reservation,
            AsyncContextSnapshot snapshot) {

        ExternalToolDispatchPort.PolicyDecision decision =
                toolPort.evaluateSharedPolicy(
                        context.tenantId(), context.userId(),
                        parsed.serverPrefix());
        if (decision == ExternalToolDispatchPort.PolicyDecision.DENY) {
            executionLedger.markDeniedBeforeDispatch(context, call, reservation);
            return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                    call.toolCallId(), call.name(), "Shared tool access denied"));
        }
        if (decision == ExternalToolDispatchPort.PolicyDecision.ALLOW) {
            return executeExternalTool(call, context, parsed, false, null, reservation, snapshot);
        }
        if (context.userId() == null || context.userId().isBlank()
                || context.executionControl() != null
                && !context.executionControl().isActive()) {
            executionLedger.markDeniedBeforeDispatch(context, call, reservation);
            return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                    call.toolCallId(), call.name(),
                    "Shared tool approval is not available"));
        }

        String expectedFingerprint = toolPort.sharedFingerprint(
                context.tenantId(), context.userId(), parsed.serverPrefix())
                .orElse(null);
        if (expectedFingerprint == null) {
            executionLedger.markDeniedBeforeDispatch(context, call, reservation);
            return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                    call.toolCallId(), call.name(),
                    "Shared MCP server is no longer authorized"));
        }
        ToolApprovalInfo request = new ToolApprovalInfo(
                null, context.conversationId(), context.tenantId(),
                context.userId(), call.name(), null, call.arguments(),
                parsed.serverPrefix(), false, expectedFingerprint);
        ExternalToolDispatchPort.PendingApproval handle =
                toolPort.requestApproval(request);
        if (context.executionControl() != null) {
            context.executionControl().onCancel(snapshot.wrap(
                    () -> toolPort.cancelApproval(handle.approvalId())));
        }
        CompletableFuture<ToolCallResult> resolved = handle.future()
                .thenCompose(decisionResult -> withContext(snapshot, () -> {
                    if (decisionResult != ExternalToolDispatchPort.ApprovalOutcome.APPROVED
                            || context.executionControl() != null
                            && !context.executionControl().isActive()) {
                        if (decisionResult == ExternalToolDispatchPort.ApprovalOutcome.CANCELLED) {
                            executionLedger.markCancelledBeforeDispatch(
                                    context, call, reservation);
                        } else {
                            executionLedger.markDeniedBeforeDispatch(
                                    context, call, reservation);
                        }
                        return CompletableFuture.completedFuture(
                                new ToolCallResult.Denied(
                                        call.toolCallId(), call.name(),
                                        "Shared tool approval denied or cancelled"));
                    }
                    if (!expectedFingerprint.equals(toolPort.sharedFingerprint(
                            context.tenantId(), context.userId(),
                            parsed.serverPrefix()).orElse(null))) {
                        executionLedger.markFailedBeforeDispatch(
                                context, call, reservation);
                        return CompletableFuture.completedFuture(new ToolCallResult.Failure(
                                call.toolCallId(), call.name(),
                                "Shared MCP connection changed after approval"));
                    }
                    return executeExternalTool(
                            call, context, parsed, true, expectedFingerprint,
                            reservation, snapshot);
                }))
                .exceptionally(failure -> withContext(snapshot, () ->
                        resolveApprovalFailure(context, call, reservation, failure)));

        ToolApprovalInfo enriched = new ToolApprovalInfo(
                handle.approvalId(), context.conversationId(),
                context.tenantId(), context.userId(), call.name(),
                null, call.arguments(), parsed.serverPrefix(), false,
                expectedFingerprint);
        return CompletableFuture.completedFuture(
                new ToolCallResult.ApprovalPending(
                        call.toolCallId(), call.name(), handle.approvalId(),
                        enriched, resolved));
    }

    private CompletableFuture<ToolCallResult> executeExternalTool(
            AccumulatedToolCall call,
            ToolDispatchContext context,
            ToolNameRouter.ParsedName parsed,
            boolean approved,
            String expectedFingerprint,
            ToolExecutionLedger.Reservation reservation,
            AsyncContextSnapshot snapshot) {

        if (expectedFingerprint != null
                && !expectedFingerprint.equals(toolPort.sharedFingerprint(
                        context.tenantId(), context.userId(),
                        parsed.serverPrefix()).orElse(null))) {
            executionLedger.markDeniedBeforeDispatch(context, call, reservation);
            return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                    call.toolCallId(), call.name(),
                    "Shared MCP authorization changed after approval"));
        }
        ExternalToolDispatchPort.PolicyDecision policy =
                toolPort.evaluateSharedPolicy(
                        context.tenantId(), context.userId(),
                        parsed.serverPrefix());
        if (policy == ExternalToolDispatchPort.PolicyDecision.DENY
                || policy == ExternalToolDispatchPort.PolicyDecision.REQUIRE_APPROVAL
                    && !approved) {
            executionLedger.markDeniedBeforeDispatch(context, call, reservation);
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Denied(
                            call.toolCallId(), call.name(),
                            "Shared tool authorization revoked"));
        }

        Optional<ExternalToolDispatchPort.ToolClient> clientOpt =
                toolPort.resolveSharedClient(
                        context.tenantId(), context.userId(),
                        parsed.serverPrefix());

        if (clientOpt.isEmpty()) {
            log.info("External tool '{}' on server '{}' "
                            + "— server not available "
                            + "(correlationId={})",
                    parsed.localName(), parsed.serverPrefix(),
                    context.correlationId());
            executionLedger.markFailedBeforeDispatch(context, call, reservation);
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Failure(
                            call.toolCallId(), call.name(),
                            "Tool server '" + parsed.serverPrefix()
                                    + "' is not available"));
        }

        log.info("Dispatching external tool '{}' on server '{}' "
                        + "(correlationId={})",
                parsed.localName(), parsed.serverPrefix(),
                context.correlationId());

        JsonNode arguments;
        try {
            String args = call.arguments();
            arguments = (args != null && !args.isBlank())
                    ? objectMapper.readTree(args)
                    : objectMapper.createObjectNode();
        } catch (Exception e) {
            executionLedger.markFailedBeforeDispatch(context, call, reservation);
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Failure(
                            call.toolCallId(), call.name(),
                            "Invalid tool arguments"));
        }

        if (context.executionControl() != null
                && !context.executionControl().isActive()) {
            executionLedger.markCancelledBeforeDispatch(context, call, reservation);
            return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                    call.toolCallId(), call.name(),
                    "Tool request has expired or been cancelled"));
        }

        return executeWithLedger(call, context, reservation, snapshot, () -> {
            if (expectedFingerprint != null
                    && !expectedFingerprint.equals(toolPort.sharedFingerprint(
                            context.tenantId(), context.userId(),
                            parsed.serverPrefix()).orElse(null))) {
                return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                        call.toolCallId(), call.name(),
                        "Shared MCP authorization revoked before dispatch"));
            }
            CompletableFuture<RichToolOutput> remote =
                    context.executionControl() != null
                    ? clientOpt.get().callTool(parsed.localName(), arguments,
                            context.executionControl())
                    : clientOpt.get().callTool(parsed.localName(), arguments);
            return remote.<ToolCallResult>thenApply(mcpResult -> {
                    auditExternalCall(context, call.name(),
                            parsed.serverPrefix());

                    if (mcpResult.isError()) {
                        return new ToolCallResult.Failure(
                                call.toolCallId(), call.name(),
                                "External tool returned an error");
                    }
                    RichToolOutput rich =
                            McpToolOutputLimiter.boundedRich(mcpResult);
                    String content = McpToolOutputLimiter.normalize(rich);
                    return new ToolCallResult.Success(
                            call.toolCallId(), call.name(), content, rich);
                })
                .whenComplete((result, ex) -> snapshot.wrap(() -> {
                    if (ex != null) {
                        log.warn("External tool '{}' transport failure "
                                        + "(correlationId={})",
                                call.name(), context.correlationId());
                        toolPort.evictSharedClient(
                                context.tenantId(),
                                parsed.serverPrefix());
                    }
                }).run());
        });
    }

    private CompletableFuture<ToolCallResult> dispatchPersonal(
            AccumulatedToolCall call,
            ToolDispatchContext context,
            ToolNameRouter.ParsedName parsed,
            ToolExecutionLedger.Reservation reservation,
            AsyncContextSnapshot snapshot) {

        String personalServerName =
                toolPort.extractPersonalServerName(
                        parsed.serverPrefix());

        String fingerprint = toolPort.personalFingerprint(
                context.tenantId(), context.userId(), personalServerName)
                .orElse(null);
        if (fingerprint == null) {
            executionLedger.markDeniedBeforeDispatch(context, call, reservation);
            executionLedger.recordDenied(context, call, "PERSONAL_CONNECTION_REVOKED");
            return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                    call.toolCallId(), call.name(), "Personal MCP connection is no longer authorized"));
        }
        ExternalToolDispatchPort.TrustDecision effective =
                toolPort.evaluateTrust(context.tenantId(), context.userId(),
                        context.conversationId(), call.name(), fingerprint);

        boolean needsApproval = toolPort.isBlanketApprovalRequired()
                || effective == ExternalToolDispatchPort.TrustDecision.ASK
                || effective == ExternalToolDispatchPort.TrustDecision.SESSION;

        if (effective == ExternalToolDispatchPort.TrustDecision.ALWAYS
                && !toolPort.isBlanketApprovalRequired()) {
            needsApproval = false;
        }

        if (needsApproval) {
            return dispatchPersonalWithApproval(
                    call, context, parsed, personalServerName, fingerprint,
                    reservation, snapshot);
        }

        return executePersonalTool(
                call, context, parsed, personalServerName, fingerprint,
                reservation, snapshot);
    }

    private CompletableFuture<ToolCallResult>
            dispatchPersonalWithApproval(
                    AccumulatedToolCall call,
                    ToolDispatchContext context,
                    ToolNameRouter.ParsedName parsed,
                    String personalServerName,
                    String expectedFingerprint,
                    ToolExecutionLedger.Reservation reservation,
                    AsyncContextSnapshot snapshot) {

        ToolApprovalInfo approvalReq = new ToolApprovalInfo(
                null,
                context.conversationId(),
                context.tenantId(),
                context.userId(),
                call.name(),
                null,
                call.arguments(),
                personalServerName,
                true,
                expectedFingerprint);

        ExternalToolDispatchPort.PendingApproval handle =
                toolPort.requestApproval(approvalReq);
        if (context.executionControl() != null) {
            context.executionControl().onCancel(snapshot.wrap(
                    () -> toolPort.cancelApproval(handle.approvalId())));
        }

        CompletableFuture<ToolCallResult> resolvedFuture =
                handle.future().thenCompose(decision -> withContext(snapshot, () -> {
                    boolean sameConnection = expectedFingerprint == null
                            || expectedFingerprint.equals(toolPort.personalFingerprint(
                                    context.tenantId(), context.userId(),
                                    personalServerName).orElse(null));
                    if (decision == ExternalToolDispatchPort.ApprovalOutcome.APPROVED
                            && sameConnection
                            && (context.executionControl() == null
                                || context.executionControl().isActive())) {
                        auditPersonalCall(context, call.name(),
                                personalServerName,
                                AuditAction.PERSONAL_TOOL_APPROVED);
                        return executePersonalTool(
                                call, context, parsed,
                                personalServerName, expectedFingerprint,
                                reservation, snapshot);
                    }
                    AuditAction action =
                            decision == ExternalToolDispatchPort.ApprovalOutcome.REJECTED
                                    ? AuditAction.PERSONAL_TOOL_REJECTED
                                    : AuditAction.PERSONAL_TOOL_CANCELLED;
                    auditPersonalCall(context, call.name(),
                            personalServerName, action);
                    if (decision == ExternalToolDispatchPort.ApprovalOutcome.CANCELLED) {
                        executionLedger.markCancelledBeforeDispatch(
                                context, call, reservation);
                    } else {
                        executionLedger.markDeniedBeforeDispatch(
                                context, call, reservation);
                    }
                    String msg = decision == ExternalToolDispatchPort.ApprovalOutcome.REJECTED
                            ? "Tool execution was rejected by user"
                            : "Tool execution was cancelled";
                    return CompletableFuture.completedFuture(
                            new ToolCallResult.Denied(
                                    call.toolCallId(), call.name(),
                                    msg));
                }))
                .exceptionally(failure -> withContext(snapshot, () ->
                        resolveApprovalFailure(context, call, reservation, failure)));

        return CompletableFuture.completedFuture(
                new ToolCallResult.ApprovalPending(
                        call.toolCallId(), call.name(),
                        handle.approvalId(),
                        new ToolApprovalInfo(
                                handle.approvalId(),
                                context.conversationId(),
                                context.tenantId(),
                                context.userId(),
                                call.name(),
                                null,
                                call.arguments(),
                                personalServerName,
                                true,
                                expectedFingerprint),
                        resolvedFuture));
    }

    private CompletableFuture<ToolCallResult> executePersonalTool(
            AccumulatedToolCall call,
            ToolDispatchContext context,
            ToolNameRouter.ParsedName parsed,
            String personalServerName,
            String expectedFingerprint,
            ToolExecutionLedger.Reservation reservation,
            AsyncContextSnapshot snapshot) {

        if (expectedFingerprint != null
                && !expectedFingerprint.equals(toolPort.personalFingerprint(
                        context.tenantId(), context.userId(),
                        personalServerName).orElse(null))) {
            executionLedger.markDeniedBeforeDispatch(context, call, reservation);
            return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                    call.toolCallId(), call.name(),
                    "Personal MCP connection changed since approval"));
        }
        if (context.executionControl() != null
                && !context.executionControl().isActive()) {
            executionLedger.markCancelledBeforeDispatch(context, call, reservation);
            return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                    call.toolCallId(), call.name(),
                    "Tool request has expired or been cancelled"));
        }

        Optional<ExternalToolDispatchPort.ToolClient> clientOpt =
                toolPort.resolvePersonalClient(
                        context.tenantId(), context.userId(),
                        personalServerName);

        if (clientOpt.isEmpty()) {
            log.info("Personal tool '{}' on server '{}' "
                    + "— server not available (correlationId={})",
                    parsed.localName(), personalServerName,
                    context.correlationId());
            executionLedger.markFailedBeforeDispatch(context, call, reservation);
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Failure(
                            call.toolCallId(), call.name(),
                            "Personal tool server '"
                                    + personalServerName
                                    + "' is not available"));
        }

        log.info("Dispatching personal tool '{}' on server '{}' "
                + "(correlationId={})",
                parsed.localName(), personalServerName,
                context.correlationId());

        JsonNode arguments;
        try {
            String args = call.arguments();
            arguments = (args != null && !args.isBlank())
                    ? objectMapper.readTree(args)
                    : objectMapper.createObjectNode();
        } catch (Exception e) {
            executionLedger.markFailedBeforeDispatch(context, call, reservation);
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Failure(
                            call.toolCallId(), call.name(),
                            "Invalid tool arguments"));
        }

        if (context.executionControl() != null
                && !context.executionControl().isActive()) {
            executionLedger.markCancelledBeforeDispatch(context, call, reservation);
            return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                    call.toolCallId(), call.name(),
                    "Tool request has expired or been cancelled"));
        }

        return executeWithLedger(call, context, reservation, snapshot, () -> {
            if (expectedFingerprint != null
                    && !expectedFingerprint.equals(toolPort.personalFingerprint(
                            context.tenantId(), context.userId(),
                            personalServerName).orElse(null))) {
                return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                        call.toolCallId(), call.name(),
                        "Personal MCP connection authorization revoked"));
            }
            CompletableFuture<RichToolOutput> remote =
                    context.executionControl() != null
                    ? clientOpt.get().callTool(parsed.localName(), arguments,
                            context.executionControl())
                    : clientOpt.get().callTool(parsed.localName(), arguments);
            return remote.<ToolCallResult>thenApply(mcpResult -> {
                    auditPersonalCall(context, call.name(),
                            personalServerName,
                            AuditAction.PERSONAL_TOOL_EXECUTED);

                    if (mcpResult.isError()) {
                        return new ToolCallResult.Failure(
                                call.toolCallId(), call.name(),
                                "Personal tool returned an error");
                    }
                    RichToolOutput rich =
                            McpToolOutputLimiter.boundedRich(mcpResult);
                    String content = McpToolOutputLimiter.normalize(rich);
                    return new ToolCallResult.Success(
                            call.toolCallId(), call.name(), content, rich);
                })
                .whenComplete((result, ex) -> snapshot.wrap(() -> {
                    if (ex != null) {
                        log.warn("Personal tool '{}' transport failure "
                                + "(correlationId={})",
                                call.name(), context.correlationId());
                        toolPort.evictPersonalClient(
                                context.tenantId(), context.userId(),
                                personalServerName);
                    }
                }).run());
        });
    }

    private CompletableFuture<ToolCallResult> executeWithLedger(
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
                    : context.executionControl().startIfActive(operation);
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
                    // Budget overflow: strip content to enforce the byte limit.
                    // Side-effect tools set content via SIDE_EFFECT wrapping
                    // in dispatchBuiltIn, which is budget-exempt by design.
                    return new ToolCallResult.SideEffectAck(
                            call.toolCallId(), call.name());
                }
                return result;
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

    private void auditToolLifecycle(ToolDispatchContext context,
                                    AccumulatedToolCall call,
                                    AuditAction action) {
        try {
            AuditResourceType resourceType = toolPort.isPersonalTool(call.name())
                    ? AuditResourceType.PERSONAL_TOOL_SERVER
                    : AuditResourceType.TOOL;
            auditService.record(
                    AuditEntry.builder(context.tenantId(), action, resourceType)
                            .actorId(context.userId())
                            .resourceId(call.name())
                            .build());
        } catch (Exception e) {
            log.warn("Failed to audit tool lifecycle event {}", action);
        }
    }

    private void auditPersonalCall(ToolDispatchContext context,
                                   String qualifiedToolName,
                                   String serverName,
                                   AuditAction action) {
        try {
            auditService.record(
                    AuditEntry.builder(
                                    context.tenantId(), action,
                                    AuditResourceType.PERSONAL_TOOL_SERVER)
                            .actorId(context.userId())
                            .resourceId(qualifiedToolName)
                            .details("{\"server\":\""
                                    + escapeJson(serverName)
                                    + "\",\"source\":\"personal\"}")
                            .build());
        } catch (Exception e) {
            log.warn("Failed to audit personal tool call");
        }
    }

    private void auditExternalCall(ToolDispatchContext context,
                                   String qualifiedToolName,
                                   String serverPrefix) {
        try {
            auditService.record(
                    AuditEntry.builder(
                                    context.tenantId(),
                                    AuditAction.EXTERNAL_TOOL_CALLED,
                                    AuditResourceType.TOOL_SERVER)
                            .actorId(context.userId())
                            .resourceId(qualifiedToolName)
                            .details("{\"server\":\""
                                    + escapeJson(serverPrefix)
                                    + "\"}")
                            .build());
        } catch (Exception e) {
            log.warn("Failed to audit external tool call");
        }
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
                        sb.append(String.format(
                                Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
