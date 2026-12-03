/* Nyravio — Open-Source AI Workspace. SPDX-License-Identifier: Apache-2.0 */
package ai.evacortex.nyravio.toolserver;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import ai.evacortex.nyravio.llm.AuthStrategy;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@ActiveProfiles("test")
class McpOAuthServiceTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired PlatformTransactionManager transactions;
    @Autowired PersonalToolServerRepository repository;
    private HttpServer server;
    private String savedConnectionId;

    @AfterEach
    void cleanup() {
        if (server != null) server.stop(0);
        if (savedConnectionId != null) {
            jdbc.update("DELETE FROM mcp_oauth_states WHERE connection_id=?",
                    savedConnectionId);
            jdbc.update("DELETE FROM mcp_oauth_tokens WHERE connection_id=?",
                    savedConnectionId);
            repository.deleteById(savedConnectionId);
        }
    }

    @Test
    void pkceDiscoveryAndCallbackBindTokensToExactResource() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String origin = "http://127.0.0.1:" + server.getAddress().getPort();
        String resource = origin + "/mcp";
        AtomicReference<String> tokenRequest = new AtomicReference<>();
        AtomicBoolean omitMetadataResource = new AtomicBoolean();
        AtomicBoolean invalidMetadataScopes = new AtomicBoolean();
        AtomicReference<Runnable> onResourceDiscovery =
                new AtomicReference<>(() -> {});
        AtomicReference<Runnable> onTokenExchange =
                new AtomicReference<>(() -> {});
        server.createContext("/.well-known/oauth-protected-resource/mcp",
                exchange -> {
                    onResourceDiscovery.get().run();
                    String resourceField = omitMetadataResource.get()
                            ? "" : "\"resource\":\"" + resource + "\",";
                    String scopesField = invalidMetadataScopes.get()
                            ? "\"scopes_supported\":[\"invalid scope\"]"
                            : "\"scopes_supported\":[\"tools:read\",\"tools:write\"]";
                    respond(exchange, 200,
                            "{" + resourceField + "\"authorization_servers\":[\""
                                    + origin + "/issuer\"],"
                                    + scopesField + "}");
                });
        server.createContext("/.well-known/oauth-authorization-server/issuer",
                exchange -> respond(exchange, 200,
                        "{\"issuer\":\"" + origin + "/issuer\","
                        + "\"code_challenge_methods_supported\":[\"S256\"],"
                        + "\"authorization_endpoint\":\"" + origin + "/auth\","
                        + "\"token_endpoint\":\"" + origin + "/token\"}"));
        server.createContext("/token", exchange -> {
            onTokenExchange.get().run();
            // RFC 6749 §4.1.3: token endpoint MUST accept
            // application/x-www-form-urlencoded. Reject any other Content-Type
            // to verify the transport sends the correct encoding.
            String ct = exchange.getRequestHeaders().getFirst("Content-Type");
            if (ct == null || !ct.contains("application/x-www-form-urlencoded")) {
                respond(exchange, 415,
                        "{\"error\":\"unsupported_media_type\"}");
                return;
            }
            tokenRequest.set(new String(exchange.getRequestBody().readAllBytes(),
                    StandardCharsets.UTF_8));
            respond(exchange, 200, "{\"access_token\":\"access-123\","
                    + "\"refresh_token\":\"refresh-456\","
                    + "\"expires_in\":3600,\"token_type\":\"Bearer\"}");
        });
        server.start();

        PersonalToolServer connection = repository.save(new PersonalToolServer(
                "test-tenant", "alice", "OAuth MCP", ToolServerProtocol.STRUCTURED,
                resource, AuthStrategy.MCP_OAUTH, null, null, true, null));
        savedConnectionId = connection.getId();

        byte[] key = new byte[32];
        java.util.Arrays.fill(key, (byte) 37);
        McpCredentialCipher cipher = new McpCredentialCipher(
                "test=" + Base64.getEncoder().encodeToString(key));
        McpOAuthService oauth = new McpOAuthService(
                repository, cipher, new ToolServerProperties(
                        50, 15, 30, 10, 5, true), mapper, jdbc, transactions,
                "test-client", "http://127.0.0.1:8888/callback");

        var response = oauth.begin("test-tenant", "alice", connection.getId());
        assertThat(response.issuer()).isEqualTo(origin + "/issuer");
        assertThat(response.authorizationUrl()).contains("code_challenge_method=S256",
                "resource=", "state=", "scope=tools%3Aread+tools%3Awrite");
        String state = java.util.Arrays.stream(
                        URI.create(response.authorizationUrl()).getRawQuery().split("&"))
                .filter(part -> part.startsWith("state="))
                .map(part -> part.substring(6))
                .findFirst().orElseThrow();

        oauth.finish("authorization-code", state, origin + "/issuer");
        assertThat(oauth.accessToken("test-tenant", "alice",
                connection.getId(), resource)).isEqualTo("access-123");
        assertThat(tokenRequest.get()).contains("code_verifier=", "resource=");
        assertThatThrownBy(() -> oauth.accessToken("test-tenant", "alice",
                connection.getId(), origin + "/another-mcp"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() ->
                oauth.finish("authorization-code", state, origin + "/issuer"))
                .isInstanceOf(IllegalArgumentException.class);

        // Another replica can acquire the refresh lease after the original
        // lease expires. The original token response must NOT overwrite it.
        jdbc.update("UPDATE mcp_oauth_tokens SET expires_at=? "
                        + "WHERE connection_id=?",
                java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(2)),
                connection.getId());
        onTokenExchange.set(() -> jdbc.update(
                "UPDATE mcp_oauth_tokens SET refresh_locked_until=? "
                        + "WHERE connection_id=?",
                java.sql.Timestamp.from(java.time.Instant.now().plusSeconds(50)),
                connection.getId()));
        assertThatThrownBy(() -> oauth.accessToken(
                "test-tenant", "alice", connection.getId(), resource))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("refresh lease expired");
        java.sql.Timestamp retained = jdbc.queryForObject(
                "SELECT refresh_locked_until FROM mcp_oauth_tokens "
                        + "WHERE connection_id=?",
                java.sql.Timestamp.class, connection.getId());
        assertThat(retained).isNotNull();

        oauth.revoke("test-tenant", "alice", connection.getId());
        assertThatThrownBy(() -> oauth.accessToken(
                "test-tenant", "alice", connection.getId(), resource))
                .isInstanceOf(IllegalStateException.class);

        // RFC 9728 requires the protected resource identifier in metadata.
        omitMetadataResource.set(true);
        assertThatThrownBy(() -> oauth.begin(
                "test-tenant", "alice", connection.getId()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("resource audience mismatch");
        omitMetadataResource.set(false);

        // A rejected scope list must not leave a valid PKCE state behind.
        Integer beforeInvalidScopes = jdbc.queryForObject(
                "SELECT count(*) FROM mcp_oauth_states WHERE connection_id=?",
                Integer.class, connection.getId());
        invalidMetadataScopes.set(true);
        assertThatThrownBy(() -> oauth.begin(
                "test-tenant", "alice", connection.getId()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Invalid MCP OAuth scope token");
        invalidMetadataScopes.set(false);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM mcp_oauth_states WHERE connection_id=?",
                Integer.class, connection.getId())).isEqualTo(beforeInvalidScopes);

        // A connection update while OAuth discovery is in progress must
        // invalidate this pre-existing begin() attempt before state insertion.
        Integer statesBefore = jdbc.queryForObject(
                "SELECT count(*) FROM mcp_oauth_states WHERE connection_id=?",
                Integer.class, connection.getId());
        onResourceDiscovery.set(() -> jdbc.update(
                "UPDATE personal_tool_servers SET updated_at=? WHERE id=?",
                java.sql.Timestamp.from(java.time.Instant.now().plusSeconds(5)),
                connection.getId()));
        assertThatThrownBy(() -> oauth.begin(
                "test-tenant", "alice", connection.getId()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("configuration changed during discovery");
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM mcp_oauth_states WHERE connection_id=?",
                Integer.class, connection.getId())).isEqualTo(statesBefore);
        onResourceDiscovery.set(() -> {});

        // A late callback must not resurrect an OAuth grant after the
        // connection was explicitly revoked during the token exchange.
        var second = oauth.begin("test-tenant", "alice", connection.getId());
        String pendingState = java.util.Arrays.stream(
                        URI.create(second.authorizationUrl()).getRawQuery().split("&"))
                .filter(part -> part.startsWith("state="))
                .map(part -> part.substring(6))
                .findFirst().orElseThrow();
        onTokenExchange.set(() -> oauth.revoke(
                "test-tenant", "alice", connection.getId()));
        assertThatThrownBy(() -> oauth.finish(
                "authorization-code", pendingState, origin + "/issuer"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("authorization state revoked");
        assertThatThrownBy(() -> oauth.accessToken(
                "test-tenant", "alice", connection.getId(), resource))
                .isInstanceOf(IllegalStateException.class);
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange,
                                int status, String body) throws java.io.IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
