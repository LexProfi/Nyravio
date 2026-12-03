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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Integration tests proving that session-establishing endpoints (login,
 * setup) are protected by Origin validation even though they are
 * unauthenticated ({@code permitAll()}).
 *
 * <p>These endpoints have no JWT or refresh cookie — CsrfValidationFilter's
 * Layer 2 (CSRF token / X-Requested-With) does not apply. Protection relies
 * on Layer 1: Origin header validation. These tests exercise the real
 * Spring Security filter chain (not mocked) to prove that cross-origin
 * POSTs are rejected before reaching the controller.
 *
 * <p>The MockMvc setup intentionally does NOT include a default
 * {@code X-Requested-With} header — these are unauthenticated requests
 * and must be protected by Origin validation alone.
 */
@SpringBootTest
@ActiveProfiles("test")
class SessionEstablishmentCsrfTest {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private TokenRevocationRepository revocationRepository;
    @Autowired private TokenRevocationCacheService revocationCache;
    @Autowired private SessionExistenceCacheService sessionExistenceCache;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        // No default X-Requested-With — these are unauthenticated requests
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();
        revocationCache.invalidate();

        User user = new User("test-tenant", "csrf@example.com", "CSRF Test",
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

    // ---- Login: same-origin → allowed ----

    @Test
    void login_sameOrigin_passesOriginValidation() throws Exception {
        // MockHttpServletRequest defaults: serverName=localhost, serverPort=80,
        // scheme=http. The Origin header must match.
        // No X-Requested-With or CSRF token — unauthenticated requests are
        // protected by Origin validation alone (Layer 1).
        mockMvc.perform(post("/api/auth/login")
                        .header("Origin", "http://localhost")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"csrf@example.com","password":"password123A"}
                                """))
                .andExpect(status().isOk());
    }

    // ---- Login: cross-origin → 403 (before controller) ----

    @Test
    void login_crossOrigin_rejectedByCsrfFilter() throws Exception {
        // Cross-origin POST — CsrfValidationFilter Layer 1 rejects before
        // the request reaches AuthController.login(). No CSRF headers
        // present — Origin validation is the sole defense.
        mockMvc.perform(post("/api/auth/login")
                        .header("Origin", "https://evil.com")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"csrf@example.com","password":"password123A"}
                                """))
                .andExpect(status().isForbidden());
    }

    // ---- Login: no Origin header → allowed (SameSite defense) ----

    @Test
    void login_noOriginHeader_passesThrough() throws Exception {
        // When neither Origin nor Referer is present, OriginValidationService
        // returns true — SameSite=Lax cookies handle cross-site protection.
        // This is the legitimate same-site request path (some browsers omit
        // Origin on same-site POST). No CSRF headers needed.
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"csrf@example.com","password":"password123A"}
                                """))
                .andExpect(status().isOk());
    }

    // ---- Login: cross-origin Referer (no Origin) → 403 ----

    @Test
    void login_crossOriginReferer_rejectedByCsrfFilter() throws Exception {
        // No Origin header, but Referer from a different site — rejected
        // by Origin validation Layer 1. No CSRF headers present.
        mockMvc.perform(post("/api/auth/login")
                        .header("Referer", "https://evil.com/phishing")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"csrf@example.com","password":"password123A"}
                                """))
                .andExpect(status().isForbidden());
    }

    // ---- Setup: same-origin → passes CSRF, reaches controller ----

    @Test
    void setup_sameOrigin_passesOriginValidation() throws Exception {
        // Same-origin setup attempt passes Origin validation and reaches the
        // controller. Because @BeforeEach already created a user for this
        // tenant, the controller returns 409 Conflict (users already exist).
        // The key assertion: status is NOT 403 — proving the CSRF filter
        // allowed the request through. No CSRF headers needed.
        mockMvc.perform(post("/api/setup")
                        .header("Origin", "http://localhost")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"admin@example.com","password":"adminPass123",
                                 "displayName":"Admin","organizationName":"Test Org"}
                                """))
                .andExpect(status().isConflict());
    }

    // ---- Login: cross-origin form-encoded → 403 (classic CSRF vector) ----

    @Test
    void login_crossOrigin_formEncoded_rejectedByCsrfFilter() throws Exception {
        // Classic CSRF attack vector: a hidden form on evil.com submits
        // application/x-www-form-urlencoded POST to the login endpoint.
        // Origin validation (Layer 1) must block this regardless of
        // Content-Type — the defense is origin-based, not content-type-based.
        mockMvc.perform(post("/api/auth/login")
                        .header("Origin", "https://evil.com")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .content("email=csrf@example.com&password=password123A"))
                .andExpect(status().isForbidden());
    }

    // ---- Setup: cross-origin → 403 ----

    @Test
    void setup_crossOrigin_rejectedByCsrfFilter() throws Exception {
        // Setup is also unauthenticated and permitAll() — Origin validation
        // must still apply. Cross-origin setup attempt must be blocked.
        // No CSRF headers — Origin-only protection.
        mockMvc.perform(post("/api/setup")
                        .header("Origin", "https://evil.com")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"admin@example.com","password":"adminPass123",
                                 "displayName":"Admin","organizationName":"Test Org"}
                                """))
                .andExpect(status().isForbidden());
    }

    // ---- MFA verify: cross-origin → 403 (AUD-R11-05) ----

    @Test
    void mfaVerify_crossOrigin_rejectedByCsrfFilter() throws Exception {
        // MFA verify is permitAll() and session-establishing — a valid
        // mfaPendingToken completes authentication and sets cookies.
        // Origin validation must block cross-origin attempts regardless
        // of the body content. The 403 must come from CsrfValidationFilter
        // (Layer 1), not from the controller's token validation.
        mockMvc.perform(post("/api/auth/mfa/verify")
                        .header("Origin", "https://evil.com")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"mfaPendingToken":"fake-token","totpCode":"123456"}
                                """))
                .andExpect(status().isForbidden());
    }

    // ---- OIDC callback: cross-origin → 403 (AUD-R11-05) ----

    @Test
    void oidcCallback_crossOrigin_rejectedByCsrfFilter() throws Exception {
        // OIDC callback is permitAll() and session-establishing — exchanges
        // authorization code for tokens and sets refresh cookie. Origin
        // validation must block cross-origin POST even though the OAuth2
        // state parameter provides additional CSRF protection.
        mockMvc.perform(post("/api/auth/sso/oidc/callback")
                        .header("Origin", "https://evil.com")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"fake-code","state":"fake-state"}
                                """))
                .andExpect(status().isForbidden());
    }

    // ---- SAML exchange: cross-origin → 403 (AUD-R11-05) ----

    @Test
    void samlExchange_crossOrigin_rejectedByCsrfFilter() throws Exception {
        // SAML exchange is permitAll() and session-establishing — exchanges
        // a one-time code for tokens and sets refresh cookie. Origin
        // validation must block cross-origin POST.
        mockMvc.perform(post("/api/auth/sso/saml/exchange")
                        .header("Origin", "https://evil.com")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"exchangeId":"fake-exchange-id"}
                                """))
                .andExpect(status().isForbidden());
    }

    // ---- SAML ACS: cross-origin → allowed (exempt by design) (AUD-R11-05) ----

    @Test
    void samlAcs_crossOrigin_exemptFromOriginValidation() throws Exception {
        // SAML ACS receives cross-origin POST from the Identity Provider —
        // CsrfValidationFilter explicitly exempts this path. The SAMLResponse
        // is validated cryptographically (XML signature + assertion conditions).
        // The endpoint creates a one-time exchange code, not a session directly.
        // AUD-R13-02: Verify the request reaches the SAML handler by asserting
        // the specific error status for a fake SAMLResponse. The handler
        // throws SsoAuthenticationException → 401 Unauthorized for invalid
        // SAML assertions. This proves the CSRF exemption works AND the
        // controller processes the request.
        mockMvc.perform(post("/api/auth/sso/saml/acs")
                        .header("Origin", "https://idp.example.com")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("SAMLResponse", "fake-saml-response")
                        .param("RelayState", "fake-relay-state"))
                .andExpect(result -> {
                    int status = result.getResponse().getStatus();
                    // 401 = SAML handler reached, assertion validation failed (expected).
                    // 400 = handler reached, state validation failed.
                    // Both prove the CSRF filter did not block the request.
                    assertThat(status)
                            .describedAs("SAML ACS must reach the handler (expect 400 or 401, not 403)")
                            .isIn(400, 401);
                })
                // AUD-R14-04: Verify GlobalExceptionHandler produced the response
                // (structured JSON with error field) — not a generic Spring error.
                .andExpect(jsonPath("$.error").exists());
    }

    // ---- Login: cross-origin multipart/form-data → 403 (AUD-R12-04) ----

    @Test
    void login_crossOrigin_multipartFormData_rejectedByCsrfFilter() throws Exception {
        // Classic CSRF vector variant: multipart/form-data POST from evil.com.
        // Origin validation (Layer 1) must block regardless of Content-Type.
        mockMvc.perform(multipart("/api/auth/login")
                        .header("Origin", "https://evil.com"))
                .andExpect(status().isForbidden());
    }

    // ---- OIDC callback: no Origin header → passes through (SameSite defense) (AUD-R12-04) ----

    @Test
    void oidcCallback_noOriginHeader_passesThrough() throws Exception {
        // No Origin or Referer → OriginValidationService returns true (SameSite
        // defense). The request must NOT be blocked by the CSRF filter.
        // AUD-R13-02: Verify the handler is reached by asserting 400 (fake
        // code/state → InvalidSsoStateException).
        // AUD-R14-04: jsonPath proves GlobalExceptionHandler handled the
        // exception — the response is structured JSON, not a generic error.
        mockMvc.perform(post("/api/auth/sso/oidc/callback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"fake-code","state":"fake-state"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").exists());
    }

    // ---- SAML exchange: no Origin header → passes through (SameSite defense) (AUD-R12-04) ----

    @Test
    void samlExchange_noOriginHeader_passesThrough() throws Exception {
        // No Origin header, SameSite=Lax defense. Handler reached →
        // InvalidSsoStateException for fake exchangeId → 400.
        // AUD-R14-04: jsonPath proves GlobalExceptionHandler handled the
        // exception — the response is structured JSON, not a generic error.
        mockMvc.perform(post("/api/auth/sso/saml/exchange")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"exchangeId":"fake-exchange-id"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").exists());
    }

    // ---- CORS preflight: OPTIONS → 403 or no-CORS-headers (AUD-R13-02) ----

    @Test
    void login_crossOrigin_optionsPreflight_noCorsHeaders() throws Exception {
        // A cross-origin XHR triggers a CORS preflight (OPTIONS). Without
        // explicit CORS configuration, Spring returns no Access-Control-Allow-*
        // headers, causing the browser to block the subsequent POST. This test
        // verifies no CORS headers are present, proving CORS is not configured.
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .options("/api/auth/login")
                        .header("Origin", "https://evil.com")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(result -> {
                    String allowOrigin = result.getResponse()
                            .getHeader("Access-Control-Allow-Origin");
                    assertThat(allowOrigin)
                            .describedAs("CORS must not be enabled — no Allow-Origin header")
                            .isNull();
                });
    }
}
