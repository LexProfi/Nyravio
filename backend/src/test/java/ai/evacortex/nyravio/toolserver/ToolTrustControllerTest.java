/*
 * Nyravio — Open-Source AI Workspace
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.toolserver;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import ai.evacortex.nyravio.identity.TokenClaims;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class ToolTrustControllerTest {
    private final ToolTrustService trust = mock(ToolTrustService.class);
    private final PersonalToolRegistry registry = mock(PersonalToolRegistry.class);
    private final ToolTrustController controller =
            new ToolTrustController(trust, registry);

    @Test
    void onlyPersonalServerChangesInvalidateTenantApprovalChoices() {
        var publisher = mock(ai.evacortex.nyravio.event.EventPublisher.class);
        var listener = new ToolPolicyEvents(publisher);
        listener.changed(new ai.evacortex.nyravio.admin.ConfigUpdatedEvent(this, "tenant", "background-tasks",
                ai.evacortex.nyravio.admin.ConfigUpdatedEvent.Action.UPDATED));
        verifyNoInteractions(publisher);
        listener.changed(new ai.evacortex.nyravio.admin.ConfigUpdatedEvent(this, "tenant", "personal-tool-servers",
                ai.evacortex.nyravio.admin.ConfigUpdatedEvent.Action.DELETED));
        verify(publisher).publish("tenant", "tools.policy_changed", java.util.Map.of(),
                ai.evacortex.nyravio.event.EventTarget.broadcast());
    }

    @Test
    void refreshesWhenTheFirstToolLeavesTheTemporaryList() {
        var now = java.time.Instant.now();
        when(trust.temporaryTools("test-tenant", "alice")).thenReturn(java.util.List.of(
                new ToolTrustService.TemporaryTool("one", now.plusSeconds(200)),
                new ToolTrustService.TemporaryTool("two", now.plusSeconds(60))));
        var policy = controller.policy(request());
        assertThat(policy.temporaryTools()).containsExactly("one", "two");
        assertThat(policy.refreshAfterMs()).isBetween(1L, 60000L);
    }

    private MockHttpServletRequest request() {
        TokenClaims claims = mock(TokenClaims.class);
        when(claims.subject()).thenReturn("alice");
        when(claims.tenantId()).thenReturn("test-tenant");
        var request = new MockHttpServletRequest();
        request.setAttribute("tokenClaims", claims);
        return request;
    }

    @Test
    void cannotPreauthorizeUndiscoveredLegacyServerOperation() {
        var request = request();
        when(registry.fingerprint("test-tenant", "alice", "docs"))
                .thenReturn(Optional.of("f".repeat(64)));
        when(registry.isDiscoveredTool("test-tenant", "alice", "docs", "hidden_delete"))
                .thenReturn(false);
        assertThatThrownBy(() -> controller.setTrust(
                "personal::docs::hidden_delete",
                new TrustLevelRequest(TrustLevel.ALWAYS), request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not present");
        verify(trust, never()).grantPersistentTrust(
                any(), any(), any(), any(), any());
    }

    @Test
    void authorizedDiscoveredToolCanReceiveFingerprintBoundTrust() {
        var request = request();
        when(registry.fingerprint("test-tenant", "alice", "docs"))
                .thenReturn(Optional.of("f".repeat(64)));
        when(registry.isDiscoveredTool("test-tenant", "alice", "docs", "search"))
                .thenReturn(true);
        controller.setTrust("personal::docs::search",
                new TrustLevelRequest(TrustLevel.ALWAYS), request);
        verify(trust).grantPersistentTrust(
                "test-tenant", "alice", "personal::docs::search",
                TrustLevel.ALWAYS, "f".repeat(64));
    }
}
