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

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.tool.BuiltInToolHandler;
import ai.evacortex.nyravio.tool.BuiltInToolRegistry;
import ai.evacortex.nyravio.tool.ToolExecutionType;
import ai.evacortex.nyravio.toolserver.ApprovalDecision;
import ai.evacortex.nyravio.toolserver.ApprovalRequest;
import ai.evacortex.nyravio.toolserver.ExternalToolRegistry;
import ai.evacortex.nyravio.toolserver.McpClient;
import ai.evacortex.nyravio.toolserver.McpJsonRpc;
import ai.evacortex.nyravio.toolserver.PersonalToolRegistry;
import ai.evacortex.nyravio.toolserver.PersonalToolServerConfigService;
import ai.evacortex.nyravio.toolserver.SharedToolPolicy;
import ai.evacortex.nyravio.toolserver.ToolApprovalService;
import ai.evacortex.nyravio.toolserver.ToolTrustService;
import ai.evacortex.nyravio.toolserver.TrustLevel;
import java.util.Locale;
import java.util.Optional;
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
    private final ExternalToolRegistry externalToolRegistry;
    private final PersonalToolRegistry personalToolRegistry;
    private final ToolTrustService trustService;
    private final ToolApprovalService approvalService;
    private final PersonalToolServerConfigService configService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final SharedToolPolicy sharedToolPolicy;
    private final ToolExecutionLedger executionLedger;

    @Autowired
    public DefaultToolDispatcher(
            BuiltInToolRegistry registry,
            ExternalToolRegistry externalToolRegistry,
            PersonalToolRegistry personalToolRegistry,
            ToolTrustService trustService,
            ToolApprovalService approvalService,
            PersonalToolServerConfigService configService,
            AuditService auditService,
            ObjectMapper objectMapper,
            SharedToolPolicy sharedToolPolicy,
            ToolExecutionLedger executionLedger) {
        this.registry = registry;
        this.externalToolRegistry = externalToolRegistry;
        this.personalToolRegistry = personalToolRegistry;
        this.trustService = trustService;
        this.approvalService = approvalService;
        this.configService = configService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.sharedToolPolicy = sharedToolPolicy;
        this.executionLedger = executionLedger;
    }

    @Override
    public CompletableFuture<ToolCallResult> dispatch(
            AccumulatedToolCall call,
            ToolDispatchContext context) {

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
            dispatched = dispatchInternal(call, context, reservation);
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
        return dispatched.handle((result, problem) -> {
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
        });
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
            ToolExecutionLedger.Reservation reservation) {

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
                && PersonalToolRegistry.isPersonalTool(
                        call.name())) {
            return dispatchPersonal(call, context, parsed, reservation);
        }

        if (parsed.isExternal()) {
            return dispatchExternal(call, context, parsed, reservation);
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
                return executeWithLedger(call, context, reservation, () ->
                        h.execute(call, context)
                        .thenApply(result -> result instanceof ToolCallResult.Success
                                ? new ToolCallResult.SideEffectAck(call.toolCallId(), call.name())
                                : result));
            }
            return executeWithLedger(call, context, reservation,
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
            ToolExecutionLedger.Reservation reservation) {

        if (sharedToolPolicy == null) {
            return executeExternalTool(call, context, parsed, false, null, reservation);
        }

        SharedToolPolicy.Decision decision = sharedToolPolicy.decide(
                context.tenantId(), context.userId(), parsed.serverPrefix());
        if (decision == SharedToolPolicy.Decision.DENY) {
            executionLedger.markDeniedBeforeDispatch(context, call, reservation);
            return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                    call.toolCallId(), call.name(), "Shared tool access denied"));
        }
        if (decision == SharedToolPolicy.Decision.ALLOW) {
            return executeExternalTool(call, context, parsed, false, null, reservation);
        }
        if (context.userId() == null || context.userId().isBlank()
                || context.executionControl() != null
                && !context.executionControl().isActive()) {
            executionLedger.markDeniedBeforeDispatch(context, call, reservation);
            return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                    call.toolCallId(), call.name(),
                    "Shared tool approval is not available"));
        }

        String expectedFingerprint = sharedToolPolicy.fingerprint(
                context.tenantId(), context.userId(), parsed.serverPrefix())
                .orElse(null);
        if (expectedFingerprint == null) {
            executionLedger.markDeniedBeforeDispatch(context, call, reservation);
            return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                    call.toolCallId(), call.name(),
                    "Shared MCP server is no longer authorized"));
        }
        ApprovalRequest request = new ApprovalRequest(
                null, context.conversationId(), context.tenantId(),
                context.userId(), call.name(), null, call.arguments(),
                parsed.serverPrefix(), false, expectedFingerprint);
        ToolApprovalService.PendingApprovalHandle handle =
                approvalService.requestApproval(request);
        if (context.executionControl() != null) {
            context.executionControl().onCancel(
                    () -> approvalService.cancelApproval(handle.approvalId()));
        }
        CompletableFuture<ToolCallResult> resolved = handle.future()
                .thenCompose(decisionResult -> {
                    if (decisionResult != ApprovalDecision.APPROVED
                            || context.executionControl() != null
                            && !context.executionControl().isActive()) {
                        if (decisionResult == ApprovalDecision.CANCELLED) {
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
                    if (!expectedFingerprint.equals(sharedToolPolicy.fingerprint(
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
                            reservation);
                })
                .exceptionally(approvalFailure -> {
                    log.error("Shared tool approval resolution failed for '{}' "
                            + "(correlationId={})", call.name(),
                            context.correlationId(), approvalFailure);
                    closeReservation(context, call, reservation,
                            ToolExecutionLedger.State.UNKNOWN);
                    return new ToolCallResult.Failure(call.toolCallId(), call.name(),
                            "UNKNOWN: tool approval resolution failed");
                });

        ApprovalRequest enriched = new ApprovalRequest(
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
            ToolExecutionLedger.Reservation reservation) {

        if (expectedFingerprint != null
                && (sharedToolPolicy == null
                    || !expectedFingerprint.equals(sharedToolPolicy.fingerprint(
                            context.tenantId(), context.userId(),
                            parsed.serverPrefix()).orElse(null)))) {
            executionLedger.markDeniedBeforeDispatch(context, call, reservation);
            return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                    call.toolCallId(), call.name(),
                    "Shared MCP authorization changed after approval"));
        }
        if (sharedToolPolicy != null) {
            SharedToolPolicy.Decision policy = sharedToolPolicy.decide(
                    context.tenantId(), context.userId(), parsed.serverPrefix());
            if (policy == SharedToolPolicy.Decision.DENY
                    || policy == SharedToolPolicy.Decision.REQUIRE_APPROVAL
                        && !approved) {
                executionLedger.markDeniedBeforeDispatch(context, call, reservation);
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Denied(
                                call.toolCallId(), call.name(),
                                "Shared tool authorization revoked"));
            }
        }

        Optional<McpClient> clientOpt =
                externalToolRegistry.resolveClient(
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

        return executeWithLedger(call, context, reservation, () -> {
            if (expectedFingerprint != null
                    && !expectedFingerprint.equals(sharedToolPolicy.fingerprint(
                            context.tenantId(), context.userId(),
                            parsed.serverPrefix()).orElse(null))) {
                return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                        call.toolCallId(), call.name(),
                        "Shared MCP authorization revoked before dispatch"));
            }
            CompletableFuture<McpJsonRpc.ToolCallResult> remote =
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
                    McpJsonRpc.ToolCallResult rich =
                            McpToolOutputLimiter.boundedRich(mcpResult);
                    String content = McpToolOutputLimiter.normalize(rich);
                    return new ToolCallResult.Success(
                            call.toolCallId(), call.name(), content, rich);
                })
                .whenComplete((result, ex) -> {
                    if (ex != null) {
                        log.warn("External tool '{}' transport failure "
                                        + "(correlationId={})",
                                call.name(), context.correlationId());
                        externalToolRegistry.evict(
                                context.tenantId(),
                                parsed.serverPrefix());
                    }
                });
        });
    }

    private CompletableFuture<ToolCallResult> dispatchPersonal(
            AccumulatedToolCall call,
            ToolDispatchContext context,
            ToolNameRouter.ParsedName parsed,
            ToolExecutionLedger.Reservation reservation) {

        String personalServerName =
                PersonalToolRegistry.extractServerName(
                        parsed.serverPrefix());

        String fingerprint = personalToolRegistry.fingerprint(
                context.tenantId(), context.userId(), personalServerName)
                .orElse(null);
        if (fingerprint == null) {
            executionLedger.markDeniedBeforeDispatch(context, call, reservation);
            executionLedger.recordDenied(context, call, "PERSONAL_CONNECTION_REVOKED");
            return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                    call.toolCallId(), call.name(), "Personal MCP connection is no longer authorized"));
        }
        TrustLevel effective = trustService.getEffectiveTrust(context.tenantId(), context.userId(),
                context.conversationId(), call.name(), fingerprint);

        boolean needsApproval = configService
                .isBlanketApprovalRequired()
                || effective == TrustLevel.ASK
                || effective == TrustLevel.SESSION;

        if (effective == TrustLevel.ALWAYS
                && !configService.isBlanketApprovalRequired()) {
            needsApproval = false;
        }

        if (needsApproval) {
            return dispatchPersonalWithApproval(
                    call, context, parsed, personalServerName, fingerprint,
                    reservation);
        }

        return executePersonalTool(
                call, context, parsed, personalServerName, fingerprint,
                reservation);
    }

    private CompletableFuture<ToolCallResult>
            dispatchPersonalWithApproval(
                    AccumulatedToolCall call,
                    ToolDispatchContext context,
                    ToolNameRouter.ParsedName parsed,
                    String personalServerName,
                    String expectedFingerprint,
                    ToolExecutionLedger.Reservation reservation) {

        ApprovalRequest approvalReq = new ApprovalRequest(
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

        ToolApprovalService.PendingApprovalHandle handle =
                approvalService.requestApproval(approvalReq);
        if (context.executionControl() != null) {
            context.executionControl().onCancel(
                    () -> approvalService.cancelApproval(handle.approvalId()));
        }

        CompletableFuture<ToolCallResult> resolvedFuture =
                handle.future().thenCompose(decision -> {
                    boolean sameConnection = expectedFingerprint == null
                            || expectedFingerprint.equals(personalToolRegistry.fingerprint(
                                    context.tenantId(), context.userId(),
                                    personalServerName).orElse(null));
                    if (decision == ApprovalDecision.APPROVED
                            && sameConnection
                            && (context.executionControl() == null
                                || context.executionControl().isActive())) {
                        auditPersonalCall(context, call.name(),
                                personalServerName,
                                AuditAction.PERSONAL_TOOL_APPROVED);
                        return executePersonalTool(
                                call, context, parsed,
                                personalServerName, expectedFingerprint,
                                reservation);
                    }
                    AuditAction action =
                            decision == ApprovalDecision.REJECTED
                                    ? AuditAction.PERSONAL_TOOL_REJECTED
                                    : AuditAction.PERSONAL_TOOL_CANCELLED;
                    auditPersonalCall(context, call.name(),
                            personalServerName, action);
                    if (decision == ApprovalDecision.CANCELLED) {
                        executionLedger.markCancelledBeforeDispatch(
                                context, call, reservation);
                    } else {
                        executionLedger.markDeniedBeforeDispatch(
                                context, call, reservation);
                    }
                    String msg = decision == ApprovalDecision.REJECTED
                            ? "Tool execution was rejected by user"
                            : "Tool execution was cancelled";
                    return CompletableFuture.completedFuture(
                            new ToolCallResult.Denied(
                                    call.toolCallId(), call.name(),
                                    msg));
                })
                .exceptionally(approvalFailure -> {
                    log.error("Personal tool approval resolution failed for '{}' "
                            + "(correlationId={})", call.name(),
                            context.correlationId(), approvalFailure);
                    closeReservation(context, call, reservation,
                            ToolExecutionLedger.State.UNKNOWN);
                    return new ToolCallResult.Failure(call.toolCallId(), call.name(),
                            "UNKNOWN: personal tool approval resolution failed");
                });

        return CompletableFuture.completedFuture(
                new ToolCallResult.ApprovalPending(
                        call.toolCallId(), call.name(),
                        handle.approvalId(),
                        new ApprovalRequest(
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
            ToolExecutionLedger.Reservation reservation) {

        if (expectedFingerprint != null
                && !expectedFingerprint.equals(personalToolRegistry.fingerprint(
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

        Optional<McpClient> clientOpt =
                personalToolRegistry.resolveClient(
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

        return executeWithLedger(call, context, reservation, () -> {
            if (expectedFingerprint != null
                    && !expectedFingerprint.equals(personalToolRegistry.fingerprint(
                            context.tenantId(), context.userId(),
                            personalServerName).orElse(null))) {
                return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                        call.toolCallId(), call.name(),
                        "Personal MCP connection authorization revoked"));
            }
            CompletableFuture<McpJsonRpc.ToolCallResult> remote =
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
                    McpJsonRpc.ToolCallResult rich =
                            McpToolOutputLimiter.boundedRich(mcpResult);
                    String content = McpToolOutputLimiter.normalize(rich);
                    return new ToolCallResult.Success(
                            call.toolCallId(), call.name(), content, rich);
                })
                .whenComplete((result, ex) -> {
                    if (ex != null) {
                        log.warn("Personal tool '{}' transport failure "
                                + "(correlationId={})",
                                call.name(), context.correlationId());
                        personalToolRegistry.evict(
                                context.tenantId(), context.userId(),
                                personalServerName);
                    }
                });
        });
    }

    private CompletableFuture<ToolCallResult> executeWithLedger(
            AccumulatedToolCall call, ToolDispatchContext context,
            ToolExecutionLedger.Reservation reservation,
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
                context.executionControl().onCancel(
                        () -> executionLedger.markUnknown(context, call, reservation));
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
        return started.handle((result, failure) -> {
            boolean stillActive = context.executionControl() == null
                    || context.executionControl().isActive();
            if (failure == null && stillActive
                    && (result instanceof ToolCallResult.Success
                        || result instanceof ToolCallResult.SideEffectAck)) {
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
                if (result instanceof ToolCallResult.Success success
                        && context.executionControl() != null
                        && !context.executionControl().reserveResultBytes(
                                estimateResultBytes(success))) {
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
        }).whenComplete((result, failure) -> {
            if (permit != null) {
                permit.close();
            }
        });
    }

    private static long estimateResultBytes(ToolCallResult.Success result) {
        long bytes = result.content() == null ? 0
                : result.content().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        McpJsonRpc.ToolCallResult rich = result.richContent();
        if (rich == null) return bytes;
        if (rich.structuredContent() != null) {
            bytes += rich.structuredContent().toString().getBytes(
                    java.nio.charset.StandardCharsets.UTF_8).length;
        }
        if (rich.content() != null) {
            for (McpJsonRpc.ToolCallContent part : rich.content()) {
                if (part != null && part.raw() != null) {
                    bytes += part.raw().toString().getBytes(
                            java.nio.charset.StandardCharsets.UTF_8).length;
                }
            }
        }
        return bytes;
    }

    private void auditToolLifecycle(ToolDispatchContext context,
                                    AccumulatedToolCall call,
                                    AuditAction action) {
        try {
            AuditResourceType resourceType = PersonalToolRegistry.isPersonalTool(call.name())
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
