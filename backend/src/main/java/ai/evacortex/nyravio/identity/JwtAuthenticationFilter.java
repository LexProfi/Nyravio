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

public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(JwtAuthenticationFilter.class);
    private static final String BEARER_PREFIX = "Bearer ";

    private final TokenService tokenService;
    private final TokenRevocationCacheService revocationCache;
    private final SecurityEpochCacheService epochCache;

    public JwtAuthenticationFilter(TokenService tokenService,
                                   TokenRevocationCacheService revocationCache,
                                   SecurityEpochCacheService epochCache) {
        this.tokenService = tokenService;
        this.revocationCache = revocationCache;
        this.epochCache = epochCache;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        SecurityContextHolder.clearContext();
        TenantContext.clear();

        try {
            String header = request.getHeader(HttpHeaders.AUTHORIZATION);
            if (header != null && header.startsWith(BEARER_PREFIX)) {
                String token = header.substring(BEARER_PREFIX.length());
                TokenClaims claims = tokenService.validate(token);
                if (claims != null && claims.tokenType() == TokenType.ACCESS) {
                    if (revocationCache.isRevoked(claims.jti())) {
                        log.debug("Token rejected: revoked (jti={})", claims.jti());
                    } else if (!epochCache.isEpochCurrent(claims.subject(), claims.securityEpoch())) {
                        log.debug("Token rejected: stale security epoch (userId={})", claims.subject());
                    } else {
                        var authorities = List.of(new SimpleGrantedAuthority("ROLE_" + claims.role().name()));
                        var auth = new UsernamePasswordAuthenticationToken(claims.subject(), null, authorities);
                        SecurityContextHolder.getContext().setAuthentication(auth);
                        TenantContext.set(claims.tenantId());

                        request.setAttribute("tokenClaims", claims);
                    }
                }
            }
            chain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
            TenantContext.clear();
        }
    }
}
