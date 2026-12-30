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

import static ai.evacortex.nyravio.tool.ToolExecutionLifecycle.withContext;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.common.AsyncContextSnapshot;
import ai.evacortex.nyravio.llm.AccumulatedToolCall;
import ai.evacortex.nyravio.llm.ExternalToolDispatchPort;
import ai.evacortex.nyravio.llm.RichToolOutput;
import ai.evacortex.nyravio.llm.ToolApprovalInfo;
import ai.evacortex.nyravio.llm.ToolCallResult;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import ai.evacortex.nyravio.llm.ToolDispatcher;
import ai.evacortex.nyravio.llm.ToolExecutionLedger;
import ai.evacortex.nyravio.llm.ToolNameRouter;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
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
    private final ToolDispatchAudit audit;
    private final ToolExecutionLifecycle lifecycle;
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
        this.audit = new ToolDispatchAudit(auditService, toolPort);
        this.lifecycle = new ToolExecutionLifecycle(executionLedger, audit);
        this.objectMapper = objectMapper;
        this.executionLedger = executionLedger;
    }

    @Override
    public boolean canRunConcurrently(String toolName) {
        return !ToolNameRouter.parse(toolName).isExternal() && registry.handler(toolName)
                .filter(handler -> handler.executionType() == ToolExecutionType.RESULT_BACK)
                .map(BuiltInToolHandler::canRunConcurrently).orElse(false);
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

        return lifecycle.dispatch(call, context, snapshot,
                reservation -> dispatchInternal(call, context, reservation, snapshot));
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
                return lifecycle.execute(call, context, reservation, snapshot, () ->
                        h.execute(call, context)
                                .thenApply(result -> lifecycle.sideEffectResult(call, context, result)));
            }
            return lifecycle.execute(call, context, reservation, snapshot,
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
                parsed.serverPrefix(), false, expectedFingerprint,
                context.executionControl() == null ? null : context.executionControl().deadline(), "ASK");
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
                                        decisionResult.message(), decisionResult == ExternalToolDispatchPort.ApprovalOutcome.CANCELLED));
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
                        lifecycle.resolveApprovalFailure(context, call, reservation, failure)));

        ToolApprovalInfo enriched = new ToolApprovalInfo(
                handle.approvalId(), context.conversationId(),
                context.tenantId(), context.userId(), call.name(),
                null, call.arguments(), parsed.serverPrefix(), false,
                expectedFingerprint, handle.expiresAt(), handle.trustCeiling());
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

        return executeRemote(call, context, reservation, snapshot, arguments -> {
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
                    audit.external(context, call.name(),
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
                call, context, parsed, personalServerName, fingerprint, false,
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
                expectedFingerprint,
                context.executionControl() == null ? null : context.executionControl().deadline(), "ASK");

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
                        audit.personal(context, call.name(),
                                personalServerName,
                                AuditAction.PERSONAL_TOOL_APPROVED);
                        return executePersonalTool(
                                call, context, parsed,
                                personalServerName, expectedFingerprint, true,
                                reservation, snapshot);
                    }
                    AuditAction action =
                            decision == ExternalToolDispatchPort.ApprovalOutcome.REJECTED
                                    ? AuditAction.PERSONAL_TOOL_REJECTED
                                    : AuditAction.PERSONAL_TOOL_CANCELLED;
                    audit.personal(context, call.name(),
                            personalServerName, action);
                    if (decision == ExternalToolDispatchPort.ApprovalOutcome.CANCELLED) {
                        executionLedger.markCancelledBeforeDispatch(
                                context, call, reservation);
                    } else {
                        executionLedger.markDeniedBeforeDispatch(
                                context, call, reservation);
                    }
                    return CompletableFuture.completedFuture(
                            new ToolCallResult.Denied(
                                    call.toolCallId(), call.name(),
                                    decision.message(), decision == ExternalToolDispatchPort.ApprovalOutcome.CANCELLED));
                }))
                .exceptionally(failure -> withContext(snapshot, () ->
                        lifecycle.resolveApprovalFailure(context, call, reservation, failure)));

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
                                true, expectedFingerprint, handle.expiresAt(), handle.trustCeiling()),
                        resolvedFuture));
    }

    private CompletableFuture<ToolCallResult> executePersonalTool(
            AccumulatedToolCall call,
            ToolDispatchContext context,
            ToolNameRouter.ParsedName parsed,
            String personalServerName,
            String expectedFingerprint, boolean approved,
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

        return executeRemote(call, context, reservation, snapshot, arguments -> {
            if (expectedFingerprint != null
                    && !expectedFingerprint.equals(toolPort.personalFingerprint(
                            context.tenantId(), context.userId(),
                            personalServerName).orElse(null))) {
                return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                        call.toolCallId(), call.name(),
                        "Personal MCP connection authorization revoked"));
            }
            if (!approved && (toolPort.isBlanketApprovalRequired()
                    || toolPort.evaluateTrust(context.tenantId(), context.userId(), context.conversationId(),
                            call.name(), expectedFingerprint) != ExternalToolDispatchPort.TrustDecision.ALWAYS)) {
                return CompletableFuture.completedFuture(new ToolCallResult.Denied(
                        call.toolCallId(), call.name(), "Personal tool permission revoked"));
            }
            CompletableFuture<RichToolOutput> remote =
                    context.executionControl() != null
                    ? clientOpt.get().callTool(parsed.localName(), arguments,
                            context.executionControl())
                    : clientOpt.get().callTool(parsed.localName(), arguments);
            return remote.<ToolCallResult>thenApply(mcpResult -> {
                    audit.personal(context, call.name(),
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

    private CompletableFuture<ToolCallResult> executeRemote(
            AccumulatedToolCall call, ToolDispatchContext context,
            ToolExecutionLedger.Reservation reservation, AsyncContextSnapshot snapshot,
            Function<JsonNode, CompletableFuture<ToolCallResult>> operation) {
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

        return lifecycle.execute(call, context, reservation, snapshot, () -> operation.apply(arguments));
    }
}
