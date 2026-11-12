/* Nyravio — Open-Source AI Workspace. SPDX-License-Identifier: Apache-2.0 */
package ai.evacortex.nyravio.toolserver;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.llm.AuthStrategy;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class ToolServerAdminHardeningTest {
    private final ToolServerCatalogueService catalogue =
            mock(ToolServerCatalogueService.class);
    private final McpClientCache cache = mock(McpClientCache.class);
    private final AuditService audit = mock(AuditService.class);
    private final ToolServerAdminService service = new ToolServerAdminService(
            catalogue, cache, new ToolServerProperties(50,15,30,10,5), audit);

    private static ToolServerRequest request(String name, AuthStrategy strategy) {
        return new ToolServerRequest(name, ToolServerProtocol.STRUCTURED,
                "https://mcp.example.org/mcp", strategy, null, null,
                true, null, WriteActionDefault.REQUIRE_CONFIRMATION, List.of());
    }

    private static ToolServerConnection existing(
            String name, AuthStrategy strategy, String credential) {
        return new ToolServerConnection("server-id", name,
                ToolServerProtocol.STRUCTURED, "https://mcp.example.org/mcp",
                new ToolServerAuth(strategy, credential, null),
                true, null, WriteActionDefault.REQUIRE_CONFIRMATION,
                List.of(), Instant.now(), Instant.now(), "owner",
                HealthStatus.UNKNOWN, null);
    }

    @Test
    void sharedServerCannotImpersonatePersonalToolNamespace() {
        when(catalogue.getCatalogue()).thenReturn(List.of());
        assertThatThrownBy(() -> service.createServer(
                "test-tenant", "admin", request("personal::finance", AuthStrategy.NONE)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("reserved");
        verify(catalogue, never()).saveCatalogue(any(), any());
        assertThatThrownBy(() -> service.createServer(
                "test-tenant", "admin", request("personal", AuthStrategy.NONE)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("reserved");
    }

    @Test
    void duplicateNamesAreRejectedCaseInsensitively() {
        when(catalogue.getCatalogue()).thenReturn(List.of(
                existing("Finance", AuthStrategy.NONE, null)));
        assertThatThrownBy(() -> service.createServer(
                "test-tenant", "admin", request(" finance ", AuthStrategy.NONE)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("already exists");
    }

    @Test
    void switchingAuthenticationOffClearsSavedSecret() {
        when(catalogue.getCatalogue()).thenReturn(List.of(
                existing("finance", AuthStrategy.BEARER_TOKEN, "super-secret")));
        ToolServerConnection updated = service.updateServer(
                "test-tenant", "admin", "server-id",
                request("finance", AuthStrategy.NONE));
        assertThat(updated.auth().strategy()).isEqualTo(AuthStrategy.NONE);
        assertThat(updated.auth().credential()).isNull();
        verify(cache).evictAll("test-tenant");
    }

    @Test
    void emptyCredentialOnSameAuthModeDoesNotEraseSecret() {
        when(catalogue.getCatalogue()).thenReturn(List.of(
                existing("finance", AuthStrategy.BEARER_TOKEN, "super-secret")));
        ToolServerConnection updated = service.updateServer(
                "test-tenant", "admin", "server-id",
                request("finance", AuthStrategy.BEARER_TOKEN));
        assertThat(updated.auth().credential()).isEqualTo("super-secret");
    }
}
