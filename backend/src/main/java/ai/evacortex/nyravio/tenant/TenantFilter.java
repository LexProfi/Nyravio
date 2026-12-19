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
package ai.evacortex.nyravio.tenant;

import ai.evacortex.nyravio.error.CorrelationFilter;
import ai.evacortex.nyravio.error.ErrorResponse;
import ai.evacortex.nyravio.error.TenantResolutionException;
import tools.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import org.slf4j.MDC;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Resolves and sets the ambient {@link TenantContext} for every request. */
@Component
// JWT state validation queries the tenant database, so routing must be set
// before Spring Security's servlet filter chain (order -100).
@Order(-101)
public class TenantFilter extends OncePerRequestFilter {

    private final TenantProperties properties;
    private final TenantRepository tenantRepository;
    private final ObjectMapper objectMapper;

    public TenantFilter(TenantProperties properties, TenantRepository tenantRepository,
                        ObjectMapper objectMapper) {
        this.properties = properties;
        this.tenantRepository = tenantRepository;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getServletPath();
        // Infrastructure paths are always tenant-agnostic.
        if (path.startsWith("/actuator/")
                || path.startsWith("/health/")
                || path.equals("/favicon.ico")) {
            return true;
        }
        // In single-tenant mode, auth and setup paths are exempt because
        // the tenant is implicit. In multi-tenant mode every request
        // (including login, refresh, setup, shared links) must carry a
        // tenant header so the system knows which database to route to.
        if (properties.singleTenant()) {
            return path.equals("/api/auth/login")
                    || path.equals("/api/auth/refresh")
                    || path.equals("/api/setup")
                    || path.equals("/api/setup/status")
                    || path.startsWith("/api/shared/");
        }
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        try {
            if (TenantContext.get() == null) {
                String tenantId = resolveTenant(request);
                TenantContext.set(tenantId);
                MDC.put("tenantId", tenantId);
            }
            chain.doFilter(request, response);
        } catch (TenantResolutionException ex) {
            writeErrorResponse(request, response, ex);
        } finally {
            MDC.remove("tenantId");
            TenantContext.clear();
        }
    }

    private String resolveTenant(HttpServletRequest request) {
        if (properties.singleTenant()) {
            return properties.defaultId();
        }
        String header = request.getHeader("X-Tenant-Id");
        if (header == null || header.isBlank()) {
            throw new TenantResolutionException("Missing X-Tenant-Id header");
        }
        if (!TenantProperties.TENANT_ID_PATTERN.matcher(header).matches()) {
            throw new TenantResolutionException("Invalid X-Tenant-Id format");
        }
        tenantRepository.findByIdAndStatus(header, TenantStatus.ACTIVE)
                .orElseThrow(() -> new TenantResolutionException("Tenant not found or not active"));
        return header;
    }

    private void writeErrorResponse(HttpServletRequest request, HttpServletResponse response,
                                    TenantResolutionException ex) throws IOException {
        HttpStatus status = ex.httpStatus();
        String correlationId = (String) request.getAttribute(CorrelationFilter.ATTRIBUTE);
        ErrorResponse body = new ErrorResponse(
                Instant.now(), status.value(), status.getReasonPhrase(),
                ex.getMessage(), request.getRequestURI(), correlationId, null, null);

        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }
}
