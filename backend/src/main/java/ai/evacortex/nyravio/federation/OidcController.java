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
package ai.evacortex.nyravio.federation;

import ai.evacortex.nyravio.error.TenantResolutionException;
import ai.evacortex.nyravio.identity.IdentityProperties;
import ai.evacortex.nyravio.identity.LoginResponse;
import ai.evacortex.nyravio.tenant.TenantProperties;
import ai.evacortex.nyravio.tenant.TenantRepository;
import ai.evacortex.nyravio.tenant.TenantStatus;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth/sso/oidc")
public class OidcController {

    private final OidcService oidcService;
    private final IdentityProperties identityProperties;
    private final TenantProperties tenantProperties;
    private final TenantRepository tenantRepository;

    public OidcController(OidcService oidcService,
                          IdentityProperties identityProperties,
                          TenantProperties tenantProperties,
                          TenantRepository tenantRepository) {
        this.oidcService = oidcService;
        this.identityProperties = identityProperties;
        this.tenantProperties = tenantProperties;
        this.tenantRepository = tenantRepository;
    }

    @GetMapping("/{providerId}/authorize")
    public ResponseEntity<OidcAuthorizeResponse> authorize(
            @PathVariable String providerId,
            @RequestParam String redirectUri,
            @RequestParam(required = false) String tenantId) {
        String resolvedTenantId = resolveTenant(tenantId);
        OidcAuthorizeResponse response = oidcService.authorize(providerId, resolvedTenantId, redirectUri);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/callback")
    public ResponseEntity<LoginResponse> callback(
            @Valid @RequestBody OidcCallbackRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        LoginResponse response = oidcService.callback(
                request.code(), request.state(), httpRequest.getRemoteAddr());
        setRefreshTokenCookie(httpResponse, response.refreshToken(),
                identityProperties.refreshTokenSeconds());
        return ResponseEntity.ok(response.withoutSecrets());
    }

    private String resolveTenant(String tenantParam) {
        if (tenantProperties.singleTenant()) {
            return tenantProperties.defaultId();
        }
        if (tenantParam == null || tenantParam.isBlank()) {
            throw new TenantResolutionException("Missing tenantId parameter");
        }
        if (!TenantProperties.TENANT_ID_PATTERN.matcher(tenantParam).matches()) {
            throw new TenantResolutionException("Invalid tenantId format");
        }
        tenantRepository.findByIdAndStatus(tenantParam, TenantStatus.ACTIVE)
                .orElseThrow(() -> new TenantResolutionException("Tenant not found or not active"));
        return tenantParam;
    }

    private static void setRefreshTokenCookie(HttpServletResponse response, String token, long maxAgeSeconds) {
        Cookie cookie = new Cookie("nyravio_rt", token);
        cookie.setHttpOnly(true);
        cookie.setSecure(true);
        cookie.setPath("/api/auth");
        cookie.setMaxAge((int) maxAgeSeconds);
        cookie.setAttribute("SameSite", "Lax");
        response.addCookie(cookie);
    }
}
