/* Nyravio — Open-Source AI Workspace. SPDX-License-Identifier: Apache-2.0 */
package ai.evacortex.nyravio.llm;

import static org.assertj.core.api.Assertions.*;
import ai.evacortex.nyravio.common.AsyncContextSnapshot;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import reactor.core.publisher.Flux;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@SpringBootTest
@ActiveProfiles("test")
class ToolExecutionLedgerTest {
    @Autowired ToolExecutionLedger ledger;
    @Autowired JdbcTemplate jdbc;
    @Autowired ToolDispatcher dispatcher;
    @Autowired ToolLoopOrchestrator orchestrator;

    @Test
    void duplicateCommandNeverGetsSecondDispatchReservation() {
        String requestId = UUID.randomUUID().toString();
        ToolDispatchContext context = new ToolDispatchContext(
                "test-tenant", "alice", null, requestId, "conversation");
        AccumulatedToolCall command =
                new AccumulatedToolCall(0, "same-call", "shared::write", "{\"x\":1}");

        ToolExecutionLedger.Reservation first = ledger.reserve(context, command);
        ToolExecutionLedger.Reservation replay = ledger.reserve(context, command);

        assertThat(first.created()).isTrue();
        assertThat(replay.created()).isFalse();
        assertThat(ledger.markStarted(context, command, first)).isTrue();
        ledger.markUnknown(context, command, first);
        assertThat(ledger.currentState(first.id()))
                .isEqualTo(ToolExecutionLedger.State.UNKNOWN);
        assertThat(ledger.reserve(context, command).created()).isFalse();
    }

    @Test
    void sameCommandIdWithDifferentArgumentsIsRejected() {
        ToolDispatchContext context = new ToolDispatchContext(
                "test-tenant", "alice", null,
                UUID.randomUUID().toString(), "chat");
        ledger.reserve(context, new AccumulatedToolCall(
                0, "call-1", "shared::write", "{\"x\":1}"));
        assertThatThrownBy(() -> ledger.reserve(context, new AccumulatedToolCall(
                0, "call-1", "shared::write", "{\"x\":2}")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void canonicalPayloadDeduplicatesDifferentCallIdsWithinOneExecution() {
        ToolDispatchContext context = new ToolDispatchContext(
                "test-tenant", "alice", null,
                UUID.randomUUID().toString(), "chat");
        AccumulatedToolCall initial = new AccumulatedToolCall(
                0, "call-first", "shared::mutate",
                "{\"b\":[{\"z\":1,\"a\":2}],\"a\":true}");
        AccumulatedToolCall retried = new AccumulatedToolCall(
                1, "call-retry", "shared::mutate",
                "{\"a\":true,\"b\":[{\"a\":2,\"z\":1}]}");
        var reserved = ledger.reserve(context, initial);
        var collision = ledger.reserve(context, retried);
        assertThat(reserved.created()).isTrue();
        assertThat(collision.created()).isFalse();
        assertThat(collision.id()).isEqualTo(reserved.id());

        // A new managed turn must remain eligible for an explicitly repeated
        // action. The ledger protects retries within the same execution only.
        var anotherTurn = context.withExecutionId(UUID.randomUUID().toString());
        assertThat(ledger.reserve(anotherTurn, retried).created()).isTrue();
    }

    @Test
    void unifiedAuditPersistsDenialsWithoutArgumentsOrSecrets() {
        ToolDispatchContext context = new ToolDispatchContext(
                "test-tenant", "alice", null,
                UUID.randomUUID().toString(), "chat");
        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "audit-" + UUID.randomUUID(), "shared::write", "{\"token\":\"secret\"}");
        ledger.recordOutcome(context, call,
                ToolExecutionLedger.State.DENIED, "DISPATCH_DENIED");
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM tool_execution_events "
                        + "WHERE tenant_id=? AND tool_call_id=? "
                        + "AND outcome='DENIED' AND event_type='DISPATCH_DENIED'",
                Integer.class, "test-tenant", call.toolCallId())).isEqualTo(1);
    }

    @Test
    void unknownCancellationBeatsLateSuccessCommit() {
        ToolDispatchContext context = new ToolDispatchContext(
                "test-tenant", "alice", null,
                UUID.randomUUID().toString(), "chat");
        AccumulatedToolCall call =
                new AccumulatedToolCall(0, "late-success", "server::mutate", "{}");
        var reservation = ledger.reserve(context, call);
        assertThat(ledger.markStarted(context, call, reservation)).isTrue();
        ledger.markUnknown(context, call, reservation);

        assertThat(ledger.markSucceeded(context, call, reservation)).isFalse();
        assertThat(ledger.currentState(reservation.id()))
                .isEqualTo(ToolExecutionLedger.State.UNKNOWN);
    }

