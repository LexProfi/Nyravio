/* Nyravio — Open-Source AI Workspace. SPDX-License-Identifier: Apache-2.0 */
package ai.evacortex.nyravio.toolserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class ToolTrustDurableSessionTest {
    @Autowired JdbcTemplate jdbc;

    @Test
    void sessionsSurviveReplicaSwitchButNeverCrossTenantUserOrConnection() {
        String conversation = "trust-" + UUID.randomUUID();
        String tool = "personal::finance::delete";
        String fingerprint = "f".repeat(64);
        ToolTrustPreferenceRepository repo = mock(ToolTrustPreferenceRepository.class);
        PersonalToolServerConfigService config =
                mock(PersonalToolServerConfigService.class);
        when(config.isEnabled()).thenReturn(true);
        when(config.isTrustLevelsEnabled()).thenReturn(true);
        when(repo.findByTenantIdAndUserIdAndQualifiedToolName(
                any(), any(), any()))
                .thenReturn(Optional.of(new ToolTrustPreference(
                        "test-tenant", "alice", tool, TrustLevel.SESSION,
                        fingerprint)));

        ToolTrustService replicaA = new ToolTrustService(repo, config, jdbc);
        ToolTrustService replicaB = new ToolTrustService(repo, config, jdbc);
        assertThat(replicaB.getEffectiveTrust(
                "test-tenant", "alice", conversation, tool, fingerprint))
                .isEqualTo(TrustLevel.ASK);
        replicaA.grantSessionTrust(
                "test-tenant", "alice", conversation, tool, fingerprint);
        assertThat(replicaB.getEffectiveTrust(
                "test-tenant", "alice", conversation, tool, fingerprint))
                .isEqualTo(TrustLevel.ALWAYS);

        assertThat(replicaB.temporaryTools("test-tenant", "alice"))
                .extracting(ToolTrustService.TemporaryTool::name).containsOnlyOnce(tool);
        assertThat(replicaB.temporaryTools("test-tenant", "bob")).isEmpty();
        assertThat(replicaB.temporaryTools("unrelated-tenant", "alice")).isEmpty();
        assertThat(replicaB.getEffectiveTrust(
                "test-tenant", "bob", conversation, tool, fingerprint))
                .isEqualTo(TrustLevel.ASK);
        assertThat(replicaB.getEffectiveTrust(
                "unrelated-tenant", "alice", conversation, tool, fingerprint))
                .isEqualTo(TrustLevel.ASK);
        assertThat(replicaB.getEffectiveTrust(
                "test-tenant", "alice", conversation + "-new", tool, fingerprint))
                .isEqualTo(TrustLevel.ASK);
        assertThat(replicaB.getEffectiveTrust(
                "test-tenant", "alice", conversation, tool, "e".repeat(64)))
                .isEqualTo(TrustLevel.ASK);

        when(config.isBlanketApprovalRequired()).thenReturn(true);
        assertThat(replicaB.getEffectiveTrust("test-tenant", "alice", conversation, tool, fingerprint))
                .isEqualTo(TrustLevel.ASK);
        when(config.isBlanketApprovalRequired()).thenReturn(false);
        jdbc.update("UPDATE tool_trust_session_grants SET expires_at=CURRENT_TIMESTAMP WHERE conversation_id=?", conversation);
        assertThat(replicaB.temporaryTools("test-tenant", "alice")).isEmpty();
        assertThat(replicaB.getEffectiveTrust("test-tenant", "alice", conversation, tool, fingerprint))
                .isEqualTo(TrustLevel.ASK);
        replicaA.grantSessionTrust("test-tenant", "alice", conversation, tool, fingerprint);
        replicaA.revokeTrust("test-tenant", "alice", tool);
        assertThat(replicaB.getEffectiveTrust(
                "test-tenant", "alice", conversation, tool, fingerprint))
                .isEqualTo(TrustLevel.ASK);
    }

    @Test
    void repeatedSessionGrantIsIdempotentAndExpiresOnExplicitClear() {
        String conversation = "trust-" + UUID.randomUUID();
        String fingerprint = "b".repeat(64);
        ToolTrustService service = new ToolTrustService(
                mock(ToolTrustPreferenceRepository.class),
                mock(PersonalToolServerConfigService.class), jdbc);

        service.grantSessionTrust(
                "test-tenant", "alice", conversation,
                "personal::docs::write", fingerprint);
        service.grantSessionTrust(
                "test-tenant", "alice", conversation,
                "personal::docs::write", fingerprint);
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM tool_trust_session_grants "
                        + "WHERE tenant_id=? AND user_id=? AND conversation_id=?",
                Integer.class, "test-tenant", "alice", conversation);
        assertThat(count).isEqualTo(1);
        service.clearSession(conversation);
        Integer after = jdbc.queryForObject(
                "SELECT COUNT(*) FROM tool_trust_session_grants "
                        + "WHERE tenant_id=? AND user_id=? AND conversation_id=?",
                Integer.class, "test-tenant", "alice", conversation);
        assertThat(after).isZero();
    }
}
