/*
 * Nyravio — Open-Source AI Workspace
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.llm.AccumulatedToolCall;
import ai.evacortex.nyravio.llm.ExecutionControl;
import ai.evacortex.nyravio.llm.ExternalToolDispatchPort;
import ai.evacortex.nyravio.llm.RichToolContent;
import ai.evacortex.nyravio.llm.RichToolOutput;
import ai.evacortex.nyravio.llm.ToolCallResult;
import ai.evacortex.nyravio.llm.ToolDefinition;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import ai.evacortex.nyravio.llm.ToolExecutionLedger;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class DefaultToolDispatcherLedgerTest {

    @BeforeEach
    void setTenantContext() {
        TenantContext.set("test-tenant");
    }

    @AfterEach
    void clearTenantContext() {
        TenantContext.clear();
    }

    @Test
    void completedRemoteMutationWithOversizedResultStillAcknowledgesSuccess() {
        var registry = new BuiltInToolRegistry(List.of());
        var toolPort = mock(ExternalToolDispatchPort.class);
        var audit = mock(AuditService.class);
        var ledger = mock(ToolExecutionLedger.class);
        var client = mock(ExternalToolDispatchPort.ToolClient.class);

        var control = new ExecutionControl(
                Instant.now().plusSeconds(30), 2, 1, 4);
        var call = new AccumulatedToolCall(
                0, "call-1", "server::mutate", "{}");
        var context = new ToolDispatchContext(
                "test-tenant", "alice", null, "correlation-1", "conversation-1",
                null, Set.of(call.name()), control);
        var reservation = new ToolExecutionLedger.Reservation(
                "reservation-1", true, ToolExecutionLedger.State.RESERVED);

        when(toolPort.evaluateSharedPolicy("test-tenant", "alice", "server"))
                .thenReturn(ExternalToolDispatchPort.PolicyDecision.ALLOW);
        when(toolPort.resolveSharedClient("test-tenant", "alice", "server"))
                .thenReturn(Optional.of(client));
        when(ledger.reserve(context, call)).thenReturn(reservation);
        when(ledger.markStarted(context, call, reservation)).thenReturn(true);
        when(ledger.markSucceeded(context, call, reservation)).thenReturn(true);
        doThrow(new IllegalStateException("simulated audit outage"))
                .when(ledger).recordOutcome(context, call,
                        ToolExecutionLedger.State.SUCCEEDED,
                        "DISPATCH_SUCCEEDED");
        when(client.callTool(eq("mutate"), any(JsonNode.class), eq(control)))
                .thenReturn(CompletableFuture.completedFuture(
                        new RichToolOutput(
                                List.of(new RichToolContent(
                                        "text", "remote operation completed")),
                                false)));

        var dispatcher = new DefaultToolDispatcher(
                registry, toolPort, audit, new ObjectMapper(), ledger);
        ToolCallResult result = dispatcher.dispatch(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.SideEffectAck.class);
        assertThat(result.toolCallId()).isEqualTo(call.toolCallId());
        verify(ledger).markSucceeded(context, call, reservation);
        verify(ledger, never()).markUnknown(context, call, reservation);
    }

    @Test
    void completedSideEffectCannotReportSuccessWhenLedgerCasLosesCancellationRace() {
        ai.evacortex.nyravio.tool.BuiltInToolHandler sideEffect =
                new ai.evacortex.nyravio.tool.BuiltInToolHandler() {
                    @Override
                    public String toolName() { return "mutate"; }

                    @Override
                    public ToolDefinition toolDefinition() {
                        return new ToolDefinition("mutate", "test", "{}");
                    }

                    @Override
                    public ai.evacortex.nyravio.tool.ToolExecutionType executionType() {
                        return ai.evacortex.nyravio.tool.ToolExecutionType.SIDE_EFFECT;
                    }

                    @Override
                    public CompletableFuture<ToolCallResult> execute(
                            AccumulatedToolCall call, ToolDispatchContext context) {
                        return CompletableFuture.completedFuture(
                                new ToolCallResult.Success(
                                        call.toolCallId(), call.name(), "committed remotely"));
                    }
                };
        var ledger = mock(ToolExecutionLedger.class);
        var registry = new BuiltInToolRegistry(List.of(sideEffect));
        var call = new AccumulatedToolCall(0, "call-cancelled", "mutate", "{}");
        var context = new ToolDispatchContext(
                "tenant", "alice", null, "corr-cancel", "conversation",
                null, Set.of(call.name()), null);
        var reservation = new ToolExecutionLedger.Reservation(
                "reservation-cancelled", true, ToolExecutionLedger.State.RESERVED);

        when(ledger.reserve(context, call)).thenReturn(reservation);
        when(ledger.markStarted(context, call, reservation)).thenReturn(true);
        when(ledger.markSucceeded(context, call, reservation)).thenReturn(false);
        var dispatcher = new DefaultToolDispatcher(
                registry, mock(ExternalToolDispatchPort.class),
                mock(AuditService.class), new ObjectMapper(), ledger);

        ToolCallResult result = dispatcher.dispatch(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .startsWith("UNKNOWN:");
        verify(ledger).markSucceeded(context, call, reservation);
    }

    @Test
    void completedRemoteCommandWithDatabaseAckFailureReturnsUnknown() {
        var registry = new BuiltInToolRegistry(List.of());
        var toolPort = mock(ExternalToolDispatchPort.class);
        var ledger = mock(ToolExecutionLedger.class);
        var client = mock(ExternalToolDispatchPort.ToolClient.class);
        var call = new AccumulatedToolCall(
                0, "call-db-failure", "server::mutate", "{}");
        var context = new ToolDispatchContext(
                "test-tenant", "alice", null, "correlation-db", "conversation",
                null, Set.of(call.name()), null);
        var reservation = new ToolExecutionLedger.Reservation(
                "reservation-db", true, ToolExecutionLedger.State.RESERVED);

        when(toolPort.evaluateSharedPolicy("test-tenant", "alice", "server"))
                .thenReturn(ExternalToolDispatchPort.PolicyDecision.ALLOW);
        when(toolPort.resolveSharedClient("test-tenant", "alice", "server"))
                .thenReturn(Optional.of(client));
        when(ledger.reserve(context, call)).thenReturn(reservation);
        when(ledger.markStarted(context, call, reservation)).thenReturn(true);
        when(ledger.markSucceeded(context, call, reservation))
                .thenThrow(new IllegalStateException("simulated database outage"));
        doThrow(new IllegalStateException("simulated audit outage"))
                .when(ledger).recordOutcome(context, call,
                        ToolExecutionLedger.State.UNKNOWN,
                        "OUTCOME_UNDETERMINED");
        when(client.callTool(eq("mutate"), any(JsonNode.class)))
                .thenReturn(CompletableFuture.completedFuture(
                        new RichToolOutput(
                                List.of(new RichToolContent("text", "done")),
                                false)));

        var dispatcher = new DefaultToolDispatcher(
                registry, toolPort, mock(AuditService.class),
                new ObjectMapper(), ledger);
        ToolCallResult result = dispatcher.dispatch(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .startsWith("UNKNOWN:")
                .doesNotContain("database outage");
        verify(ledger).recordOutcome(context, call,
                ToolExecutionLedger.State.UNKNOWN, "OUTCOME_UNDETERMINED");
    }

    @Test
    void duplicateReservationBeforeApprovalBlocksEntireDispatch() {
        var ledger = mock(ToolExecutionLedger.class);
        var call = new AccumulatedToolCall(0, "dup-call", "server::write", "{}");
        var context = new ToolDispatchContext(
                "tenant", "alice", null, "corr-dup", "conversation",
                null, Set.of(call.name()), null);
        when(ledger.reserve(context, call)).thenReturn(
                new ToolExecutionLedger.Reservation(
                        "existing-id", false,
                        ToolExecutionLedger.State.STARTED));

        var dispatcher = new DefaultToolDispatcher(
                new BuiltInToolRegistry(List.of()),
                mock(ExternalToolDispatchPort.class),
                mock(AuditService.class), new ObjectMapper(), ledger);

        ToolCallResult result = dispatcher.dispatch(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("already recorded");
        verify(ledger, never()).markStarted(any(), any(), any());
        verify(ledger, never()).markDeniedBeforeDispatch(any(), any(), any());
    }

    @Test
    void ledgerUnavailableBlocksDispatchWithoutApprovalOrHandler() {
        var ledger = mock(ToolExecutionLedger.class);
        var call = new AccumulatedToolCall(0, "fail-call", "server::write", "{}");
        var context = new ToolDispatchContext(
                "tenant", "alice", null, "corr-fail", "conversation",
                null, Set.of(call.name()), null);
        when(ledger.reserve(context, call))
                .thenThrow(new RuntimeException("database unavailable"));

        var dispatcher = new DefaultToolDispatcher(
                new BuiltInToolRegistry(List.of()),
                mock(ExternalToolDispatchPort.class),
                mock(AuditService.class), new ObjectMapper(), ledger);

        ToolCallResult result = dispatcher.dispatch(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("not safely authorized");
        verify(ledger, never()).markStarted(any(), any(), any());
    }

    @Test
    void authorizationDenialPersistsDeniedNotFailed() {
        var ledger = mock(ToolExecutionLedger.class);
        var call = new AccumulatedToolCall(0, "denied-call", "server::write", "{}");
        var context = new ToolDispatchContext(
                "tenant", "alice", null, "corr-denied", "conversation",
                null, Set.of("other_tool"), null);
        var reservation = new ToolExecutionLedger.Reservation(
                "res-denied", true, ToolExecutionLedger.State.RESERVED);
        when(ledger.reserve(context, call)).thenReturn(reservation);
        when(ledger.markDeniedBeforeDispatch(context, call, reservation))
                .thenReturn(true);

        var dispatcher = new DefaultToolDispatcher(
                new BuiltInToolRegistry(List.of()),
                mock(ExternalToolDispatchPort.class),
                mock(AuditService.class), new ObjectMapper(), ledger);

        ToolCallResult result = dispatcher.dispatch(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Denied.class);
        assertThat(((ToolCallResult.Denied) result).reason())
                .contains("not authorized");
        verify(ledger).markDeniedBeforeDispatch(context, call, reservation);
        verify(ledger, never()).markFailed(any(), any(), any());
        verify(ledger, never()).markFailedBeforeDispatch(any(), any(), any());
    }

    @Test
    void cancellationBeforeExecutionPersistsCancelledState() {
        var ledger = mock(ToolExecutionLedger.class);
        var control = new ExecutionControl(
                Instant.now().minusSeconds(10), 2, 4096, 4);
        var call = new AccumulatedToolCall(0, "cancel-call", "server::write", "{}");
        var context = new ToolDispatchContext(
                "tenant", "alice", null, "corr-cancel", "conversation",
                null, Set.of(call.name()), control);
        var reservation = new ToolExecutionLedger.Reservation(
                "res-cancel", true, ToolExecutionLedger.State.RESERVED);
        when(ledger.reserve(context, call)).thenReturn(reservation);

        var dispatcher = new DefaultToolDispatcher(
                new BuiltInToolRegistry(List.of()),
                mock(ExternalToolDispatchPort.class),
                mock(AuditService.class), new ObjectMapper(), ledger);

        ToolCallResult result = dispatcher.dispatch(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Denied.class);
        verify(ledger).markCancelledBeforeDispatch(context, call, reservation);
        verify(ledger, never()).markFailed(any(), any(), any());
        verify(ledger, never()).markDeniedBeforeDispatch(any(), any(), any());
    }

    @Test
    void toolRemovedByFinalValidationIsDenied() {
        var ledger = mock(ToolExecutionLedger.class);
        var call = new AccumulatedToolCall(0, "removed-call", "remember", "{}");
        var context = new ToolDispatchContext(
                "tenant", "alice", null, "corr-removed", "conversation",
                null, Set.of("search_knowledge"), null);
        var reservation = new ToolExecutionLedger.Reservation(
                "res-removed", true, ToolExecutionLedger.State.RESERVED);
        when(ledger.reserve(context, call)).thenReturn(reservation);
        when(ledger.markDeniedBeforeDispatch(context, call, reservation))
                .thenReturn(true);

        var dispatcher = new DefaultToolDispatcher(
                new BuiltInToolRegistry(List.of()),
                mock(ExternalToolDispatchPort.class),
                mock(AuditService.class), new ObjectMapper(), ledger);

        ToolCallResult result = dispatcher.dispatch(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Denied.class);
        assertThat(((ToolCallResult.Denied) result).reason())
                .contains("not authorized");
        verify(ledger).markDeniedBeforeDispatch(context, call, reservation);
    }

    @Test
    void approvalFutureExceptionClosesReservation() {
        var ledger = mock(ToolExecutionLedger.class);
        var toolPort = mock(ExternalToolDispatchPort.class);
        var call = new AccumulatedToolCall(0, "exc-call", "server::write", "{}");
        var context = new ToolDispatchContext(
                "tenant", "alice", null, "corr-exc", "conversation",
                null, Set.of(call.name()), null);
        var reservation = new ToolExecutionLedger.Reservation(
                "res-exc", true, ToolExecutionLedger.State.RESERVED);

        when(ledger.reserve(context, call)).thenReturn(reservation);
        when(ledger.markFailedBeforeDispatch(context, call, reservation))
                .thenReturn(true);
        when(toolPort.evaluateSharedPolicy("tenant", "alice", "server"))
                .thenReturn(ExternalToolDispatchPort.PolicyDecision.REQUIRE_APPROVAL);
        when(toolPort.sharedFingerprint("tenant", "alice", "server"))
                .thenReturn(Optional.of("fp-1"));
        CompletableFuture<ExternalToolDispatchPort.ApprovalOutcome> failingFuture =
                CompletableFuture.failedFuture(
                        new RuntimeException("approval service crashed"));
        when(toolPort.requestApproval(any()))
                .thenReturn(new ExternalToolDispatchPort.PendingApproval(
                        "approval-1", failingFuture));

        var dispatcher = new DefaultToolDispatcher(
                new BuiltInToolRegistry(List.of()),
                toolPort, mock(AuditService.class), new ObjectMapper(),
                ledger);

        ToolCallResult result = dispatcher.dispatch(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.ApprovalPending.class);
        ToolCallResult.ApprovalPending pending = (ToolCallResult.ApprovalPending) result;
        ToolCallResult resolved = pending.resolvedFuture().join();

        assertThat(resolved).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) resolved).errorMessage())
                .doesNotStartWith("UNKNOWN:");
        verify(ledger, never()).markStarted(any(), any(), any());
        verify(ledger).markFailedBeforeDispatch(context, call, reservation);
    }

    @Test
    void personalApprovalExceptionRecordsFailedNotUnknown() {
        var ledger = mock(ToolExecutionLedger.class);
        var toolPort = mock(ExternalToolDispatchPort.class);
        var call = new AccumulatedToolCall(
                0, "personal-exc", "personal::myserver::tool", "{}");
        var context = new ToolDispatchContext(
                "tenant", "alice", null, "corr-personal-exc", "conversation",
                null, Set.of(call.name()), null);
        var reservation = new ToolExecutionLedger.Reservation(
                "res-personal-exc", true, ToolExecutionLedger.State.RESERVED);

        when(ledger.reserve(context, call)).thenReturn(reservation);
        when(ledger.markFailedBeforeDispatch(context, call, reservation))
                .thenReturn(true);
        when(toolPort.isPersonalTool(call.name())).thenReturn(true);
        when(toolPort.extractPersonalServerName("personal::myserver"))
                .thenReturn("myserver");
        when(toolPort.personalFingerprint("tenant", "alice", "myserver"))
                .thenReturn(Optional.of("fp-p1"));
        when(toolPort.evaluateTrust(any(), any(), any(), any(), any()))
                .thenReturn(ExternalToolDispatchPort.TrustDecision.ASK);
        when(toolPort.isBlanketApprovalRequired()).thenReturn(false);

        CompletableFuture<ExternalToolDispatchPort.ApprovalOutcome> failingFuture =
                CompletableFuture.failedFuture(
                        new RuntimeException("personal approval service crashed"));
        when(toolPort.requestApproval(any()))
                .thenReturn(new ExternalToolDispatchPort.PendingApproval(
                        "personal-approval-1", failingFuture));

        var dispatcher = new DefaultToolDispatcher(
                new BuiltInToolRegistry(List.of()),
                toolPort, mock(AuditService.class), new ObjectMapper(),
                ledger);

        ToolCallResult result = dispatcher.dispatch(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.ApprovalPending.class);
        ToolCallResult.ApprovalPending pending =
                (ToolCallResult.ApprovalPending) result;
        ToolCallResult resolved = pending.resolvedFuture().join();

        assertThat(resolved).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) resolved).errorMessage())
                .doesNotStartWith("UNKNOWN:");
        verify(ledger, never()).markStarted(any(), any(), any());
        verify(ledger, never()).markUnknown(any(), any(), any());
        verify(ledger).markFailedBeforeDispatch(context, call, reservation);
    }

    @Test
    void successAfterCancellationReturnsUnknownNotSuccess() {
        var control = new ExecutionControl(
                Instant.now().plusSeconds(30), 2, 4096, 4);
        ai.evacortex.nyravio.tool.BuiltInToolHandler handler =
                new ai.evacortex.nyravio.tool.BuiltInToolHandler() {
                    @Override
                    public String toolName() { return "mutate"; }

                    @Override
                    public ToolDefinition toolDefinition() {
                        return new ToolDefinition("mutate", "test", "{}");
                    }

                    @Override
                    public ai.evacortex.nyravio.tool.ToolExecutionType executionType() {
                        return ai.evacortex.nyravio.tool.ToolExecutionType.SIDE_EFFECT;
                    }

                    @Override
                    public CompletableFuture<ToolCallResult> execute(
                            AccumulatedToolCall call, ToolDispatchContext ctx) {
                        control.cancel();
                        return CompletableFuture.completedFuture(
                                new ToolCallResult.Success(
                                        call.toolCallId(), call.name(), "done"));
                    }
                };
        var ledger = mock(ToolExecutionLedger.class);
        var registry = new BuiltInToolRegistry(List.of(handler));
        var call = new AccumulatedToolCall(0, "post-cancel", "mutate", "{}");
        var context = new ToolDispatchContext(
                "tenant", "alice", null, "corr-post-cancel", "conversation",
                null, Set.of(call.name()), control);
        var reservation = new ToolExecutionLedger.Reservation(
                "res-post-cancel", true, ToolExecutionLedger.State.RESERVED);

        when(ledger.reserve(context, call)).thenReturn(reservation);
        when(ledger.markStarted(context, call, reservation)).thenReturn(true);

        var dispatcher = new DefaultToolDispatcher(
                registry, mock(ExternalToolDispatchPort.class),
                mock(AuditService.class), new ObjectMapper(), ledger);

        ToolCallResult result = dispatcher.dispatch(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .startsWith("UNKNOWN:")
                .contains("cancellation");
        // markUnknown is called by both the onCancel callback and the
        // post-cancellation handler — both paths are correct.
        verify(ledger, atLeast(1)).markUnknown(context, call, reservation);
        verify(ledger, never()).markFailed(any(), any(), any());
        verify(ledger, never()).markSucceeded(any(), any(), any());
    }

    @ParameterizedTest
    @CsvSource({
            "CANCELLED, Denied,  Tool execution was cancelled",
            "DENIED,    Denied,  Tool execution was denied",
            "SUCCEEDED, Success, Tool completed successfully",
            "FAILED,    Failure, Tool execution failed",
            "UNKNOWN,   Failure, UNKNOWN: tool may have executed"
    })
    void lostCasFallbackReadsConfirmedStateAndReturnsMatchingResult(
            ToolExecutionLedger.State terminalState,
            String expectedType,
            String expectedMessagePrefix) {
        var ledger = mock(ToolExecutionLedger.class);
        var toolPort = mock(ExternalToolDispatchPort.class);
        var call = new AccumulatedToolCall(
                0, "lost-cas-call", "server::write", "{}");
        var context = new ToolDispatchContext(
                "tenant", "alice", null, "corr-lost-cas", "conversation",
                null, Set.of(call.name()), null);
        var reservation = new ToolExecutionLedger.Reservation(
                "res-lost-cas", true, ToolExecutionLedger.State.RESERVED);

        when(ledger.reserve(context, call)).thenReturn(reservation);
        when(ledger.markFailedBeforeDispatch(context, call, reservation))
                .thenReturn(false);
        when(ledger.markUnknown(context, call, reservation))
                .thenReturn(false);
        when(ledger.confirmedState("res-lost-cas", context))
                .thenReturn(Optional.of(terminalState));
        when(toolPort.evaluateSharedPolicy("tenant", "alice", "server"))
                .thenReturn(ExternalToolDispatchPort.PolicyDecision.REQUIRE_APPROVAL);
        when(toolPort.sharedFingerprint("tenant", "alice", "server"))
                .thenReturn(Optional.of("fp-cas"));
        when(toolPort.requestApproval(any()))
                .thenReturn(new ExternalToolDispatchPort.PendingApproval(
                        "approval-cas",
                        CompletableFuture.failedFuture(
                                new RuntimeException("approval crashed"))));

        var dispatcher = new DefaultToolDispatcher(
                new BuiltInToolRegistry(List.of()),
                toolPort, mock(AuditService.class), new ObjectMapper(),
                ledger);

        ToolCallResult result = dispatcher.dispatch(call, context).join();
        assertThat(result).isInstanceOf(ToolCallResult.ApprovalPending.class);
        ToolCallResult resolved =
                ((ToolCallResult.ApprovalPending) result).resolvedFuture().join();

        assertThat(resolved.getClass().getSimpleName()).isEqualTo(expectedType);
        String message = switch (resolved) {
            case ToolCallResult.Success s -> s.content();
            case ToolCallResult.Failure f -> f.errorMessage();
            case ToolCallResult.Denied d -> d.reason();
            default -> throw new AssertionError("Unexpected type: " + resolved);
        };
        assertThat(message).startsWith(expectedMessagePrefix);
        verify(ledger).confirmedState("res-lost-cas", context);
        verify(ledger, never()).markStarted(any(), any(), any());
    }
}
