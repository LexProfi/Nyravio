/* Nyravio — Open-Source AI Workspace. SPDX-License-Identifier: Apache-2.0 */
package ai.evacortex.nyravio.toolserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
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
                config, servers, trust, audit);
        Map<String, Object> statistics = controller.stats(request).getBody();

        assertThat(statistics).containsEntry("totalServers", 3L)
                .containsEntry("totalTrustPreferences", 2L);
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
                config, servers, trust, mock(AuditService.class));
        assertThat(controller.stats(request).getStatusCode().value())
                .isEqualTo(403);
        verifyNoInteractions(servers, trust);
    }
}
