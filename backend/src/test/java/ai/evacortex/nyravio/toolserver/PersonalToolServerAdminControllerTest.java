/* Nyravio — Open-Source AI Workspace. SPDX-License-Identifier: Apache-2.0 */
package ai.evacortex.nyravio.toolserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.server.ResponseStatusException;
import org.junit.jupiter.api.Test;

class PersonalToolServerAdminControllerTest {

    @Test
    void statisticsIncludeOnlyAuthenticatedAdminsTenant() {
        var config = mock(PersonalToolServerConfigService.class);
        var servers = mock(PersonalToolServerRepository.class);
        var trust = mock(ToolTrustPreferenceRepository.class);
        var audit = mock(AuditService.class);
        var request = mock(HttpServletRequest.class);
        when(request.getAttribute("tokenClaims")).thenReturn(
                new TokenClaims("admin", "tenant-A", Role.ADMIN,
                        null, null, null));
        when(config.isAdminAuditVisible()).thenReturn(true);
        when(servers.countByTenantId("tenant-A")).thenReturn(3L);
        when(trust.countByTenantId("tenant-A")).thenReturn(2L);
        // A global count would include records owned by other tenants.
        when(servers.count()).thenReturn(999L);

        var controller = new PersonalToolServerAdminController(
                new PersonalToolServerAdminService(config, servers, trust, audit));
        var statistics = controller.stats(request).getBody();

        assertThat(statistics).isEqualTo(new PersonalToolServerAdminService.Statistics(3L, 2L));
        verify(servers).countByTenantId("tenant-A");
        verify(servers, never()).count();
        verify(trust).countByTenantId("tenant-A");
    }

    @Test
    void complianceStatsDisabledByPolicyCannotReadAnyTenantCounts() {
        var config = mock(PersonalToolServerConfigService.class);
        var servers = mock(PersonalToolServerRepository.class);
        var trust = mock(ToolTrustPreferenceRepository.class);
        var request = mock(HttpServletRequest.class);
        when(request.getAttribute("tokenClaims")).thenReturn(
                new TokenClaims("admin", "tenant-A", Role.ADMIN,
                        null, null, null));
        when(config.isAdminAuditVisible()).thenReturn(false);

        var controller = new PersonalToolServerAdminController(
                new PersonalToolServerAdminService(config, servers, trust, mock(AuditService.class)));
        assertThat(controller.stats(request).getStatusCode().value())
                .isEqualTo(403);
        verifyNoInteractions(servers, trust);
    }

    @Test
    void complianceViewRequiresAdminAndSeparatePolicyBeforeReadingAndAuditing() {
        var config = mock(PersonalToolServerConfigService.class);
        var servers = mock(PersonalToolServerRepository.class);
        var trust = mock(ToolTrustPreferenceRepository.class);
        var audit = mock(AuditService.class);
        var request = mock(HttpServletRequest.class);
        var controller = new PersonalToolServerAdminController(
                new PersonalToolServerAdminService(config, servers, trust, audit));
        when(request.getAttribute("tokenClaims")).thenReturn(
                new TokenClaims("user", "tenant", Role.USER, null, null, null),
                new TokenClaims("admin", "tenant", Role.ADMIN, null, null, null));

        assertThatThrownBy(() -> controller.userServers("target", request))
                .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(config);
        assertThat(controller.userServers("target", request).getStatusCode().value()).isEqualTo(403);
        verifyNoInteractions(servers, trust, audit);

        when(config.isComplianceVisible()).thenReturn(true);
        var server = mock(PersonalToolServer.class);
        when(server.getAuthCredential()).thenReturn("sensitive");
        when(servers.findByTenantIdAndUserIdOrderByCreatedAtAsc("tenant", "target", PageRequest.of(0, 200)))
                .thenReturn(List.of(server));
        assertThat(controller.userServers("target", request).getBody()).singleElement()
                .satisfies(view -> assertThat(view.authCredentialRedacted()).isEqualTo("***"));
        verify(audit).record(argThat(entry -> entry.getTenantId().equals("tenant")
                && entry.getActorId().equals("admin") && entry.getResourceId().equals("target")));
    }
}
