/* Nyravio — Open-Source AI Workspace. SPDX-License-Identifier: Apache-2.0 */
package ai.evacortex.nyravio.llm;

import static org.assertj.core.api.Assertions.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class ToolExecutionLedgerTest {
    @Autowired ToolExecutionLedger ledger;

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
                .isInstanceOf(SecurityException.class);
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
}
