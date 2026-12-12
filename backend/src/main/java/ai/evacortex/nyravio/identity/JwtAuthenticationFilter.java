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

import ai.evacortex.nyravio.tenant.TenantContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates requests bearing a JWT access token.
 *
 * <p><b>Tenant context:</b> this filter does NOT own the TenantContext
 * lifecycle — that is managed by {@code TenantFilter} which runs before
 * the security chain. When a valid JWT is present, this filter validates
 * that the JWT's tenant claim matches the ambient TenantContext (set from
 * the {@code X-Tenant-Id} header by TenantFilter). A mismatch is treated
 * as an authentication failure. In single-tenant mode, the JWT sets the
 * context if not already present (TenantFilter exempts auth paths).
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(JwtAuthenticationFilter.class);
    private static final String BEARER_PREFIX = "Bearer ";

    private final TokenService tokenService;
    private final AuthenticationStateValidator authValidator;

    public JwtAuthenticationFilter(TokenService tokenService,
                                   AuthenticationStateValidator authValidator) {
        this.tokenService = tokenService;
        this.authValidator = authValidator;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        SecurityContextHolder.clearContext();

        try {
            String header = request.getHeader(HttpHeaders.AUTHORIZATION);
            if (header != null && header.startsWith(BEARER_PREFIX)) {
                String token = header.substring(BEARER_PREFIX.length());
                TokenClaims claims = tokenService.validate(token);
                if (claims != null && claims.tokenType() == TokenType.ACCESS) {
                    AuthenticationResult result = authValidator.validate(claims);
                    if (result == AuthenticationResult.VALID) {
                        // Validate tenant consistency: if TenantFilter already
                        // set the context (multi-tenant mode), the JWT claim
                        // must match. A mismatch means the token was issued for
                        // a different tenant than the request targets.
                        String existing = TenantContext.get();
                        if (existing != null && !existing.equals(claims.tenantId())) {
                            log.warn("JWT tenant '{}' does not match request tenant '{}' — rejecting",
                                    claims.tenantId(), existing);
                        } else {
                            var authorities = List.of(new SimpleGrantedAuthority("ROLE_" + claims.role().name()));
                            var auth = new UsernamePasswordAuthenticationToken(claims.subject(), null, authorities);
                            SecurityContextHolder.getContext().setAuthentication(auth);

                            // In single-tenant mode, TenantFilter skips auth
                            // paths so context may be unset — the JWT provides it
                            if (existing == null) {
                                TenantContext.set(claims.tenantId());
                            }
                            request.setAttribute("tokenClaims", claims);
                        }
                    } else {
                        log.debug("Token rejected: {} (jti={})", result, claims.jti());
                    }
                }
            }
            chain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
            // TenantContext lifecycle is managed by TenantFilter — do not
            // clear here. For paths exempt from TenantFilter (single-tenant
            // auth paths), the context was set by this filter and will be
            // cleared by the next request's TenantFilter or by the servlet
            // container thread recycling.
        }
    }
}
