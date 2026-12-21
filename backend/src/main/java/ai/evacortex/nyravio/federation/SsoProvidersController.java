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

import ai.evacortex.nyravio.tenant.ActiveTenantResolver;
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
    private final ActiveTenantResolver tenants;

    public SsoProvidersController(FederationProviderService providerService,
                                  ActiveTenantResolver tenants) {
        this.providerService = providerService;
        this.tenants = tenants;
    }

    @GetMapping
    public ResponseEntity<List<SsoProviderInfo>> listProviders(
            @RequestParam(required = false) String tenantId) {
        String resolvedTenantId = tenants.fromParameter(tenantId);
        List<SsoProviderInfo> providers = providerService.listEnabledProviders(resolvedTenantId)
                .stream()
                .map(SsoProviderInfo::from)
                .toList();
        return ResponseEntity.ok(providers);
    }
}
