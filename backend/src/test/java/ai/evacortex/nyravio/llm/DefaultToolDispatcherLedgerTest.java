/*
 * Nyravio — Open-Source AI Workspace
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.llm;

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
import ai.evacortex.nyravio.tool.BuiltInToolRegistry;
import ai.evacortex.nyravio.toolserver.ExternalToolRegistry;
import ai.evacortex.nyravio.toolserver.McpClient;
import ai.evacortex.nyravio.toolserver.McpJsonRpc;
import ai.evacortex.nyravio.toolserver.PersonalToolRegistry;
import ai.evacortex.nyravio.toolserver.PersonalToolServerConfigService;
import ai.evacortex.nyravio.toolserver.SharedToolPolicy;
import ai.evacortex.nyravio.toolserver.ToolApprovalService;
import ai.evacortex.nyravio.toolserver.ToolTrustService;
import ai.evacortex.nyravio.toolserver.ApprovalDecision;
import ai.evacortex.nyravio.toolserver.ApprovalRequest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class DefaultToolDispatcherLedgerTest {

    @Test
    void completedRemoteMutationWithOversizedResultStillAcknowledgesSuccess() {
        var registry = new BuiltInToolRegistry(List.of());
        var external = mock(ExternalToolRegistry.class);
        var personal = mock(PersonalToolRegistry.class);
        var trust = mock(ToolTrustService.class);
        var approvals = mock(ToolApprovalService.class);
        var config = mock(PersonalToolServerConfigService.class);
        var audit = mock(AuditService.class);
        var policy = mock(SharedToolPolicy.class);
        var ledger = mock(ToolExecutionLedger.class);
        var client = mock(McpClient.class);

        var control = new ExecutionControl(
                Instant.now().plusSeconds(30), 2, 1, 4);
        var call = new AccumulatedToolCall(
                0, "call-1", "server::mutate", "{}");
        var context = new ToolDispatchContext(
                "test-tenant", "alice", null, "correlation-1", "conversation-1",
                null, Set.of(call.name()), control);
        var reservation = new ToolExecutionLedger.Reservation(
                "reservation-1", true, ToolExecutionLedger.State.RESERVED);

        when(policy.decide("test-tenant", "alice", "server"))
                .thenReturn(SharedToolPolicy.Decision.ALLOW);
        when(external.resolveClient("test-tenant", "alice", "server"))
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
                        new McpJsonRpc.ToolCallResult(
                                List.of(new McpJsonRpc.ToolCallContent(
                                        "text", "remote operation completed")),
                                false)));

        var dispatcher = new DefaultToolDispatcher(
                registry, external, personal, trust, approvals, config,
                audit, new ObjectMapper(), policy, ledger);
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
                registry, mock(ExternalToolRegistry.class),
                mock(PersonalToolRegistry.class), mock(ToolTrustService.class),
                mock(ToolApprovalService.class),
                mock(PersonalToolServerConfigService.class),
                mock(AuditService.class), new ObjectMapper(),
                mock(SharedToolPolicy.class), ledger);

        ToolCallResult result = dispatcher.dispatch(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .startsWith("UNKNOWN:");
        verify(ledger).markSucceeded(context, call, reservation);
    }

    @Test
    void completedRemoteCommandWithDatabaseAckFailureReturnsUnknown() {
        var registry = new BuiltInToolRegistry(List.of());
        var external = mock(ExternalToolRegistry.class);
        var ledger = mock(ToolExecutionLedger.class);
        var client = mock(McpClient.class);
        var policy = mock(SharedToolPolicy.class);
        var call = new AccumulatedToolCall(
                0, "call-db-failure", "server::mutate", "{}");
        var context = new ToolDispatchContext(
                "test-tenant", "alice", null, "correlation-db", "conversation",
                null, Set.of(call.name()), null);
        var reservation = new ToolExecutionLedger.Reservation(
                "reservation-db", true, ToolExecutionLedger.State.RESERVED);

        when(policy.decide("test-tenant", "alice", "server"))
                .thenReturn(SharedToolPolicy.Decision.ALLOW);
        when(external.resolveClient("test-tenant", "alice", "server"))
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
                        new McpJsonRpc.ToolCallResult(
                                List.of(new McpJsonRpc.ToolCallContent("text", "done")),
                                false)));

        var dispatcher = new DefaultToolDispatcher(
                registry, external, mock(PersonalToolRegistry.class),
                mock(ToolTrustService.class), mock(ToolApprovalService.class),
                mock(PersonalToolServerConfigService.class),
                mock(AuditService.class), new ObjectMapper(), policy, ledger);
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
                mock(ExternalToolRegistry.class),
                mock(PersonalToolRegistry.class),
                mock(ToolTrustService.class),
                mock(ToolApprovalService.class),
                mock(PersonalToolServerConfigService.class),
                mock(AuditService.class), new ObjectMapper(),
                mock(SharedToolPolicy.class), ledger);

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
                mock(ExternalToolRegistry.class),
                mock(PersonalToolRegistry.class),
                mock(ToolTrustService.class),
                mock(ToolApprovalService.class),
                mock(PersonalToolServerConfigService.class),
                mock(AuditService.class), new ObjectMapper(),
                mock(SharedToolPolicy.class), ledger);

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
                mock(ExternalToolRegistry.class),
                mock(PersonalToolRegistry.class),
                mock(ToolTrustService.class),
                mock(ToolApprovalService.class),
                mock(PersonalToolServerConfigService.class),
                mock(AuditService.class), new ObjectMapper(),
                mock(SharedToolPolicy.class), ledger);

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
                mock(ExternalToolRegistry.class),
                mock(PersonalToolRegistry.class),
                mock(ToolTrustService.class),
                mock(ToolApprovalService.class),
                mock(PersonalToolServerConfigService.class),
                mock(AuditService.class), new ObjectMapper(),
                mock(SharedToolPolicy.class), ledger);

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
                mock(ExternalToolRegistry.class),
                mock(PersonalToolRegistry.class),
                mock(ToolTrustService.class),
                mock(ToolApprovalService.class),
                mock(PersonalToolServerConfigService.class),
                mock(AuditService.class), new ObjectMapper(),
                mock(SharedToolPolicy.class), ledger);

        ToolCallResult result = dispatcher.dispatch(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Denied.class);
        assertThat(((ToolCallResult.Denied) result).reason())
                .contains("not authorized");
        verify(ledger).markDeniedBeforeDispatch(context, call, reservation);
    }

    @Test
    void approvalFutureExceptionClosesReservation() {
        var ledger = mock(ToolExecutionLedger.class);
        var policy = mock(SharedToolPolicy.class);
        var approvals = mock(ToolApprovalService.class);
        var call = new AccumulatedToolCall(0, "exc-call", "server::write", "{}");
        var context = new ToolDispatchContext(
                "tenant", "alice", null, "corr-exc", "conversation",
                null, Set.of(call.name()), null);
        var reservation = new ToolExecutionLedger.Reservation(
                "res-exc", true, ToolExecutionLedger.State.RESERVED);

        when(ledger.reserve(context, call)).thenReturn(reservation);
        when(policy.decide("tenant", "alice", "server"))
                .thenReturn(SharedToolPolicy.Decision.REQUIRE_APPROVAL);
        when(policy.fingerprint("tenant", "alice", "server"))
                .thenReturn(Optional.of("fp-1"));
        CompletableFuture<ApprovalDecision> failingFuture =
                CompletableFuture.failedFuture(
                        new RuntimeException("approval service crashed"));
        when(approvals.requestApproval(any()))
                .thenReturn(new ToolApprovalService.PendingApprovalHandle(
                        "approval-1", failingFuture));

        var dispatcher = new DefaultToolDispatcher(
                new BuiltInToolRegistry(List.of()),
                mock(ExternalToolRegistry.class),
                mock(PersonalToolRegistry.class),
                mock(ToolTrustService.class), approvals,
                mock(PersonalToolServerConfigService.class),
                mock(AuditService.class), new ObjectMapper(),
                policy, ledger);

        ToolCallResult result = dispatcher.dispatch(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.ApprovalPending.class);
        ToolCallResult.ApprovalPending pending = (ToolCallResult.ApprovalPending) result;
        ToolCallResult resolved = pending.resolvedFuture().join();

        assertThat(resolved).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) resolved).errorMessage())
                .startsWith("UNKNOWN:");
        verify(ledger, never()).markStarted(any(), any(), any());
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
                registry, mock(ExternalToolRegistry.class),
                mock(PersonalToolRegistry.class), mock(ToolTrustService.class),
                mock(ToolApprovalService.class),
                mock(PersonalToolServerConfigService.class),
                mock(AuditService.class), new ObjectMapper(),
                mock(SharedToolPolicy.class), ledger);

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
}
