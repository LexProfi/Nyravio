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

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Unified CSRF protection for all state-changing requests.
 *
 * <p>Safe HTTP methods (GET, HEAD, OPTIONS) are exempt. All other
 * requests are validated in two layers:
 *
 * <ol>
 *   <li><b>Origin validation</b> — if an {@code Origin} or {@code Referer}
 *       header is present, it must match the request's scheme, host and port.
 *       A mismatched origin rejects the request regardless of other defenses.</li>
 *   <li><b>Session-specific CSRF check</b>:
 *       <ul>
 *         <li><i>Authenticated requests</i> (JWT-derived {@code tokenClaims}
 *             present): validated via {@code X-CSRF-Token} HMAC header or
 *             {@code X-Requested-With: Nyravio} custom header.</li>
 *         <li><i>Cookie-only requests</i> ({@code tokenClaims} null, but
 *             refresh cookie present): validated via
 *             {@code X-Requested-With: Nyravio} — browsers cannot send
 *             custom headers cross-origin without CORS preflight.</li>
 *         <li><i>Unauthenticated requests</i> ({@code tokenClaims} null,
 *             no refresh cookie): pass through — no browser-managed
 *             credential to exploit via CSRF.</li>
 *       </ul>
 *   </li>
 * </ol>
 *
 * <p>This filter centralizes all CSRF enforcement. Controllers should
 * not perform additional origin or CSRF header checks.
 */
public class CsrfValidationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(CsrfValidationFilter.class);
    private static final String CSRF_TOKEN_HEADER = "X-CSRF-Token";
    private static final String CUSTOM_CSRF_HEADER = "X-Requested-With";
    private static final String CUSTOM_CSRF_VALUE = "Nyravio";
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");
    // SAML ACS receives cross-origin POST from the Identity Provider. The
    // SAMLResponse is validated cryptographically (XML signature + assertion
    // conditions), which is stronger than Origin header checks. The endpoint
    // is unauthenticated and creates only a one-time exchange code, not a
    // session directly — exempt from Origin validation.
    private static final String SAML_ACS_PATH = "/api/auth/sso/saml/acs";
    // Cookie name from AuthCookieService — checked to determine whether
    // an unauthenticated request carries browser-managed credentials.
    // Note: nyravio_tdt (trusted device cookie) is intentionally NOT
    // checked here — it is not a session credential. It only bypasses
    // MFA during password-based login. A CSRF attack exploiting TDT
    // would still require the victim's password, so it does not grant
    // access to an existing session.
    private static final String REFRESH_COOKIE_NAME = "nyravio_rt";

    private final CsrfTokenService csrfTokenService;
    private final OriginValidationService originValidationService;

    public CsrfValidationFilter(CsrfTokenService csrfTokenService,
                                OriginValidationService originValidationService) {
        this.csrfTokenService = csrfTokenService;
        this.originValidationService = originValidationService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        if (SAFE_METHODS.contains(request.getMethod())) {
            chain.doFilter(request, response);
            return;
        }

        // SAML ACS: cross-origin POST from IdP — exempt from Origin validation.
        String path = request.getServletPath();
        if (path == null || path.isEmpty()) path = request.getRequestURI();
        if (SAML_ACS_PATH.equals(path)) {
            chain.doFilter(request, response);
            return;
        }

        // Layer 1: Origin validation for ALL state-changing requests.
        // If Origin/Referer is present and doesn't match, reject immediately.
        if (!originValidationService.isValidOrigin(request)) {
            log.debug("CSRF rejected: origin mismatch (path={})", request.getRequestURI());
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "Origin validation failed");
            return;
        }

        // Layer 2: Session-specific CSRF check.
        TokenClaims claims = (TokenClaims) request.getAttribute("tokenClaims");

        if (claims != null && claims.sessionId() != null) {
            // Authenticated request — validate HMAC token or custom header.
            String csrfToken = request.getHeader(CSRF_TOKEN_HEADER);
            if (csrfTokenService.validate(claims.sessionId(), csrfToken)) {
                chain.doFilter(request, response);
                return;
            }
            if (CUSTOM_CSRF_VALUE.equals(request.getHeader(CUSTOM_CSRF_HEADER))) {
                chain.doFilter(request, response);
                return;
            }
            log.debug("CSRF validation failed (userId={}, path={})",
                    claims.subject(), request.getRequestURI());
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "Invalid or missing CSRF token");
            return;
        }

        // Cookie-only request (no JWT). CSRF is relevant only if the
        // browser sends the refresh cookie — without it, there is no
        // browser-managed credential to exploit.
        if (hasRefreshCookie(request)) {
            if (CUSTOM_CSRF_VALUE.equals(request.getHeader(CUSTOM_CSRF_HEADER))) {
                chain.doFilter(request, response);
                return;
            }
            log.debug("CSRF rejected: missing X-Requested-With on cookie-authenticated request (path={})",
                    request.getRequestURI());
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "Invalid or missing CSRF token");
            return;
        }

        // No JWT, no refresh cookie — truly unauthenticated request
        // (login, setup, SAML ACS, password reset). Pass through.
        chain.doFilter(request, response);
    }

    private static boolean hasRefreshCookie(HttpServletRequest request) {
        jakarta.servlet.http.Cookie[] cookies = request.getCookies();
        if (cookies == null) return false;
        for (jakarta.servlet.http.Cookie c : cookies) {
            if (REFRESH_COOKIE_NAME.equals(c.getName())) return true;
        }
        return false;
    }
}
