/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.federation;

import ai.evacortex.nyravio.PostgresIntegrationTestBase;
import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditRepository;
import ai.evacortex.nyravio.identity.AuthCookieService;
import ai.evacortex.nyravio.identity.CsrfTokenService;
import ai.evacortex.nyravio.identity.LoginResponse;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.SessionRepository;
import ai.evacortex.nyravio.identity.TokenService;
import ai.evacortex.nyravio.identity.TokenType;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantRepository;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

abstract class FederationPostgresSupport extends PostgresIntegrationTestBase {
    static final String ADDRESS = "192.0.2.7";
    static final String EMAIL = "alex@example.test";

    @Autowired AuditRepository auditLog;
    @Autowired TenantRepository tenants;
    @Autowired FederationProviderRepository providers;
    @Autowired SsoStateRepository states;
    @Autowired UserRepository users;
    @Autowired SessionRepository sessions;
    @Autowired TokenService tokens;
    @Autowired CsrfTokenService csrf;
    @Autowired JdbcTemplate jdbc;

    final String tenant = "sso-" + UUID.randomUUID();
    final String otherTenant = "sso-" + UUID.randomUUID();

    @BeforeEach
    void createTenants() {
        tenants.save(new Tenant(tenant, "Federation"));
        tenants.save(new Tenant(otherTenant, "Other"));
        TenantContext.set(tenant);
    }

    @AfterEach
    void removeFixtureData() {
        try {
            // Requests commit independently so that replay and rollback are observable.
            for (String id : List.of(tenant, otherTenant)) {
                jdbc.update("delete from sso_states where tenant_id = ?", id);
                jdbc.update("delete from federation_providers where tenant_id = ?", id);
                jdbc.update("delete from admin_config where tenant_id = ?", id);
                jdbc.update("delete from sessions where tenant_id = ?", id);
                jdbc.update("delete from users where tenant_id = ?", id);
                jdbc.update("delete from audit_log where tenant_id = ?", id);
                jdbc.update("delete from tenants where id = ?", id);
            }
        } finally {
            TenantContext.clear();
        }
    }

    User existingUser(String tenantId) {
        return users.save(new User(tenantId, EMAIL, "Local name", "local-password-hash", Role.ADMIN));
    }

    long sessionCount(String tenantId) {
        return jdbc.queryForObject("select count(*) from sessions where tenant_id = ?", Long.class, tenantId);
    }

    void assertNoLogin() {
        assertThat(sessionCount(tenant)).isZero();
        assertThat(sessionCount(otherTenant)).isZero();
    }

    void assertCookieLogin(LoginResponse result, MockHttpServletResponse response, User user,
                           FederationProtocol protocol) {
        assertThat(result.refreshToken()).isNull();
        var cookie = response.getCookie(AuthCookieService.REFRESH_TOKEN_COOKIE);
        assertThat(cookie).isNotNull();
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.getPath()).isEqualTo("/api/auth");
        assertLogin(result, cookie.getValue(), user, protocol);
    }

    void assertLogin(LoginResponse result, String refreshToken, User user, FederationProtocol protocol) {
        assertThat(result.userId()).isEqualTo(user.getId());
        assertThat(result.displayName()).isEqualTo(user.getDisplayName());
        assertThat(result.role()).isEqualTo(user.getRole().name());
        var access = tokens.validate(result.accessToken());
        var refresh = tokens.validate(refreshToken);
        assertThat(access.tokenType()).isEqualTo(TokenType.ACCESS);
        assertThat(refresh.tokenType()).isEqualTo(TokenType.REFRESH);
        for (var claims : List.of(access, refresh)) {
            assertThat(claims.tenantId()).isEqualTo(tenant);
            assertThat(claims.subject()).isEqualTo(user.getId());
            assertThat(claims.role()).isEqualTo(user.getRole());
            assertThat(claims.securityEpoch()).isEqualTo(user.getSecurityEpoch());
            assertThat(claims.sessionId()).isNotBlank().isEqualTo(access.sessionId());
        }
        assertThat(csrf.validate(access.sessionId(), result.csrfToken())).isTrue();
        var session = sessions.findById(access.sessionId()).orElseThrow();
        assertThat(session.getTenantId()).isEqualTo(tenant);
        assertThat(session.getUserId()).isEqualTo(user.getId());
        assertThat(session.getAccessTokenJti()).isEqualTo(access.jti());
        assertThat(session.getRefreshTokenJti()).isEqualTo(refresh.jti());
        assertThat(sessionCount(tenant)).isOne();
        assertThat(sessionCount(otherTenant)).isZero();

        // Audit events are persisted asynchronously after being queued by the login service.
        org.awaitility.Awaitility.await().untilAsserted(() ->
                assertThat(auditLog.findByTenantIdOrderByCreatedAtDesc(tenant, PageRequest.of(0, 10)))
                        .filteredOn(entry -> entry.getAction() == AuditAction.SSO_LOGGED_IN)
                        .singleElement().satisfies(entry -> {
                            assertThat(entry.getActorId()).isEqualTo(user.getId());
                            assertThat(entry.getDetails()).contains(protocol.name(), "https://idp.example.test",
                                    protocol == FederationProtocol.SAML ? "idp-session" : "oidc-session");
                        }));
    }

    static Map<String, String> query(String url) {
        return Arrays.stream(URI.create(url).getRawQuery().split("&"))
                .map(pair -> pair.split("=", 2))
                .collect(Collectors.toMap(parts -> parts[0],
                        parts -> URLDecoder.decode(parts[1], StandardCharsets.UTF_8)));
    }
}
