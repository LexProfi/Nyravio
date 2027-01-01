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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.common.AsyncContextSnapshot;
import ai.evacortex.nyravio.corpus.DocumentEvidence;
import ai.evacortex.nyravio.llm.AccumulatedToolCall;
import ai.evacortex.nyravio.llm.ExecutionControl;
import ai.evacortex.nyravio.llm.ExternalToolDispatchPort;
import ai.evacortex.nyravio.llm.ToolCallResult;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import ai.evacortex.nyravio.llm.ToolExecutionLedger;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ToolExecutionLifecycleTest {
    private final ToolExecutionLedger ledger = mock(ToolExecutionLedger.class);
    private final AuditService records = mock(AuditService.class);
    private final ExternalToolDispatchPort port = mock(ExternalToolDispatchPort.class);
    private final ToolDispatchAudit audit = new ToolDispatchAudit(records, port);
    private final ToolExecutionLifecycle lifecycle = new ToolExecutionLifecycle(ledger, audit);
    private final AccumulatedToolCall call = new AccumulatedToolCall(0, "id", "search", "{}");
    private final ToolExecutionLedger.Reservation reservation = new ToolExecutionLedger.Reservation(
            "reservation", true, ToolExecutionLedger.State.RESERVED);
    private final ExecutionControl control = new ExecutionControl(Instant.now().plusSeconds(30), 1, 4, 5);
    private final ToolDispatchContext context = new ToolDispatchContext(
            "tenant", "user", null, "correlation", "conversation", null, Set.of(call.name()), control);

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    void completionRestoresCallingTenantAndReleasesPermitAfterStart() {
        TenantContext.set("tenant");
        var snapshot = AsyncContextSnapshot.captureRequiringTenant();
        when(ledger.markStarted(context, call, reservation)).thenReturn(true);
        when(ledger.markSucceeded(context, call, reservation)).thenAnswer(invocation -> {
            assertThat(TenantContext.require()).isEqualTo("tenant");
            return true;
        });
        var remote = new CompletableFuture<ToolCallResult>();
        var result = lifecycle.execute(call, context, reservation, snapshot, () -> remote);
        TenantContext.set("other");
        var success = new ToolCallResult.Success("id", "search", "done");
        remote.complete(success);

        assertThat(result.join()).isSameAs(success);
        assertThat(TenantContext.require()).isEqualTo("other");
        verify(ledger).markSucceeded(context, call, reservation);
        assertThatCode(() -> control.reserveOperation(1).close()).doesNotThrowAnyException();
    }

    @Test
    void ambiguousProviderResponseIsUnknownInBothLedgerAndAudit() {
        TenantContext.set("tenant");
        var image = new AccumulatedToolCall(0, "id", "generate_image", "{}");
        when(ledger.reserve(context, image)).thenReturn(reservation);
        when(ledger.markStarted(context, image, reservation)).thenReturn(true);
        var failure = new ToolCallResult.Failure("id", "generate_image", "UNKNOWN: lost provider response");
        var snapshot = AsyncContextSnapshot.captureRequiringTenant();
        var result = lifecycle.dispatch(image, context, snapshot, token ->
                lifecycle.execute(image, context, token, snapshot, () -> CompletableFuture.completedFuture(failure)));
        assertThat(result.join()).isSameAs(failure);
        verify(ledger).markUnknown(context, image, reservation);
        verify(ledger, never()).markFailed(context, image, reservation);
        verify(ledger).recordOutcome(context, image, ToolExecutionLedger.State.UNKNOWN, "OUTCOME_UNDETERMINED");
    }

    @Test
    void oversizedEvidenceFailsBeforeDurableSuccess() {
        TenantContext.set("tenant");
        when(ledger.markStarted(context, call, reservation)).thenReturn(true);
        var success = new ToolCallResult.Success("id", "search", "ok", null,
                DocumentEvidence.tool("tenant", List.of()));
        var result = lifecycle.execute(call, context, reservation, AsyncContextSnapshot.captureRequiringTenant(),
                () -> CompletableFuture.completedFuture(success));

        assertThat(result.join()).isInstanceOf(ToolCallResult.Failure.class);
        verify(ledger).markFailed(context, call, reservation);
        verify(ledger, never()).markSucceeded(context, call, reservation);
    }

    @Test
    void sideEffectAcknowledgementDebitsUtf8BytesOnceAndKeepsAnEmptyAckOnOverflow() {
        var result = new ToolCallResult.Success("id", "search", "🌊");
        assertThat(lifecycle.sideEffectResult(call, context, result))
                .isEqualTo(new ToolCallResult.SideEffectAck("id", "search", "🌊"));
        assertThat(lifecycle.sideEffectResult(call, context, new ToolCallResult.Success("id", "search", "x")))
                .isEqualTo(new ToolCallResult.SideEffectAck("id", "search"));
    }

    @Test
    void personalAuditEscapesServerAndScopesActorAndResource() {
        audit.personal(context, "server::search", "a\"b\n", AuditAction.PERSONAL_TOOL_EXECUTED);
        var entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(records).record(entry.capture());
        assertThat(entry.getValue().getDetails()).isEqualTo("{\"server\":\"a\\\"b\\n\",\"source\":\"personal\"}");
        assertThat(entry.getValue().getTenantId()).isEqualTo("tenant");
        assertThat(entry.getValue().getActorId()).isEqualTo("user");
        assertThat(entry.getValue().getResourceType()).isEqualTo(AuditResourceType.PERSONAL_TOOL_SERVER);
        assertThat(entry.getValue().getResourceId()).isEqualTo("server::search");
        assertThat(entry.getValue().getAction()).isEqualTo(AuditAction.PERSONAL_TOOL_EXECUTED);
    }

    @Test
    void auditLookupFailureCannotReplaceAnAlreadyCompletedResult() {
        when(ledger.reserve(context, call)).thenReturn(reservation);
        doThrow(new IllegalStateException()).when(port).isPersonalTool(call.name());
        TenantContext.set("tenant");
        var success = new ToolCallResult.SideEffectAck("id", "search");
        var result = lifecycle.dispatch(call, context, AsyncContextSnapshot.captureRequiringTenant(),
                reserved -> CompletableFuture.completedFuture(success));
        assertThat(result.join()).isSameAs(success);
        verify(ledger).recordOutcome(context, call, ToolExecutionLedger.State.SUCCEEDED, "DISPATCH_SUCCEEDED");
    }
}
