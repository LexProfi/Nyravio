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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

@ExtendWith(MockitoExtension.class)
class CsrfValidationFilterTest {

    @Mock
    private CsrfTokenService csrfTokenService;

    @Mock
    private OriginValidationService originValidationService;

    @Mock
    private FilterChain filterChain;

    private CsrfValidationFilter filter;
    private MockHttpServletRequest request;
    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() {
        filter = new CsrfValidationFilter(csrfTokenService, originValidationService);
        request = new MockHttpServletRequest();
        response = new MockHttpServletResponse();
    }

    // --- Safe methods bypass all checks ---

    @Test
    void getRequestPassesThrough() throws Exception {
        request.setMethod("GET");

        filter.doFilterInternal(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void headRequestPassesThrough() throws Exception {
        request.setMethod("HEAD");

        filter.doFilterInternal(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
    }

    @Test
    void optionsRequestPassesThrough() throws Exception {
        request.setMethod("OPTIONS");

        filter.doFilterInternal(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
    }

    // --- Layer 1: Origin validation ---

    @Test
    void rejectsPostWithMismatchedOrigin() throws Exception {
        request.setMethod("POST");
        when(originValidationService.isValidOrigin(request)).thenReturn(false);

        filter.doFilterInternal(request, response, filterChain);

        assertThat(response.getStatus()).isEqualTo(403);
        verify(filterChain, never()).doFilter(any(), any());
    }

    @Test
    void rejectsPutWithMismatchedOrigin() throws Exception {
        request.setMethod("PUT");
        when(originValidationService.isValidOrigin(request)).thenReturn(false);

        filter.doFilterInternal(request, response, filterChain);

        assertThat(response.getStatus()).isEqualTo(403);
        verify(filterChain, never()).doFilter(any(), any());
    }

    @Test
    void rejectsDeleteWithMismatchedOrigin() throws Exception {
        request.setMethod("DELETE");
        when(originValidationService.isValidOrigin(request)).thenReturn(false);

        filter.doFilterInternal(request, response, filterChain);

        assertThat(response.getStatus()).isEqualTo(403);
        verify(filterChain, never()).doFilter(any(), any());
    }

    // --- Layer 2: Authenticated requests (JWT present) ---

    @Test
    void authenticatedPostWithValidCsrfTokenPasses() throws Exception {
        request.setMethod("POST");
        when(originValidationService.isValidOrigin(request)).thenReturn(true);
        setTokenClaims("user-1", "session-1");
        request.addHeader("X-CSRF-Token", "valid-token");
        when(csrfTokenService.validate("session-1", "valid-token")).thenReturn(true);

        filter.doFilterInternal(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void authenticatedPostWithXRequestedWithPasses() throws Exception {
        request.setMethod("POST");
        when(originValidationService.isValidOrigin(request)).thenReturn(true);
        setTokenClaims("user-1", "session-1");
        when(csrfTokenService.validate(eq("session-1"), any())).thenReturn(false);
        request.addHeader("X-Requested-With", "Nyravio");

        filter.doFilterInternal(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
    }

    @Test
    void authenticatedPostWithoutCsrfOrCustomHeaderRejected() throws Exception {
        request.setMethod("POST");
        when(originValidationService.isValidOrigin(request)).thenReturn(true);
        setTokenClaims("user-1", "session-1");
        when(csrfTokenService.validate(eq("session-1"), any())).thenReturn(false);

        filter.doFilterInternal(request, response, filterChain);

        assertThat(response.getStatus()).isEqualTo(403);
        verify(filterChain, never()).doFilter(any(), any());
    }

    @Test
    void authenticatedPostWithInvalidCsrfTokenAndNoFallbackRejected() throws Exception {
        request.setMethod("POST");
        when(originValidationService.isValidOrigin(request)).thenReturn(true);
        setTokenClaims("user-1", "session-1");
        request.addHeader("X-CSRF-Token", "invalid-token");
        when(csrfTokenService.validate("session-1", "invalid-token")).thenReturn(false);

        filter.doFilterInternal(request, response, filterChain);

        assertThat(response.getStatus()).isEqualTo(403);
        verify(filterChain, never()).doFilter(any(), any());
    }

    @Test
    void authenticatedPostWithWrongCustomHeaderValueRejected() throws Exception {
        request.setMethod("POST");
        when(originValidationService.isValidOrigin(request)).thenReturn(true);
        setTokenClaims("user-1", "session-1");
        when(csrfTokenService.validate(eq("session-1"), any())).thenReturn(false);
        request.addHeader("X-Requested-With", "XMLHttpRequest");

        filter.doFilterInternal(request, response, filterChain);

        assertThat(response.getStatus()).isEqualTo(403);
        verify(filterChain, never()).doFilter(any(), any());
    }

    // --- Layer 2: Cookie-only requests (no JWT, refresh cookie present) ---

    @Test
    void cookieOnlyPostWithXRequestedWithPasses() throws Exception {
        request.setMethod("POST");
        when(originValidationService.isValidOrigin(request)).thenReturn(true);
        request.setCookies(new Cookie("nyravio_rt", "some-refresh-token"));
        request.addHeader("X-Requested-With", "Nyravio");

        filter.doFilterInternal(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
    }

    @Test
    void cookieOnlyPostWithoutXRequestedWithRejected() throws Exception {
        request.setMethod("POST");
        when(originValidationService.isValidOrigin(request)).thenReturn(true);
        request.setCookies(new Cookie("nyravio_rt", "some-refresh-token"));

        filter.doFilterInternal(request, response, filterChain);

        assertThat(response.getStatus()).isEqualTo(403);
        verify(filterChain, never()).doFilter(any(), any());
    }

    @Test
    void cookieOnlyPostWithWrongCustomHeaderValueRejected() throws Exception {
        request.setMethod("POST");
        when(originValidationService.isValidOrigin(request)).thenReturn(true);
        request.setCookies(new Cookie("nyravio_rt", "some-refresh-token"));
        request.addHeader("X-Requested-With", "XMLHttpRequest");

        filter.doFilterInternal(request, response, filterChain);

        assertThat(response.getStatus()).isEqualTo(403);
        verify(filterChain, never()).doFilter(any(), any());
    }

    // --- Truly unauthenticated (no JWT, no refresh cookie) ---

    @Test
    void unauthenticatedPostWithValidOriginPassesThrough() throws Exception {
        request.setMethod("POST");
        when(originValidationService.isValidOrigin(request)).thenReturn(true);

        filter.doFilterInternal(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void unauthenticatedPostWithUnrelatedCookiesPassesThrough() throws Exception {
        request.setMethod("POST");
        when(originValidationService.isValidOrigin(request)).thenReturn(true);
        request.setCookies(new Cookie("theme", "dark"), new Cookie("lang", "en"));

        filter.doFilterInternal(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
    }

    // --- PATCH and DELETE methods ---

    @Test
    void authenticatedPatchWithCsrfTokenPasses() throws Exception {
        request.setMethod("PATCH");
        when(originValidationService.isValidOrigin(request)).thenReturn(true);
        setTokenClaims("user-1", "session-1");
        request.addHeader("X-CSRF-Token", "valid-token");
        when(csrfTokenService.validate("session-1", "valid-token")).thenReturn(true);

        filter.doFilterInternal(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
    }

    @Test
    void authenticatedDeleteWithXRequestedWithPasses() throws Exception {
        request.setMethod("DELETE");
        when(originValidationService.isValidOrigin(request)).thenReturn(true);
        setTokenClaims("user-1", "session-1");
        when(csrfTokenService.validate(eq("session-1"), any())).thenReturn(false);
        request.addHeader("X-Requested-With", "Nyravio");

        filter.doFilterInternal(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
    }

    // --- Edge cases ---

    @Test
    void authenticatedRequestWithNullSessionIdTreatedAsUnauthenticated() throws Exception {
        request.setMethod("POST");
        when(originValidationService.isValidOrigin(request)).thenReturn(true);
        // TokenClaims present but sessionId is null
        var claims = new TokenClaims("user-1", "default", Role.USER,
                TokenType.ACCESS, "jti-1", Instant.now().plusSeconds(3600), 0L, null);
        request.setAttribute("tokenClaims", claims);

        filter.doFilterInternal(request, response, filterChain);

        // Falls through to unauthenticated path (no cookie either) → passes
        verify(filterChain).doFilter(request, response);
    }

    @Test
    void cookieOnlyWithNullCookieArrayPassesThrough() throws Exception {
        request.setMethod("POST");
        when(originValidationService.isValidOrigin(request)).thenReturn(true);
        // MockHttpServletRequest returns null for getCookies() by default

        filter.doFilterInternal(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
    }

    private void setTokenClaims(String userId, String sessionId) {
        var claims = new TokenClaims(userId, "default", Role.USER,
                TokenType.ACCESS, "jti-1", Instant.now().plusSeconds(3600), 0L, sessionId);
        request.setAttribute("tokenClaims", claims);
    }
}
