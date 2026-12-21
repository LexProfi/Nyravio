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

import ai.evacortex.nyravio.error.TenantResolutionException;
import org.springframework.stereotype.Service;

@Service
public class ActiveTenantResolver {
    private final TenantProperties properties;
    private final TenantRepository tenants;

    public ActiveTenantResolver(TenantProperties properties, TenantRepository tenants) {
        this.properties = properties;
        this.tenants = tenants;
    }

    public String fromHeader(String header) {
        return resolve(header, "Missing X-Tenant-Id header", "Invalid X-Tenant-Id format");
    }

    public String fromParameter(String parameter) {
        return resolve(parameter, "Missing tenantId parameter", "Invalid tenantId format");
    }

    private String resolve(String id, String missing, String invalid) {
        if (properties.singleTenant()) return properties.defaultId();
        if (id == null || id.isBlank()) throw new TenantResolutionException(missing);
        if (!TenantProperties.TENANT_ID_PATTERN.matcher(id).matches()) {
            throw new TenantResolutionException(invalid);
        }
        // Only reuse an active lookup made by the filter for this exact tenant.
        if (!TenantContext.isVerified(id)) {
            tenants.findByIdAndStatus(id, TenantStatus.ACTIVE)
                    .orElseThrow(() -> new TenantResolutionException("Tenant not found or not active"));
        }
        return id;
    }
}
