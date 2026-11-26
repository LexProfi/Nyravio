/* Nyravio — Open-Source AI Workspace. SPDX-License-Identifier: Apache-2.0 */
package ai.evacortex.nyravio.toolserver;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.common.AdvisoryLockService;
import ai.evacortex.nyravio.llm.AuthStrategy;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class PersonalToolServerCredentialLifecycleTest {
    @Autowired PersonalToolServerRepository repository;

    private PersonalToolServerService service() {
        PersonalToolServerConfigService settings = mock(PersonalToolServerConfigService.class);
        when(settings.getMaxServersPerUser()).thenReturn(10);
        return new PersonalToolServerService(
                repository, mock(McpClientCache.class),
                new ToolServerProperties(50, 15, 30, 10, 5, true),
                mock(AuditService.class), mock(AdvisoryLockService.class), settings,
                mock(ToolTrustService.class), null, mock(McpOAuthService.class), null);
    }

    @Test
    void noneStrategyCannotPersistCredentialSuppliedByCaller() {
        PersonalToolServer created = service().createServer(
                "test-tenant", "alice", new PersonalToolServerRequest(
                        "Without Auth " + java.util.UUID.randomUUID(),
                        ToolServerProtocol.STRUCTURED,
                        "https://tools.example.org/mcp", AuthStrategy.NONE,
                        "this-must-not-be-stored", null, false, null));
        try {
            assertThat(repository.findById(created.getId()).orElseThrow()
                    .getAuthCredential()).isNull();
        } finally {
            repository.deleteById(created.getId());
        }
    }

    @Test
    void switchingFromBearerToCustomWithoutNewSecretClearsBearer() {
        PersonalToolServer old = repository.save(new PersonalToolServer(
                "test-tenant", "alice",
                "Auth Switch " + java.util.UUID.randomUUID(),
                ToolServerProtocol.STRUCTURED,
                "https://tools.example.org/mcp", AuthStrategy.BEARER_TOKEN,
                "old-bearer-token", null, true, null));
        try {
            service().updateServer(
                    "test-tenant", "alice", old.getId(),
                    new PersonalToolServerRequest(
                            old.getDisplayName(), ToolServerProtocol.STRUCTURED,
                            "https://tools.example.org/mcp",
                            AuthStrategy.CUSTOM_HEADER, null,
                            "X-Api-Key", true, null));
            PersonalToolServer changed =
                    repository.findById(old.getId()).orElseThrow();
            assertThat(changed.getAuthStrategy())
                    .isEqualTo(AuthStrategy.CUSTOM_HEADER);
            assertThat(changed.getAuthCredential()).isNull();
        } finally {
            repository.deleteById(old.getId());
        }
    }
}
