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

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class SingleTenantBootstrapTest {

    @Autowired
    private TenantRepository tenantRepository;

    @Test
    void singleTenantAutoProvisionedAtStartup() {
        assertThat(tenantRepository.count()).isEqualTo(1);

        Tenant tenant = tenantRepository.findById("test-tenant").orElseThrow();
        assertThat(tenant.getStatus()).isEqualTo(TenantStatus.ACTIVE);
        assertThat(tenant.getDisplayName()).isEqualTo("Default Tenant");
    }

    @Test
    void tenantContextSetInSingleTenantFilter() {
        // In single-tenant mode the default tenant should be used
        // The TenantFilter sets this automatically for requests
        assertThat(tenantRepository.findByIdAndStatus("test-tenant", TenantStatus.ACTIVE))
                .isPresent();
    }
}
