/* Nyravio — Open-Source AI Workspace. SPDX-License-Identifier: Apache-2.0 */
package ai.evacortex.nyravio.toolserver;

import static org.assertj.core.api.Assertions.*;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class DurableToolApprovalsTest {
    @Autowired DurableToolApprovals approvals;

    @Test
    void decisionIsSingleUseAndTenantBound() {
        String id = UUID.randomUUID().toString();
        ApprovalRequest request = new ApprovalRequest(
                id, "chat", "test-tenant", "alice", "shared::write",
                null, "{}", "server", false);
        approvals.create(id, request, Instant.now().plusSeconds(120));

        assertThatThrownBy(() -> approvals.decide(id,
                "other-tenant", "alice", ApprovalDecision.APPROVED))
                .isInstanceOf(ai.evacortex.nyravio.error.EntityNotFoundException.class);
        approvals.decide(id, "test-tenant", "alice", ApprovalDecision.APPROVED);
        assertThat(approvals.get(id).decision()).isEqualTo(ApprovalDecision.APPROVED);
        assertThatThrownBy(() -> approvals.decide(id,
                "test-tenant", "alice", ApprovalDecision.APPROVED))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void approvalCanBeDecidedBySecondReplicaWithoutASecondExecution() {
        ToolTrustService trust = org.mockito.Mockito.mock(ToolTrustService.class);
        ToolApprovalService replicaA = new ToolApprovalService(trust, approvals, null);
        ToolApprovalService replicaB = new ToolApprovalService(trust, approvals, null);
        var handle = replicaA.requestApproval(new ApprovalRequest(
                null, "chat-replica", "test-tenant", "alice",
                "shared::write", "External change", "{}", "shared", false));
        replicaB.submitDecision(handle.approvalId(),
                new ApprovalDecisionRequest(ApprovalDecision.APPROVED, null),
                "alice", "test-tenant");
        replicaA.synchronizeDecisions();
        assertThat(handle.future()).isCompletedWithValue(ApprovalDecision.APPROVED);
        assertThatThrownBy(() -> replicaB.submitDecision(handle.approvalId(),
                new ApprovalDecisionRequest(ApprovalDecision.APPROVED, null),
                "alice", "test-tenant"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void cancellationWinsAgainstLateApprovalFromAnotherReplica() {
        ToolTrustService trust = org.mockito.Mockito.mock(ToolTrustService.class);
        ToolApprovalService replicaA = new ToolApprovalService(trust, approvals, null);
        ToolApprovalService replicaB = new ToolApprovalService(trust, approvals, null);
        var handle = replicaA.requestApproval(new ApprovalRequest(
                null, "chat-cancelled", "test-tenant", "alice",
                "shared::delete", "External change", "{}", "shared", false));
        replicaA.cancelApproval(handle.approvalId());
        assertThat(handle.future()).isCompletedWithValue(ApprovalDecision.CANCELLED);
        assertThatThrownBy(() -> replicaB.submitDecision(handle.approvalId(),
                new ApprovalDecisionRequest(ApprovalDecision.APPROVED, null),
                "alice", "test-tenant"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void approvalForReplacedSharedServerIsRejectedAcrossReplicas() {
        String id = UUID.randomUUID().toString();
        ApprovalRequest request = new ApprovalRequest(
                null, "chat-shared", "test-tenant", "alice",
                "accounting::delete", null, "{}", "accounting",
                false, "a".repeat(64));
        var trust = org.mockito.Mockito.mock(ToolTrustService.class);
        var sharedPolicy = org.mockito.Mockito.mock(SharedToolPolicy.class);
        org.mockito.Mockito.when(sharedPolicy.fingerprint(
                "test-tenant", "alice", "accounting"))
                .thenReturn(java.util.Optional.of("b".repeat(64)));
        var replica = new ToolApprovalService(trust, approvals, null, sharedPolicy);
        var pending = replica.requestApproval(request);
        assertThatThrownBy(() -> replica.submitDecision(pending.approvalId(),
                new ApprovalDecisionRequest(ApprovalDecision.APPROVED, null),
                "alice", "test-tenant"))
                .isInstanceOf(ai.evacortex.nyravio.error.ConflictException.class)
                .hasMessageContaining("connection changed");
        assertThat(approvals.get(pending.approvalId()).state())
                .isEqualTo("CANCELLED");
    }

    @Test
    void nullTenantCannotBypassTenantBoundary() {
        String id = UUID.randomUUID().toString();
        ApprovalRequest request = new ApprovalRequest(
                id, "chat-null", "test-tenant", "alice", "shared::exec",
                null, "{}", "server", false);
        approvals.create(id, request, Instant.now().plusSeconds(120));
        assertThatThrownBy(() -> approvals.decide(id,
                null, "alice", ApprovalDecision.APPROVED))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void cancelledOrExpiredApprovalCannotBeReapproved() {
        String cancelled = UUID.randomUUID().toString();
        ApprovalRequest request = new ApprovalRequest(cancelled, "chat2",
                "test-tenant", "alice", "personal::write",
                null, "{}", "server", true);
        approvals.create(cancelled, request, Instant.now().plusSeconds(120));
        approvals.cancel(cancelled);
        assertThat(approvals.get(cancelled).decision())
                .isEqualTo(ApprovalDecision.CANCELLED);
        assertThatThrownBy(() -> approvals.decide(cancelled,
                "test-tenant", "alice", ApprovalDecision.APPROVED))
                .isInstanceOf(IllegalArgumentException.class);

        String expired = UUID.randomUUID().toString();
        approvals.create(expired, request, Instant.now().minusSeconds(1));
        approvals.expire();
        assertThat(approvals.get(expired).state()).isEqualTo("EXPIRED");
    }

    @Test
    void sequenceCancellationIsOwnedAndRepeatable() {
        String id = UUID.randomUUID().toString();
        approvals.create(id, new ApprovalRequest(id, "chat", "test-tenant", "alice",
                "shared::write", null, "{}", "server", false), Instant.now().plusSeconds(60));
        assertThatThrownBy(() -> approvals.decide(id, "test-tenant", "bob", ApprovalDecision.CANCELLED))
                .isInstanceOf(ai.evacortex.nyravio.error.EntityNotFoundException.class);
        assertThatThrownBy(() -> approvals.decide("missing", "test-tenant", "bob", ApprovalDecision.CANCELLED))
                .isInstanceOf(ai.evacortex.nyravio.error.EntityNotFoundException.class);
        for (int i = 0; i < 2; i++) {
            approvals.decide(id, "test-tenant", "alice", ApprovalDecision.CANCELLED);
            assertThat(approvals.get(id).decision()).isEqualTo(ApprovalDecision.CANCELLED);
        }
        assertThatThrownBy(() -> approvals.decide(id, "test-tenant", "alice", ApprovalDecision.APPROVED))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
