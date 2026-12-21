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

import ai.evacortex.nyravio.identity.AuthCookieService;
import ai.evacortex.nyravio.identity.LoginResponse;
import ai.evacortex.nyravio.tenant.ActiveTenantResolver;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.io.IOException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth/sso/saml")
public class SamlController {

    private final SamlService samlService;
    private final AuthCookieService authCookieService;
    private final ActiveTenantResolver tenants;

    public SamlController(SamlService samlService,
                          AuthCookieService authCookieService,
                          ActiveTenantResolver tenants) {
        this.samlService = samlService;
        this.authCookieService = authCookieService;
        this.tenants = tenants;
    }

    @GetMapping("/{providerId}/login")
    public void login(@PathVariable String providerId,
                      @RequestParam(required = false) String tenantId,
                      HttpServletResponse response) throws IOException {
        String resolvedTenantId = tenants.fromParameter(tenantId);
        SamlService.SamlLoginRedirect redirect = samlService.initiateLogin(providerId, resolvedTenantId);
        response.sendRedirect(redirect.redirectUrl());
    }

    @PostMapping("/acs")
    public void acs(@RequestParam("SAMLResponse") String samlResponse,
                    @RequestParam("RelayState") String relayState,
                    HttpServletRequest request,
                    HttpServletResponse response) throws IOException {
        String redirectUrl = samlService.processAcsResponse(
                samlResponse, relayState, request.getRemoteAddr());
        response.sendRedirect(redirectUrl);
    }

    @PostMapping("/exchange")
    public ResponseEntity<LoginResponse> exchange(
            @Valid @RequestBody SsoExchangeRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        LoginResponse loginResponse = samlService.exchange(
                request.exchangeId(), httpRequest.getRemoteAddr());
        authCookieService.setRefreshTokenCookie(httpResponse, loginResponse.refreshToken());
        return ResponseEntity.ok(loginResponse.withoutSecrets());
    }
}
