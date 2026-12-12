/* Nyravio — Open-Source AI Workspace. SPDX-License-Identifier: Apache-2.0 */
package ai.evacortex.nyravio.toolserver;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import ai.evacortex.nyravio.admin.AdminConfigService;
import ai.evacortex.nyravio.llm.AuthStrategy;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantRepository;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;

class McpCredentialMigrationJobTest {
    private final TenantRepository tenants = mock(TenantRepository.class);
    private final PersonalToolServerRepository personal =
            mock(PersonalToolServerRepository.class);
    private final PersonalToolServerService personalService =
            mock(PersonalToolServerService.class);
    private final AdminConfigService config = mock(AdminConfigService.class);
    private final ToolServerCatalogueService catalogue =
            mock(ToolServerCatalogueService.class);

    private McpCredentialMigrationJob job(McpCredentialCipher cipher) {
        Tenant tenant = mock(Tenant.class);
        when(tenant.getId()).thenReturn("test-tenant");
        when(tenants.findAll()).thenReturn(List.of(tenant));
        return new McpCredentialMigrationJob(
                cipher, tenants, personal, personalService, config, catalogue);
    }

    @Test
    void plainLegacyCredentialsCannotBootWithoutConfiguredKey() {
        var legacy = new PersonalToolServer(
                "tenant", "alice", "legacy", ToolServerProtocol.STRUCTURED,
                "https://example.org/mcp", AuthStrategy.BEARER_TOKEN,
                "legacy-secret-in-plaintext", null, true, null);
        when(personal.findAll()).thenReturn(List.of(legacy));

        assertThatThrownBy(() -> job(new McpCredentialCipher(""))
                .migrateOnStartup())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("NYRAVIO_MCP_MASTER_KEYS");
        verify(personalService, never()).rotateStoredCredentials();
    }

    @Test
    void emptyDatabaseRemainsUsableWithoutOAuthOrEncryptionKey() {
        when(personal.findAll()).thenReturn(List.of());
        assertThatCode(() -> job(new McpCredentialCipher(""))
                .migrateOnStartup()).doesNotThrowAnyException();
    }

    @Test
    void configuredKeyTriggersMigrationAndFailsClosedOnCorruptData() {
        byte[] key = new byte[32];
        java.util.Arrays.fill(key, (byte) 7);
        McpCredentialCipher cipher = new McpCredentialCipher(
                "active=" + Base64.getEncoder().encodeToString(key));
        doThrow(new IllegalStateException("Corrupt credential")).when(personalService)
                .rotateStoredCredentials();

        assertThatThrownBy(() -> job(cipher).migrateOnStartup())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Corrupt credential");
    }
}
