/*
 * Copyright 2026 Aleksandr Listopad
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.tenant;

import ai.evacortex.nyravio.error.TenantResolutionException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Sets the ambient {@link TenantContext} for every request.
 * In single-tenant mode the configured default tenant is used unconditionally.
 * In multi-tenant mode the tenant is resolved from the request header.
 * Context is always cleared in the finally block.
 */
@Component
@Order(10)
public class TenantFilter extends OncePerRequestFilter {

    private final TenantProperties properties;
    private final TenantRepository tenantRepository;

    public TenantFilter(TenantProperties properties, TenantRepository tenantRepository) {
        this.properties = properties;
        this.tenantRepository = tenantRepository;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.startsWith("/actuator/") || path.equals("/favicon.ico");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        try {
            String tenantId = resolveTenant(request);
            TenantContext.set(tenantId);
            chain.doFilter(request, response);
        } finally {
            TenantContext.clear();
        }
    }

    private String resolveTenant(HttpServletRequest request) {
        if (properties.singleTenant()) {
            return properties.defaultId();
        }
        // Multi-tenant: resolve from header (full implementation in future iteration)
        String header = request.getHeader("X-Tenant-Id");
        if (header == null || header.isBlank()) {
            throw new TenantResolutionException("Missing X-Tenant-Id header");
        }
        tenantRepository.findByIdAndStatus(header, TenantStatus.ACTIVE)
                .orElseThrow(() -> new TenantResolutionException("Tenant not found or not active: " + header));
        return header;
    }
}
