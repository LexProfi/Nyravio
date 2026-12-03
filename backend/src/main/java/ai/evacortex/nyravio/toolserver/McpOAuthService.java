/*
 * Nyravio — Open-Source AI Workspace
 * Copyright (c) 2026 Aleksandr Listopad. Developed by EvaCortex Lab.
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.toolserver;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.apache.hc.core5.http.ContentType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * OAuth 2.1 authorization code + PKCE for per-user HTTP MCP connections.
 * All discovery and token requests use the same policy-checked DNS connector.
 * State is one-time, durable and has a five-minute TTL.
 */
@Service
public class McpOAuthService {
    public record StartResponse(String authorizationUrl, String issuer) {}
    private record StateRow(String tenant, String user, String connection,
                            String resource, String issuer, String tokenEndpoint,
                            String redirectUri, String verifierEncrypted) {}
    private record TokenRow(String resource, String issuer, String tokenEndpoint,
                            String access, String refresh, Instant expires) {}

    private final PersonalToolServerRepository personal;
    private final McpCredentialCipher cipher;
    private final ToolServerProperties network;
    private final ObjectMapper json;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final String clientId;
    private final String redirectUri;
    private final SecureRandom random = new SecureRandom();

    public McpOAuthService(
            PersonalToolServerRepository personal,
            McpCredentialCipher cipher, ToolServerProperties network,
            ObjectMapper json, JdbcTemplate jdbc, PlatformTransactionManager manager,
            @Value("$" + "{nyravio.mcp.oauth.client-id:}") String clientId,
            @Value("$" + "{nyravio.mcp.oauth.redirect-uri:}") String redirectUri) {
        this.personal = personal;
        this.cipher = cipher;
        this.network = network;
        this.json = json;
        this.jdbc = jdbc;
        tx = new TransactionTemplate(manager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clientId = clientId;
        this.redirectUri = redirectUri;
    }

    public StartResponse begin(String tenant, String user, String connectionId) {
        if (!cipher.configured() || clientId == null || clientId.isBlank()
                || redirectUri == null || redirectUri.isBlank()) {
            throw new IllegalStateException("MCP OAuth client and credential keys are not configured");
        }
        URI redirect = URI.create(redirectUri);
        if (!"https".equalsIgnoreCase(redirect.getScheme())
                && !("http".equalsIgnoreCase(redirect.getScheme())
                && "127.0.0.1".equals(redirect.getHost()))) {
            throw new IllegalStateException("OAuth redirect must use HTTPS or loopback");
        }
        PersonalToolServer server = personal.findByIdAndTenantIdAndUserId(
                connectionId, tenant, user).orElseThrow(ToolServerNotFoundException::new);
        if (server.getAuthStrategy() != ai.evacortex.nyravio.llm.AuthStrategy.MCP_OAUTH
                || !server.isEnabled()) {
            throw new IllegalStateException("MCP OAuth connection not enabled");
        }
        // The resource receives bearer tokens later. Validate it against
        // the same HTTPS/loopback-only policy as discovery and token URLs.
        URI resource = secureUri(server.getEndpoint());
        String resourceUri = resource.toString();

        JsonNode protectedResource = protectedResourceMetadata(resource);
        String advertisedResource = protectedResource.path("resource").asString("");
        // RFC 9728 requires an explicit resource identifier. Treating
        // a missing value as a wildcard permits an unbound issuer document.
        if (advertisedResource.isBlank()
                || !canonical(advertisedResource).equals(canonical(resourceUri))) {
            throw new IllegalStateException("OAuth metadata resource audience mismatch");
        }
        JsonNode servers = protectedResource.path("authorization_servers");
        if (!servers.isArray() || servers.isEmpty()) {
            throw new IllegalStateException("MCP resource did not advertise authorization servers");
        }
        String issuer = servers.get(0).asString("");
        URI issuerUri = secureUri(issuer);
        JsonNode as = authorizationMetadata(issuerUri);
        if (!issuer.equals(as.path("issuer").asString(""))) {
            throw new IllegalStateException("OAuth issuer metadata mismatch");
        }
        JsonNode pkce = as.path("code_challenge_methods_supported");
        if (!pkce.isArray()) {
            throw new IllegalStateException("OAuth AS does not advertise PKCE");
        }
        boolean s256 = false;
        for (JsonNode method : pkce) s256 |= "S256".equals(method.asString(""));
        if (!s256) throw new IllegalStateException("OAuth AS lacks PKCE S256");

        String authorize = secureUri(as.path("authorization_endpoint").asString("")).toString();
        String token = secureUri(as.path("token_endpoint").asString("")).toString();
        // Reject malformed metadata before minting and persisting any
        // pending PKCE state, including metadata that cannot form a valid URL.
        String scope = advertisedScopes(protectedResource);
        String verifier = nonce(32);
        String state = nonce(32);
        String hash = digest(state);
        String encryptedVerifier = cipher.encrypt(verifier, tenant, "OAUTH_STATE",
                user, hash);
        // Metadata discovery happens outside a transaction. Revalidate the
        // live connection revision under the row lock used by update/revoke:
        // stale begin() requests must not mint PKCE states after revocation.
        Instant expectedRevision = server.getUpdatedAt();
        String expectedEndpoint = server.getEndpoint();
        tx.executeWithoutResult(status -> {
            List<Instant> revisions = jdbc.query(
                    "SELECT updated_at FROM personal_tool_servers "
                            + "WHERE id=? AND tenant_id=? AND user_id=? "
                            + "AND enabled=TRUE AND auth_strategy='MCP_OAUTH' "
                            + "AND endpoint=? FOR UPDATE",
                    (rs, row) -> rs.getTimestamp(1).toInstant(),
                    connectionId, tenant, user, expectedEndpoint);
            if (expectedRevision == null || revisions.size() != 1
                    || !expectedRevision.equals(revisions.getFirst())) {
                throw new IllegalStateException(
                        "MCP OAuth connection configuration changed during discovery");
            }
            jdbc.update(
                    "INSERT INTO mcp_oauth_states "
                            + "(state_hash,tenant_id,user_id,connection_id,resource,issuer,"
                            + "token_endpoint,redirect_uri,verifier_enc,expires_at) "
                            + "VALUES (?,?,?,?,?,?,?,?,?,?)",
                    hash, tenant, user, connectionId, resourceUri, issuer, token,
                    redirectUri, encryptedVerifier,
                    Timestamp.from(Instant.now().plusSeconds(300)));
        });
        StringBuilder url = new StringBuilder(authorize);
        url.append(authorize.contains("?") ? "&" : "?")
                .append("response_type=code")
                .append("&client_id=").append(enc(clientId))
                .append("&redirect_uri=").append(enc(redirectUri))
                .append("&resource=").append(enc(resourceUri))
                .append("&state=").append(enc(state))
                .append("&code_challenge=").append(enc(digest(verifier)))
                .append("&code_challenge_method=S256");
        if (!scope.isBlank()) url.append("&scope=").append(enc(scope));
        return new StartResponse(url.toString(), issuer);
    }

    /** RFC 6749 scope-token characters, bounded to avoid URI/header abuse. */
    private static String advertisedScopes(JsonNode metadata) {
        JsonNode node = metadata.get("scopes_supported");
        if (node == null) return "";
        if (!node.isArray() || node.size() > 64) {
            throw new IllegalStateException("Invalid MCP OAuth supported scopes");
        }
        java.util.LinkedHashSet<String> scopes = new java.util.LinkedHashSet<>();
        int totalLength = 0;
        for (JsonNode item : node) {
            if (!item.isString()) {
                throw new IllegalStateException("Invalid MCP OAuth scope entry");
            }
            String scope = item.asString();
            if (scope.isEmpty() || scope.length() > 128) {
                throw new IllegalStateException("Invalid MCP OAuth scope length");
            }
            for (int i = 0; i < scope.length(); i++) {
                char ch = scope.charAt(i);
                if (ch < 0x21 || ch == 0x22 || ch == 0x5c || ch > 0x7e) {
                    throw new IllegalStateException("Invalid MCP OAuth scope token");
                }
            }
            if (scopes.add(scope)) {
                totalLength += scope.length() + 1;
                if (totalLength > 4096) {
                    throw new IllegalStateException("MCP OAuth scopes exceed limit");
                }
            }
        }
        return String.join(" ", scopes);
    }

    public void finish(String code, String state, String returnedIssuer) {
        if (code == null || code.isBlank() || state == null || state.isBlank()) {
            throw new IllegalArgumentException("Missing OAuth authorization code or state");
        }
        String hash = digest(state);
        StateRow pending = tx.execute(status -> {
            List<StateRow> rows = jdbc.query(
                    "SELECT tenant_id,user_id,connection_id,resource,issuer,"
                            + "token_endpoint,redirect_uri,verifier_enc "
                            + "FROM mcp_oauth_states WHERE state_hash=? "
                            + "AND consumed_at IS NULL AND expires_at>? "
                            + "FOR UPDATE",
                    (rs, i) -> new StateRow(rs.getString(1),rs.getString(2),
                            rs.getString(3),rs.getString(4),rs.getString(5),
                            rs.getString(6),rs.getString(7),rs.getString(8)),
                    hash, Timestamp.from(Instant.now()));
            if (rows.size() != 1) throw new IllegalArgumentException("Expired or reused OAuth state");
            int changed = jdbc.update("UPDATE mcp_oauth_states SET consumed_at=? "
                            + "WHERE state_hash=? AND consumed_at IS NULL",
                    Timestamp.from(Instant.now()), hash);
            if (changed != 1) throw new IllegalArgumentException("OAuth state already consumed");
            return rows.getFirst();
        });
        // RFC 9207 issuer identification is required by MCP 2026-07-28.
        // Never redeem a code without binding it to the advertised issuer.
        if (returnedIssuer == null || returnedIssuer.isBlank()
                || !pending.issuer().equals(returnedIssuer)) {
            throw new IllegalStateException("OAuth authorization response issuer mismatch");
        }
        PersonalToolServer server = personal.findByIdAndTenantIdAndUserId(
                pending.connection(), pending.tenant(), pending.user())
                .orElseThrow(ToolServerNotFoundException::new);
        if (!server.isEnabled()
                || server.getAuthStrategy() != ai.evacortex.nyravio.llm.AuthStrategy.MCP_OAUTH
                || !canonical(server.getEndpoint()).equals(canonical(pending.resource()))) {
            throw new IllegalStateException("MCP connection changed during OAuth authorization");
        }
        String verifier = cipher.decrypt(pending.verifierEncrypted(),
                pending.tenant(), "OAUTH_STATE", pending.user(), hash);
        String form = "grant_type=authorization_code&code=" + enc(code)
                + "&redirect_uri=" + enc(pending.redirectUri())
                + "&client_id=" + enc(clientId)
                + "&code_verifier=" + enc(verifier)
                + "&resource=" + enc(pending.resource());
        JsonNode tokens = tokenPost(pending.tokenEndpoint(), form);
        saveTokens(pending.tenant(), pending.user(), pending.connection(),
                pending.resource(), pending.issuer(), pending.tokenEndpoint(),
                tokens, null, null, hash);
    }

    /**
     * Returns a current bearer only for the resource to which it was issued.
     * Refresh uses the same resource indicator and never forwards another
     * connection's token or an unverified frontend credential.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void revoke(String tenant, String user, String connection) {
        // Serialize explicit revocation with a concurrent token exchange.
        // saveTokens locks the same connection row before inserting tokens.
        // Without this lock, revoke could delete the old token just before
        // a callback inserts a new one from an already-consumed state.
        jdbc.queryForList("SELECT id FROM personal_tool_servers "
                        + "WHERE id=? AND tenant_id=? AND user_id=? FOR UPDATE",
                String.class, connection, tenant, user);
        // Participate in PersonalToolServerService's current transaction:
        // connection revision and token revocation must commit atomically.
        jdbc.update("DELETE FROM mcp_oauth_states WHERE tenant_id=? "
                        + "AND user_id=? AND connection_id=?",
                tenant, user, connection);
        jdbc.update("DELETE FROM mcp_oauth_tokens WHERE tenant_id=? "
                        + "AND user_id=? AND connection_id=?",
                tenant, user, connection);
    }

    public String accessToken(String tenant, String user, String connection,
                              String resource) {
        TokenRow token = loadToken(tenant, user, connection);
        if (token == null || !canonical(resource).equals(canonical(token.resource()))) {
            throw new IllegalStateException("No valid OAuth token for this MCP resource");
        }
        if (Instant.now().plusSeconds(60).isBefore(token.expires())) {
            return cipher.decrypt(token.access(), tenant, "OAUTH_ACCESS", user, connection);
        }
        if (token.refresh() == null) {
            throw new IllegalStateException("MCP OAuth authorization expired; reconnect required");
        }
        Timestamp lease = Timestamp.from(Instant.now().plusSeconds(20));
        int acquired = jdbc.update(
                "UPDATE mcp_oauth_tokens SET refresh_locked_until=? "
                        + "WHERE tenant_id=? AND user_id=? AND connection_id=? "
                        + "AND (refresh_locked_until IS NULL OR refresh_locked_until<?)",
                lease, tenant, user, connection, Timestamp.from(Instant.now()));
        if (acquired != 1) {
            throw new IllegalStateException("MCP OAuth token refresh already in progress");
        }
        try {
            // Reload after lease acquisition; never reuse a stale refresh
            // token that another replica has just rotated.
            TokenRow leased = loadToken(tenant, user, connection);
            if (leased == null || !token.resource().equals(leased.resource())
                    || !token.issuer().equals(leased.issuer())
                    || leased.refresh() == null) {
                throw new IllegalStateException("MCP OAuth refresh grant changed");
            }
            String refresh = cipher.decrypt(leased.refresh(), tenant,
                    "OAUTH_REFRESH", user, connection);
            String form = "grant_type=refresh_token&refresh_token=" + enc(refresh)
                    + "&client_id=" + enc(clientId)
                    + "&resource=" + enc(token.resource());
            JsonNode result = tokenPost(leased.tokenEndpoint(), form);
            saveTokens(tenant, user, connection, leased.resource(), leased.issuer(),
                    leased.tokenEndpoint(), result, refresh, lease, null);
            TokenRow updated = loadToken(tenant, user, connection);
            return cipher.decrypt(updated.access(), tenant,
                    "OAUTH_ACCESS", user, connection);
        } finally {
            // If a different replica acquired a subsequent lease, never
            // release its lease on behalf of this (expired) attempt.
            jdbc.update("UPDATE mcp_oauth_tokens SET refresh_locked_until=NULL "
                            + "WHERE tenant_id=? AND user_id=? AND connection_id=? "
                            + "AND refresh_locked_until=?",
                    tenant, user, connection, lease);
        }
    }

    private TokenRow loadToken(String tenant, String user, String connection) {
        List<TokenRow> rows = jdbc.query(
                "SELECT resource,issuer,token_endpoint,access_enc,refresh_enc,expires_at "
                        + "FROM mcp_oauth_tokens WHERE tenant_id=? AND user_id=? AND connection_id=?",
                (rs, i) -> {
                    java.sql.Timestamp ts = rs.getTimestamp(6);
                    return new TokenRow(rs.getString(1), rs.getString(2),
                            rs.getString(3), rs.getString(4), rs.getString(5),
                            ts != null ? ts.toInstant() : Instant.EPOCH);
                },
                tenant,user,connection);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private void saveTokens(String tenant, String user, String conn, String resource,
                            String issuer, String tokenEndpoint, JsonNode result,
                            String previousRefresh, Timestamp refreshLease,
                            String consumedStateHash) {
        if (!"Bearer".equalsIgnoreCase(result.path("token_type").asString(""))) {
            throw new IllegalStateException("MCP OAuth token type was not Bearer");
        }
        String access = result.path("access_token").asString("");
        String refresh = result.path("refresh_token").asString(previousRefresh);
        long lifetime = result.path("expires_in").asLong(3600);
        if (access.isBlank() || lifetime < 1 || lifetime > 86400) {
            throw new IllegalStateException("Invalid MCP OAuth token response");
        }
        String encryptedAccess = cipher.encrypt(access, tenant, "OAUTH_ACCESS", user, conn);
        String encryptedRefresh = refresh == null || refresh.isBlank() ? null
                : cipher.encrypt(refresh, tenant, "OAUTH_REFRESH", user, conn);
        tx.executeWithoutResult(status -> {
            // Lock the connection row for the duration of the token insert.
            // A delete or endpoint/credential revision must not race with
            // authorization completion to resurrect a revoked grant.
            List<String> endpoints = jdbc.queryForList(
                    "SELECT endpoint FROM personal_tool_servers "
                            + "WHERE id=? AND tenant_id=? AND user_id=? "
                            + "AND enabled=TRUE AND auth_strategy='MCP_OAUTH' FOR UPDATE",
                    String.class, conn, tenant, user);
            if (endpoints.size() != 1
                    || !canonical(resource).equals(canonical(endpoints.getFirst()))) {
                throw new IllegalStateException(
                        "MCP connection was removed or changed during OAuth exchange");
            }
            Instant expiry = Instant.now().plusSeconds(lifetime);
            if (previousRefresh == null) {
                // Only the consumed authorization state grants permission to
                // store a fresh OAuth token. A connection revision deletes
                // that state through revoke(); checking it while holding the
                // connection lock closes the callback/reconfiguration race.
                if (consumedStateHash == null || consumedStateHash.isBlank()) {
                    throw new IllegalStateException("Missing consumed OAuth authorization state");
                }
                Integer validState = jdbc.queryForObject(
                        "SELECT count(*) FROM mcp_oauth_states "
                                + "WHERE state_hash=? AND tenant_id=? AND user_id=? "
                                + "AND connection_id=? AND consumed_at IS NOT NULL "
                                + "AND expires_at>?",
                        Integer.class, consumedStateHash, tenant, user, conn,
                        Timestamp.from(Instant.now()));
                if (validState == null || validState != 1) {
                    throw new IllegalStateException(
                            "MCP OAuth authorization state revoked or expired");
                }
            }
            if (previousRefresh != null) {
                // Refresh MUST NOT resurrect a revoked token. Replacing the
                // row via DELETE+INSERT previously raced with revoke().
                int changed = jdbc.update(
                        "UPDATE mcp_oauth_tokens SET access_enc=?, refresh_enc=?, "
                                + "expires_at=?, refresh_locked_until=NULL "
                                + "WHERE tenant_id=? AND user_id=? AND connection_id=? "
                                + "AND resource=? AND issuer=? "
                                + "AND refresh_locked_until=? AND refresh_locked_until>?",
                        encryptedAccess, encryptedRefresh, Timestamp.from(expiry),
                        tenant, user, conn, resource, issuer,
                        refreshLease, Timestamp.from(Instant.now()));
                if (changed != 1) {
                    throw new IllegalStateException(
                            "OAuth token was revoked or refresh lease expired");
                }
            } else {
                // A new authorization flow replaces only its own identity.
                jdbc.update("DELETE FROM mcp_oauth_tokens WHERE tenant_id=? "
                        + "AND user_id=? AND connection_id=?", tenant, user, conn);
                jdbc.update("INSERT INTO mcp_oauth_tokens (tenant_id,user_id,connection_id,"
                                + "resource,issuer,token_endpoint,access_enc,refresh_enc,expires_at) "
                                + "VALUES (?,?,?,?,?,?,?,?,?)",
                        tenant, user, conn, resource, issuer, tokenEndpoint,
                        encryptedAccess, encryptedRefresh, Timestamp.from(expiry));
            }
        });
    }

    private JsonNode protectedResourceMetadata(URI resource) {
        String base = resource.getScheme() + "://" + resource.getAuthority();
        String path = resource.getPath();
        List<String> candidates = new ArrayList<>();
        if (path != null && !path.isBlank() && !"/".equals(path)) {
            candidates.add(base + "/.well-known/oauth-protected-resource" + path);
        }
        candidates.add(base + "/.well-known/oauth-protected-resource");
        for (String candidate : candidates) {
            try {
                return getJson(candidate);
            } catch (IllegalStateException unavailable) {
                // Try the permitted well-known fallback; fail closed otherwise.
            }
        }
        throw new IllegalStateException("MCP protected-resource metadata unavailable");
    }

    private JsonNode authorizationMetadata(URI issuer) {
        String base = issuer.getScheme() + "://" + issuer.getAuthority();
        String path = issuer.getPath();
        List<String> candidates = List.of(
                base + "/.well-known/oauth-authorization-server"
                        + (path != null ? path : ""),
                base + (path != null ? path : "")
                        + "/.well-known/openid-configuration");
        for (String candidate : candidates) {
            try {
                return getJson(candidate);
            } catch (IllegalStateException unavailable) {
                // Retry only the documented alternate metadata discovery.
            }
        }
        throw new IllegalStateException("OAuth authorization server metadata unavailable");
    }

    private JsonNode getJson(String url) {
        URI uri = secureUri(url);
        HttpRequest request = HttpRequest.newBuilder(uri).GET()
                .header("Accept","application/json")
                .timeout(Duration.ofSeconds(10)).build();
        return exchange(request, "", null);
    }

    private JsonNode tokenPost(String url, String form) {
        URI uri = secureUri(url);
        HttpRequest request = HttpRequest.newBuilder(uri)
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .header("Content-Type","application/x-www-form-urlencoded")
                .header("Accept","application/json")
                .timeout(Duration.ofSeconds(10)).build();
        return exchange(request, form, ContentType.APPLICATION_FORM_URLENCODED);
    }

    private JsonNode exchange(HttpRequest request, String body, ContentType contentType) {
        try (McpPinnedHttpClient http = new McpPinnedHttpClient(
                request.uri().toString(), network.allowPrivateNetworks(),
                Duration.ofSeconds(5))) {
            var response = http.send(request, body, contentType, Duration.ofSeconds(10), null);
            try (var stream = response.body()) {
                if (response.statusCode() != 200) {
                    throw new IllegalStateException("OAuth discovery or token endpoint rejected request");
                }
                byte[] bytes = stream.readNBytes(65537);
                if (bytes.length > 65536) {
                    throw new IllegalStateException("MCP OAuth response too large");
                }
                JsonNode node = json.readTree(bytes);
                if (node == null || !node.isObject()) {
                    throw new IllegalStateException("Invalid OAuth JSON response");
                }
                return node;
            }
        } catch (IOException failure) {
            throw new IllegalStateException("MCP OAuth endpoint is unavailable", failure);
        }
    }

    private URI secureUri(String url) {
        URI uri = McpEndpointPolicy.validate(url, network.allowPrivateNetworks());
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            if (!network.allowPrivateNetworks()) {
                throw new IllegalStateException("MCP OAuth requires HTTPS");
            }
            // The LAN opt-in is not permission to send OAuth codes and
            // bearer tokens over plaintext HTTP to a public internet host.
            try {
                java.net.InetAddress[] addresses =
                        java.net.InetAddress.getAllByName(uri.getHost());
                if (addresses.length == 0) {
                    throw new IllegalStateException("OAuth HTTP host did not resolve");
                }
                for (java.net.InetAddress address : addresses) {
                    byte[] raw = address.getAddress();
                    boolean uniqueLocalV6 = address instanceof java.net.Inet6Address
                            && (raw[0] & 0xfe) == 0xfc;
                    if (!(address.isLoopbackAddress()
                            || address.isSiteLocalAddress() || uniqueLocalV6)) {
                        throw new IllegalStateException(
                                "Plain HTTP OAuth is only allowed for explicit private/loopback hosts");
                    }
                }
            } catch (java.net.UnknownHostException e) {
                throw new IllegalStateException("OAuth HTTP host did not resolve", e);
            }
        }
        return uri;
    }

    private static String canonical(String uri) {
        URI parsed = URI.create(uri);
        return parsed.normalize().toString().replaceAll("/$", "");
    }

    private String nonce(int bytes) {
        byte[] entropy = new byte[bytes];
        random.nextBytes(entropy);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(entropy);
    }

    private static String digest(String input) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