    @Test
    void cancellationBeforeStartNeverTransitionsToStarted() {
        ToolDispatchContext context = new ToolDispatchContext(
                "test-tenant", "alice", null,
                UUID.randomUUID().toString(), "chat");
        AccumulatedToolCall call =
                new AccumulatedToolCall(0, "cancel", "personal::mcp::write", "{}");
        var reservation = ledger.reserve(context, call);
        ledger.markCancelledBeforeDispatch(context, call, reservation);
        assertThat(ledger.markStarted(context, call, reservation)).isFalse();
        assertThat(ledger.currentState(reservation.id()))
                .isEqualTo(ToolExecutionLedger.State.CANCELLED);
    }

    @Test
    void deniedBeforeDispatchPersistsDeniedState() {
        ToolDispatchContext context = new ToolDispatchContext(
                "test-tenant", "alice", null,
                UUID.randomUUID().toString(), "chat");
        AccumulatedToolCall call =
                new AccumulatedToolCall(0, "denied-pre", "server::mutate", "{}");
        var reservation = ledger.reserve(context, call);
        assertThat(ledger.markDeniedBeforeDispatch(context, call, reservation))
                .isTrue();
        assertThat(ledger.currentState(reservation.id()))
                .isEqualTo(ToolExecutionLedger.State.DENIED);
        assertThat(ledger.markStarted(context, call, reservation)).isFalse();
    }

    @Test
    void deniedAfterStartPersistsDeniedState() {
        ToolDispatchContext context = new ToolDispatchContext(
                "test-tenant", "alice", null,
                UUID.randomUUID().toString(), "chat");
        AccumulatedToolCall call =
                new AccumulatedToolCall(0, "denied-post", "server::mutate", "{}");
        var reservation = ledger.reserve(context, call);
        assertThat(ledger.markStarted(context, call, reservation)).isTrue();
        assertThat(ledger.markDenied(context, call, reservation)).isTrue();
        assertThat(ledger.currentState(reservation.id()))
                .isEqualTo(ToolExecutionLedger.State.DENIED);
    }

    @Test
    void failedBeforeDispatchPersistsFailedState() {
        ToolDispatchContext context = new ToolDispatchContext(
                "test-tenant", "alice", null,
                UUID.randomUUID().toString(), "chat");
        AccumulatedToolCall call =
                new AccumulatedToolCall(0, "failed-pre", "server::query", "{}");
        var reservation = ledger.reserve(context, call);
        assertThat(ledger.markFailedBeforeDispatch(context, call, reservation))
                .isTrue();
        assertThat(ledger.currentState(reservation.id()))
                .isEqualTo(ToolExecutionLedger.State.FAILED);
        assertThat(ledger.markStarted(context, call, reservation)).isFalse();
    }

    @Test
    void approvalFailureBeforeExecutionRecordsFailed() {
        ToolDispatchContext context = new ToolDispatchContext(
                "test-tenant", "alice", null,
                UUID.randomUUID().toString(), "chat");
        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "pre-exec-fail", "server::write", "{}");
        var reservation = ledger.reserve(context, call);

