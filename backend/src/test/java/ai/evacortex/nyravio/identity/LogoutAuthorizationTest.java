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
package ai.evacortex.nyravio.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Authorization matrix tests for the logout endpoint.
 *
 * <p>Session ID is a non-secret identifier, not a credential. Knowing a
 * session ID alone must NOT authorize its revocation. Only valid Bearer
 * or refresh cookie credentials that reference the target session may
 * authorize the operation.
 *
 * <p>Test matrix:
 * <pre>
 * | Target | Bearer | Cookie | Expected                              |
 * |--------|--------|--------|---------------------------------------|
 * | A      | —      | —      | 403, A untouched                      |
 * | A      | A      | A      | 204, A revoked, cookie cleared        |
 * | A      | A      | B      | 204, A revoked, B untouched, no clear |
 * | A      | —      | A      | 204, A revoked, cookie cleared        |
 * | A      | —      | B      | 403, A+B untouched                    |
 * | A      | B      | B      | 403, A+B untouched                    |
 * | A(oth) | B      | B      | 403, A+B untouched                    |
 * </pre>
 */
@SpringBootTest
@ActiveProfiles("test")
class LogoutAuthorizationTest {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private TokenService tokenService;
    @Autowired private SessionService sessionService;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private TokenRevocationRepository revocationRepository;
    @Autowired private TokenRevocationCacheService revocationCache;
    @Autowired private SessionExistenceCacheService sessionExistenceCache;
    @Autowired private ObjectMapper objectMapper;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(get("/").header("X-Requested-With", "Nyravio"))
                .build();
        revocationCache.invalidate();

        User user = new User("test-tenant", "authz@example.com", "AuthZ Test",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(user);
    }

    @AfterEach
    void tearDown() {
        sessionRepository.deleteAll();
        revocationRepository.deleteAll();
        userRepository.deleteAll();
        revocationCache.invalidate();
        sessionExistenceCache.invalidateAll();
    }

    // ---- Helpers ----

    record Creds(String accessToken, Cookie refreshCookie, String sessionId,
                 String accessJti, String refreshJti) {}

    private Creds login() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"authz@example.com","password":"password123A"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        String accessToken = body.get("accessToken").stringValue();
        Cookie rtCookie = result.getResponse().getCookie("nyravio_rt");

