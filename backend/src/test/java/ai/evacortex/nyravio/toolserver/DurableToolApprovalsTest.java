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
                .isInstanceOf(IllegalStateException.class);
        approvals.decide(id, "test-tenant", "alice", ApprovalDecision.APPROVED);
        assertThat(approvals.get(id).decision()).isEqualTo(ApprovalDecision.APPROVED);
        assertThatThrownBy(() -> approvals.decide(id,
                "test-tenant", "alice", ApprovalDecision.APPROVED))
                .isInstanceOf(IllegalArgumentException.class);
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
}
