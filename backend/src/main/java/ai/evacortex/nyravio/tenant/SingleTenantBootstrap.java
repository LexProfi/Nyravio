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
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * In single-tenant mode, auto-provisions the default tenant at startup
 * if none exists. Refuses to start if more than one tenant is present.
 */
@Component
public class SingleTenantBootstrap {

    private static final Logger log = LoggerFactory.getLogger(SingleTenantBootstrap.class);

    private final TenantProperties properties;
    private final TenantRepository tenantRepository;

    public SingleTenantBootstrap(TenantProperties properties, TenantRepository tenantRepository) {
        this.properties = properties;
        this.tenantRepository = tenantRepository;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Order(1)
    public void bootstrap() {
        if (!properties.singleTenant()) {
            return;
        }

        long count = tenantRepository.count();
        if (count > 1) {
            throw new IllegalStateException(
                    "Single-tenant mode requires 0 or 1 tenants but found " + count);
        }

        if (count == 0) {
            Tenant tenant = new Tenant(properties.defaultId(), "Default Tenant");
            tenantRepository.save(tenant);
            log.info("Single-tenant mode: auto-provisioned tenant '{}'", properties.defaultId());
        } else {
            log.info("Single-tenant mode: using existing tenant");
        }
    }
}
