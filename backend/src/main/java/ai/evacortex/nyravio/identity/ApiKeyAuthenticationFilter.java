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
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates requests bearing an API key header.
 *
 * <p><b>Tenant context:</b> validates that the API key's owning tenant
 * matches the ambient TenantContext set by {@code TenantFilter}. In
 * single-tenant mode where TenantFilter skips API paths, the API key
 * provides the tenant identity.
 */
public class ApiKeyAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(ApiKeyAuthenticationFilter.class);
    private static final String API_KEY_HEADER = "X-Api-Key";

    private final ApiKeyService apiKeyService;

    public ApiKeyAuthenticationFilter(ApiKeyService apiKeyService) {
        this.apiKeyService = apiKeyService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String apiKey = request.getHeader(API_KEY_HEADER);

        if (apiKey != null && !apiKey.isBlank()
                && SecurityContextHolder.getContext().getAuthentication() == null) {
            User user = apiKeyService.authenticateByApiKey(apiKey);
            if (user != null) {
                // Validate tenant consistency
                String existing = TenantContext.get();
                if (existing != null && !existing.equals(user.getTenantId())) {
                    log.warn("API key tenant '{}' does not match request tenant '{}' — rejecting",
                            user.getTenantId(), existing);
                } else {
                    var authorities = List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name()));
                    var auth = new UsernamePasswordAuthenticationToken(user.getId(), null, authorities);
                    SecurityContextHolder.getContext().setAuthentication(auth);

                    if (existing == null) {
                        TenantContext.set(user.getTenantId());
                    }

                    Instant expiresAt = user.getApiKeyExpiresAt() != null
                            ? user.getApiKeyExpiresAt() : Instant.MAX;
                    var claims = new TokenClaims(user.getId(), user.getTenantId(),
                            user.getRole(), TokenType.API_KEY, "api-key", expiresAt);
                    request.setAttribute("tokenClaims", claims);

                    log.debug("API key authentication successful (userId={})", user.getId());
                }
            } else {
                log.debug("API key authentication failed");
            }
        }

        chain.doFilter(request, response);
    }
}