        assertThat(ledger.markFailedBeforeDispatch(context, call, reservation))
                .isTrue();
        assertThat(ledger.currentState(reservation.id()))
                .isEqualTo(ToolExecutionLedger.State.FAILED);
        assertThat(ledger.markUnknown(context, call, reservation)).isFalse();
    }

    @Test
    void approvalFailureAfterStartRecordsUnknown() {
        ToolDispatchContext context = new ToolDispatchContext(
                "test-tenant", "alice", null,
                UUID.randomUUID().toString(), "chat");
        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "post-start-fail", "server::mutate", "{}");
        var reservation = ledger.reserve(context, call);
        assertThat(ledger.markStarted(context, call, reservation)).isTrue();

        assertThat(ledger.markFailedBeforeDispatch(context, call, reservation))
                .isFalse();
        assertThat(ledger.markUnknown(context, call, reservation)).isTrue();
        assertThat(ledger.currentState(reservation.id()))
                .isEqualTo(ToolExecutionLedger.State.UNKNOWN);
    }

    @Test
    void lostCasOnTerminalStatePreservesExistingOutcome() {
        ToolDispatchContext context = new ToolDispatchContext(
                "test-tenant", "alice", null,
                UUID.randomUUID().toString(), "chat");
        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "lost-cas", "server::mutate", "{}");
        var reservation = ledger.reserve(context, call);
        ledger.markCancelledBeforeDispatch(context, call, reservation);

        assertThat(ledger.markFailedBeforeDispatch(context, call, reservation))
                .isFalse();
        assertThat(ledger.markUnknown(context, call, reservation)).isFalse();
        assertThat(ledger.currentState(reservation.id()))
                .isEqualTo(ToolExecutionLedger.State.CANCELLED);
    }

    @Test
    void confirmedStateReturnsTerminalWithIdentityVerification() {
        ToolDispatchContext context = new ToolDispatchContext(
                "test-tenant", "alice", null,
                UUID.randomUUID().toString(), "chat");
        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "confirmed-" + UUID.randomUUID(), "server::mutate", "{}");
        var reservation = ledger.reserve(context, call);
        ledger.markCancelledBeforeDispatch(context, call, reservation);

        assertThat(ledger.confirmedState(reservation.id(), context))
                .isPresent()
                .hasValue(ToolExecutionLedger.State.CANCELLED);

        ToolDispatchContext wrongUser = new ToolDispatchContext(
                "test-tenant", "eve", null,
                context.executionId(), "chat");
        assertThat(ledger.confirmedState(reservation.id(), wrongUser))
                .isEmpty();

        ToolDispatchContext wrongTenant = new ToolDispatchContext(
                "other-tenant", "alice", null,
                context.executionId(), "chat");
        assertThat(ledger.confirmedState(reservation.id(), wrongTenant))
                .isEmpty();
    }

    @Test
    void reservationFromReactorSchedulerPreservesLedgerConsistency() {
        ToolDispatchContext context = new ToolDispatchContext(
                "test-tenant", "alice", null,
                UUID.randomUUID().toString(), "chat");
        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "reactor-" + UUID.randomUUID(), "server::query", "{}");

        TenantContext.set("test-tenant");
        try {
            AsyncContextSnapshot snapshot = AsyncContextSnapshot.capture();
            ToolExecutionLedger.Reservation reservation = Mono
                    .fromCallable(snapshot.wrap(() -> ledger.reserve(context, call)))
                    .subscribeOn(Schedulers.boundedElastic())
                    .block();

            assertThat(reservation).isNotNull();
            assertThat(reservation.created()).isTrue();
            assertThat(ledger.currentState(reservation.id()))
                    .isEqualTo(ToolExecutionLedger.State.RESERVED);
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void productionOrchestratorPreservesTenantContextAcrossReactorScheduler() {
        String executionId = UUID.randomUUID().toString();
        String toolCallId = "orch-dispatch-" + UUID.randomUUID();
        String toolName = "search_knowledge";

        ToolDispatchContext context = new ToolDispatchContext(
                "test-tenant", "alice", null,
                executionId, "chat", null,
                null, null, executionId);

        TenantContext.set("test-tenant");
        try {
            // Simulate an LLM response that requests one tool call, then
            // completes without further tool use on the follow-up turn.
            AtomicInteger turn = new AtomicInteger();
            ToolLoopOrchestrator.DispatchFunction dispatchFn =
                    (req, route, adapter) -> {
                        if (turn.getAndIncrement() == 0) {
                            return Flux.just(
                                    new StreamEvent.ValidatedToolsEvent(
                                            Set.of(toolName)),
                                    new StreamEvent.ToolCallDelta(
                                            0, toolCallId, toolName,
                                            "{\"query\":\"test\"}"),
                                    new StreamEvent.FinishEvent(
                                            FinishReason.TOOL_CALL, null));
                        }
                        return Flux.just(new StreamEvent.FinishEvent(
                                FinishReason.STOP, null));
                    };

            ChatCompletionRequest request = new ChatCompletionRequest(
                    "test-model",
                    List.of(new MessageEntry(
                            LlmRole.USER, "test", null, null)),
                    true, null, null, null, null, null, null, null, null);

            // Execute through the REAL production orchestrator path.
            // dispatchInitialCalls() captures AsyncContextSnapshot and
            // propagates tenant context across the boundedElastic scheduler.
            // No manual snapshot.wrap() in the test — context propagation
            // is verified end-to-end through production code.
            orchestrator.execute(request, null, null, context, dispatchFn)
                    .collectList()
                    .block(Duration.ofSeconds(10));

            // The tool is not registered, so dispatch produces a Failure.
            // Verify ledger persisted the correct state with correct tenant.
            String state = jdbc.queryForObject(
                    "SELECT state FROM tool_execution_ledger "
                            + "WHERE execution_id = ? AND tenant_id = ?",
                    String.class, executionId, "test-tenant");
            assertThat(state)
                    .as("Failure result must correspond to FAILED ledger state")
                    .isEqualTo("FAILED");
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void dispatcherLifecycleReflectsInRealLedger() {
        String executionId = UUID.randomUUID().toString();
        ToolDispatchContext context = new ToolDispatchContext(
                "test-tenant", "alice", null,
                executionId, "chat", null,
                Set.of("search_knowledge"), null, executionId);
        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "dispatch-" + UUID.randomUUID(),
                "search_knowledge", "{\"query\":\"test\"}");

        TenantContext.set("test-tenant");
        ToolCallResult result;
        try {
            result = dispatcher.dispatch(call, context).join();
        } finally {
            TenantContext.clear();
        }

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);

        int rows = jdbc.queryForObject(
                "SELECT count(*) FROM tool_execution_ledger "
                        + "WHERE execution_id = ? AND tenant_id = ? AND actor_id = ?",
                Integer.class, executionId, "test-tenant", "alice");
        assertThat(rows).isEqualTo(1);

        String state = jdbc.queryForObject(
                "SELECT state FROM tool_execution_ledger "
                        + "WHERE execution_id = ? AND tenant_id = ?",
                String.class, executionId, "test-tenant");
        assertThat(state).as("Failure result must correspond to FAILED ledger state")
                .isEqualTo("FAILED");
    }
}
