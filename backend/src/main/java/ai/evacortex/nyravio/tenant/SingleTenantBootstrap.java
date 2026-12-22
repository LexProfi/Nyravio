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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class SingleTenantBootstrap {
    private static final Logger log = LoggerFactory.getLogger(SingleTenantBootstrap.class);
    private final TenantProperties properties;
    private final TenantRepository tenantRepository;

    public SingleTenantBootstrap(TenantProperties properties, TenantRepository tenantRepository) {
        this.properties = properties;
        this.tenantRepository = tenantRepository;
    }

    // Consumers, including Setup, must see the same binding before accepting requests.
    @Bean
    public TenantBinding bootstrap() {
        String configured = properties.defaultId();
        if (!properties.singleTenant()) {
            return new TenantBinding(false, configured);
        }

        var existing = tenantRepository.findFirst2ByOrderByIdAsc();
        if (existing.size() > 1) {
            throw new IllegalStateException("Single-tenant mode requires at most one tenant. "
                    + "Check the database connection and nyravio.tenant.single-tenant.");
        }
        if (existing.isEmpty()) {
            tenantRepository.save(new Tenant(configured, "Default Tenant"));
            log.info("Single-tenant mode: auto-provisioned tenant '{}'", configured);
            return new TenantBinding(true, configured);
        }

        String installed = existing.getFirst().getId();
        if (!installed.equals(configured)) {
            log.warn("Single-tenant mode: using the existing tenant. "
                    + "nyravio.tenant.default-id only applies to an empty installation.");
        }
        return new TenantBinding(true, installed);
    }
}
