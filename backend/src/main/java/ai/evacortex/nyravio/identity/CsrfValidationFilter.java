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
 * Validates CSRF protection on state-changing requests for authenticated
 * users. Accepts two mechanisms:
 *
 * <ol>
 *   <li><b>Session-bound HMAC token</b> ({@code X-CSRF-Token} header) —
 *       the primary mechanism, validated against an HMAC of the session ID.</li>
 *   <li><b>Custom header</b> ({@code X-Requested-With: Nyravio}) —
 *       fallback mechanism that provides CSRF protection because browsers
 *       cannot send custom headers cross-origin without CORS preflight.</li>
 * </ol>
 *
 * <p>Unauthenticated endpoints and safe HTTP methods (GET, HEAD, OPTIONS)
 * are exempt.
 *
 * <p><b>Cookie-only endpoints</b> (e.g. {@code /api/auth/refresh},
 * cookie-based logout) bypass this filter because {@code tokenClaims} is
 * null for requests authenticated only by an HttpOnly cookie. Those
 * endpoints apply their own CSRF defense-in-depth:
 * <ul>
 *   <li>SameSite=Lax cookies — browsers block cross-site POST submission;</li>
 *   <li>Origin/Referer validation via {@code OriginValidationService};</li>
 *   <li>Cookie-based logout additionally requires the
 *       {@code X-Requested-With: Nyravio} custom header.</li>
 * </ul>
 */
public class CsrfValidationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(CsrfValidationFilter.class);
    private static final String CSRF_TOKEN_HEADER = "X-CSRF-Token";
    private static final String CUSTOM_CSRF_HEADER = "X-Requested-With";
    private static final String CUSTOM_CSRF_VALUE = "Nyravio";
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");

    private final CsrfTokenService csrfTokenService;

    public CsrfValidationFilter(CsrfTokenService csrfTokenService) {
        this.csrfTokenService = csrfTokenService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        if (SAFE_METHODS.contains(request.getMethod())) {
            chain.doFilter(request, response);
            return;
        }

        TokenClaims claims = (TokenClaims) request.getAttribute("tokenClaims");
        if (claims == null || claims.sessionId() == null) {
            chain.doFilter(request, response);
            return;
        }

        String csrfToken = request.getHeader(CSRF_TOKEN_HEADER);
        if (csrfTokenService.validate(claims.sessionId(), csrfToken)) {
            chain.doFilter(request, response);
            return;
        }

        // Fallback: custom header provides CSRF protection via CORS
        String requestedWith = request.getHeader(CUSTOM_CSRF_HEADER);
        if (CUSTOM_CSRF_VALUE.equals(requestedWith)) {
            chain.doFilter(request, response);
            return;
        }

        log.debug("CSRF validation failed (userId={}, path={})",
                claims.subject(), request.getRequestURI());
        response.sendError(HttpServletResponse.SC_FORBIDDEN, "Invalid or missing CSRF token");
    }
}
