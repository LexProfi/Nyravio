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
import ai.evacortex.nyravio.tenant.TenantProperties;
import ai.evacortex.nyravio.tenant.TenantRepository;
import ai.evacortex.nyravio.tenant.TenantStatus;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth/sso/providers")
public class SsoProvidersController {

    private final FederationProviderService providerService;
    private final TenantProperties tenantProperties;
    private final TenantRepository tenantRepository;

    public SsoProvidersController(FederationProviderService providerService,
                                  TenantProperties tenantProperties,
                                  TenantRepository tenantRepository) {
        this.providerService = providerService;
        this.tenantProperties = tenantProperties;
        this.tenantRepository = tenantRepository;
    }

    @GetMapping
    public ResponseEntity<List<SsoProviderInfo>> listProviders(
            @RequestParam(required = false) String tenantId) {
        String resolvedTenantId = resolveTenant(tenantId);
        List<SsoProviderInfo> providers = providerService.listEnabledProviders(resolvedTenantId)
                .stream()
                .map(SsoProviderInfo::from)
                .toList();
        return ResponseEntity.ok(providers);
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
}
