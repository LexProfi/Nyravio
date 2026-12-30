/* Nyravio — Open-Source AI Workspace. SPDX-License-Identifier: Apache-2.0 */
package ai.evacortex.nyravio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantRepository;
import ai.evacortex.nyravio.toolserver.ApprovalDecision;
import ai.evacortex.nyravio.toolserver.ApprovalRequest;
import ai.evacortex.nyravio.toolserver.DurableToolApprovals;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class ToolApprovalPostgresTest extends PostgresIntegrationTestBase {
    @Autowired DurableToolApprovals approvals;
    @Autowired TenantRepository tenants;
    @Autowired JdbcTemplate jdbc;

    @Test
    void oneTerminalDecisionAcrossTabsAndStop() throws Exception {
        String tenant = UUID.randomUUID().toString();
        tenants.save(new Tenant(tenant, "Approval test"));
        TenantContext.set(tenant);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            String id = create(tenant, Instant.now().plusSeconds(60));
            String other = create(tenant, Instant.now().plusSeconds(60));
            var barrier = new CyclicBarrier(4);
            var results = List.of("APPROVED", "REJECTED", "CANCELLED", "STOP").stream()
                    .map(action -> pool.submit(() -> {
                        TenantContext.set(tenant);
                        try {
                            barrier.await(5, TimeUnit.SECONDS);
                            if ("STOP".equals(action)) approvals.cancel(id);
                            else approvals.decide(id, tenant, "owner", ApprovalDecision.valueOf(action));
                        } catch (IllegalArgumentException resolved) {
                            assertThat(resolved.getMessage()).contains("resolved");
                        } finally {
                            TenantContext.clear();
                        }
                        return action;
                    })).toList();
            for (var result : results) result.get(10, TimeUnit.SECONDS);
            assertThat(jdbc.queryForList("SELECT state FROM tool_approval_events "
                    + "WHERE approval_id=? AND state<>'PENDING'", String.class, id))
                    .containsExactly(approvals.get(id).state());
            assertThat(approvals.get(other).state()).isEqualTo("PENDING");
            approvals.cancel(other);
            String expired = create(tenant, Instant.now().minusSeconds(1));
            assertThatThrownBy(() -> approvals.decide(expired, tenant, "owner", ApprovalDecision.APPROVED))
                    .isInstanceOf(IllegalArgumentException.class);
            approvals.expire();
            assertThat(approvals.get(expired).state()).isEqualTo("EXPIRED");
        } finally {
            TenantContext.clear();
        }
    }

    private String create(String tenant, Instant deadline) {
        String id = UUID.randomUUID().toString();
        approvals.create(id, new ApprovalRequest(id, "chat", tenant, "owner",
                "shared::write", null, "{}", "server", false), deadline);
        return id;
    }
}