        TokenClaims claims = tokenService.validate(accessToken);
        // Look up the refresh JTI from the session record
        Session session = sessionRepository.findById(claims.sessionId()).orElseThrow();
        return new Creds(accessToken, rtCookie, claims.sessionId(),
                claims.jti(), session.getRefreshTokenJti());
    }

    private String logoutBody(String sessionId) {
        return "{\"sessionId\":\"" + sessionId + "\"}";
    }

    // ---- Row 1: No credentials, target A → revocation denied ----

    @Test
    void noCredentials_targetA_revocationDenied() throws Exception {
        Creds a = login();
        long revsBefore = revocationRepository.count();

        MvcResult result = mockMvc.perform(post("/api/auth/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(logoutBody(a.sessionId())))
                .andExpect(status().isForbidden())
                .andReturn();

        // Session A must still exist — not revoked
        assertThat(sessionRepository.findById(a.sessionId())).isPresent();
        // No new token revocations
        assertThat(revocationRepository.count()).isEqualTo(revsBefore);
        // No cookie clearing on denial
        assertThat(result.getResponse().getCookie("nyravio_rt")).isNull();
    }

    // ---- Row 2: Bearer A + cookie A, target A → revoke A ----

    @Test
    void bearerA_cookieA_targetA_revokesA() throws Exception {
        Creds a = login();

        MvcResult result = mockMvc.perform(post("/api/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + a.accessToken())
                        .cookie(a.refreshCookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(logoutBody(a.sessionId())))
                .andExpect(status().isNoContent())
                .andReturn();

        // Session A deleted
        assertThat(sessionRepository.findById(a.sessionId())).isEmpty();

        // Tokens revoked in DB
        revocationCache.invalidate();
        assertThat(revocationRepository.existsByJti(a.accessJti())).isTrue();

        // Cookie cleared
        Cookie cleared = result.getResponse().getCookie("nyravio_rt");
        assertThat(cleared).isNotNull();
        assertThat(cleared.getMaxAge()).isEqualTo(0);
    }

    // ---- Row 3: Bearer A + cookie B, target A → revoke A, preserve B ----

    @Test
    void bearerA_cookieB_targetA_revokesA_preservesB() throws Exception {
        Creds a = login();
        Creds b = login();

        MvcResult result = mockMvc.perform(post("/api/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + a.accessToken())
                        .cookie(b.refreshCookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(logoutBody(a.sessionId())))
                .andExpect(status().isNoContent())
                .andReturn();

        // Session A deleted, session B preserved
        assertThat(sessionRepository.findById(a.sessionId())).isEmpty();
        assertThat(sessionRepository.findById(b.sessionId())).isPresent();

        // A's tokens revoked, B's tokens NOT revoked
        revocationCache.invalidate();
        assertThat(revocationRepository.existsByJti(a.accessJti())).isTrue();
        assertThat(revocationRepository.existsByJti(b.accessJti())).isFalse();
        assertThat(revocationRepository.existsByJti(b.refreshJti())).isFalse();

        // Cookie for B must NOT be cleared (session mismatch)
        Cookie setCookie = result.getResponse().getCookie("nyravio_rt");
        assertThat(setCookie == null || setCookie.getMaxAge() != 0)
                .as("Cookie belonging to session B must not be cleared")
                .isTrue();
    }

    // ---- Row 3b: Bearer B + cookie A, target A → revoke A, preserve B ----
    // The mirror of Row 3: cookie matches the target, Bearer belongs to a
    // different session. Only session A must be revoked. Bearer B's JTI
    // must NOT be revoked — it belongs to session B, which is not the
    // logout target (AUD-R9-01).

    @Test
    void bearerB_cookieA_targetA_revokesA_preservesB() throws Exception {
        Creds a = login();
        Creds b = login();

        MvcResult result = mockMvc.perform(post("/api/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + b.accessToken())
                        .cookie(a.refreshCookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(logoutBody(a.sessionId())))
                .andExpect(status().isNoContent())
                .andReturn();

        // Session A deleted, session B preserved
        assertThat(sessionRepository.findById(a.sessionId())).isEmpty();
        assertThat(sessionRepository.findById(b.sessionId())).isPresent();

        // A's refresh JTI revoked (via effectiveClaims + revokeSession)
        revocationCache.invalidate();
        assertThat(revocationRepository.existsByJti(a.refreshJti())).isTrue();

        // B's tokens must NOT be revoked — Bearer B belongs to session B,
        // not the target session A.
        assertThat(revocationRepository.existsByJti(b.accessJti())).isFalse();
        assertThat(revocationRepository.existsByJti(b.refreshJti())).isFalse();

        // Cookie for A cleared (cookie matches target session)
        Cookie cleared = result.getResponse().getCookie("nyravio_rt");
        assertThat(cleared).isNotNull();
        assertThat(cleared.getMaxAge()).isEqualTo(0);
    }

    // ---- Row 4: No bearer, cookie A, target A → revoke A ----

    @Test
    void noBearerCookieA_targetA_revokesA() throws Exception {
        Creds a = login();

        MvcResult result = mockMvc.perform(post("/api/auth/logout")
                        .cookie(a.refreshCookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(logoutBody(a.sessionId())))
                .andExpect(status().isNoContent())
                .andReturn();

        // Session A deleted
        assertThat(sessionRepository.findById(a.sessionId())).isEmpty();

        // Cookie cleared
        Cookie cleared = result.getResponse().getCookie("nyravio_rt");
        assertThat(cleared).isNotNull();
        assertThat(cleared.getMaxAge()).isEqualTo(0);
    }

    // ---- Row 5: No bearer, cookie B, target A → denied, B untouched ----

    @Test
    void noBearerCookieB_targetA_revocationDenied_B_untouched() throws Exception {
        Creds a = login();
        Creds b = login();
        long revsBefore = revocationRepository.count();

        MvcResult result = mockMvc.perform(post("/api/auth/logout")
                        .cookie(b.refreshCookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(logoutBody(a.sessionId())))
                .andExpect(status().isForbidden())
                .andReturn();

        // Both sessions must still exist
        assertThat(sessionRepository.findById(a.sessionId())).isPresent();
        assertThat(sessionRepository.findById(b.sessionId())).isPresent();
        // No new revocations
        assertThat(revocationRepository.count()).isEqualTo(revsBefore);
        // B's cookie must NOT be cleared
        assertThat(result.getResponse().getCookie("nyravio_rt")).isNull();
    }

    // ---- Row 6: Bearer B + cookie B, target A → denied ----

    @Test
    void bearerB_cookieB_targetA_revocationDenied() throws Exception {
        Creds a = login();
        Creds b = login();
        long revsBefore = revocationRepository.count();

        MvcResult result = mockMvc.perform(post("/api/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + b.accessToken())
                        .cookie(b.refreshCookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(logoutBody(a.sessionId())))
                .andExpect(status().isForbidden())
                .andReturn();

        // Both sessions untouched
        assertThat(sessionRepository.findById(a.sessionId())).isPresent();
        assertThat(sessionRepository.findById(b.sessionId())).isPresent();
        // No new revocations
        assertThat(revocationRepository.count()).isEqualTo(revsBefore);
        // No cookie clearing on denial
        assertThat(result.getResponse().getCookie("nyravio_rt")).isNull();
    }

    // ---- Row 7: Cross-user target, Bearer B + cookie B → denied ----
    // Uses a different user (different ownership) in the same tenant.
    // The ownership check in revokeSession() validates both userId AND
    // tenantId — a cross-tenant session would fail the same check.

    @Test
    void crossUser_targetA_bearerB_revocationDenied() throws Exception {
        // Create a second user and a session owned by them.
        User otherUser = new User("test-tenant", "other@example.com", "Other User",
                passwordService.hash("otherPass123"), Role.USER);
        userRepository.save(otherUser);

        TokenPair otherTokens = tokenService.issueTokens(
                otherUser.getId(), "test-tenant", Role.USER, 0);
        String otherSessionId = java.util.UUID.randomUUID().toString();
        sessionService.createSession(otherSessionId, otherUser.getId(), "test-tenant",
                otherTokens.refreshJti(), otherTokens.accessJti(),
                "test-agent", "127.0.0.1", otherTokens.refreshExpiresAt());

        Creds b = login();
        long revsBefore = revocationRepository.count();

        mockMvc.perform(post("/api/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + b.accessToken())
                        .cookie(b.refreshCookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(logoutBody(otherSessionId)))
                .andExpect(status().isForbidden());

        // Other user's session untouched
        assertThat(sessionRepository.findById(otherSessionId)).isPresent();
        // B's session untouched
        assertThat(sessionRepository.findById(b.sessionId())).isPresent();
        // No new revocations
        assertThat(revocationRepository.count()).isEqualTo(revsBefore);
    }

    // ---- Backward compatibility: no body.sessionId ----

    @Test
    void noBody_bearerA_revokesA_backwardCompat() throws Exception {
        Creds a = login();

        mockMvc.perform(post("/api/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + a.accessToken()))
                .andExpect(status().isNoContent());

        // Session A must be revoked
        assertThat(sessionRepository.findById(a.sessionId())).isEmpty();
        revocationCache.invalidate();
        assertThat(revocationRepository.existsByJti(a.accessJti())).isTrue();
    }

    // ---- Idempotent retry: session already revoked, cookie still valid JWT ----

    @Test
    void retryAfterRevocation_cookiePresent_returns204_idempotent() throws Exception {
        Creds a = login();

        // First logout — revokes session A
        mockMvc.perform(post("/api/auth/logout")
                        .cookie(a.refreshCookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(logoutBody(a.sessionId())))
                .andExpect(status().isNoContent());

        assertThat(sessionRepository.findById(a.sessionId())).isEmpty();

        // Retry — cookie JWT is still a valid signature (safeValidateRefreshCookie
        // checks signature, not revocation). Session is already gone, so
        // revokeSession() is a no-op. Must return 204, not 403.
        revocationCache.invalidate();
        MvcResult result = mockMvc.perform(post("/api/auth/logout")
                        .cookie(a.refreshCookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(logoutBody(a.sessionId())))
                .andExpect(status().isNoContent())
                .andReturn();

        // Session still gone
        assertThat(sessionRepository.findById(a.sessionId())).isEmpty();
        // Cookie cleared again (idempotent)
        Cookie cleared = result.getResponse().getCookie("nyravio_rt");
        assertThat(cleared).isNotNull();
        assertThat(cleared.getMaxAge()).isEqualTo(0);
    }

    @Test
    void noBody_noCredentials_returns204_nothingRevoked() throws Exception {
        Creds a = login();

        mockMvc.perform(post("/api/auth/logout"))
                .andExpect(status().isNoContent());

        // Session A must still exist — no credentials, nothing to revoke
        assertThat(sessionRepository.findById(a.sessionId())).isPresent();
    }
}
