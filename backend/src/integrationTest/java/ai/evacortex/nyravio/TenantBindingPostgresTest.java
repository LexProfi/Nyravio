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
package ai.evacortex.nyravio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.evacortex.nyravio.tenant.ActiveTenantResolver;
import ai.evacortex.nyravio.tenant.SingleTenantBootstrap;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantProperties;
import ai.evacortex.nyravio.tenant.TenantRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class TenantBindingPostgresTest extends PostgresIntegrationTestBase {
    @Autowired TenantRepository tenants;
    @Autowired JdbcTemplate jdbc;

    private ActiveTenantResolver restart(boolean single, String configured) {
        var properties = new TenantProperties(single, configured, null);
        var binding = new SingleTenantBootstrap(properties, tenants).bootstrap();
        return new ActiveTenantResolver(binding, tenants);
    }

    @Test
    void existingInstallationKeepsItsIdentityAcrossConfigurationChanges() {
        // PostgreSQL rolls the entire fixture back, including the truncate.
        jdbc.execute("TRUNCATE tenants CASCADE");
        assertThat(restart(true, "original").fromHeader(null)).isEqualTo("original");
        assertThat(restart(true, "original").fromParameter(null)).isEqualTo("original");
        var upgraded = restart(true, "replacement");
        assertThat(upgraded.fromHeader("replacement")).isEqualTo("original");
        assertThat(upgraded.fromParameter(null)).isEqualTo("original");
        assertThat(tenants.findAll()).extracting(Tenant::getId).containsExactly("original");

        tenants.saveAndFlush(new Tenant("second", "Second"));
        assertThatThrownBy(() -> restart(true, "original")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Single-tenant");
        var multi = restart(false, "replacement");
        assertThat(multi.fromHeader("second")).isEqualTo("second");
        assertThat(multi.fromParameter("original")).isEqualTo("original");
        assertThat(tenants.count()).isEqualTo(2);
    }
}
