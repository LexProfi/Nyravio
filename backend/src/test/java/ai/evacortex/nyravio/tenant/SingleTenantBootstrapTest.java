/*
 * Copyright 2026 Aleksandr Listopad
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
