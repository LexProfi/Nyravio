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
package ai.evacortex.nyravio.config;

import ai.evacortex.nyravio.secret.SecretResolutionService;
import ai.evacortex.nyravio.tenant.TenantDataSourceRegistry;
import ai.evacortex.nyravio.tenant.TenantProperties;
import ai.evacortex.nyravio.tenant.TenantRoutingDataSource;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.flyway.autoconfigure.FlywayDataSource;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * Multi-tenant DataSource configuration.
 *
 * <p>Activated only when {@code nyravio.tenant.single-tenant=false}.
 * In single-tenant mode Spring Boot auto-configuration provides a single
 * DataSource with no routing overhead.
 *
 * <p>When active, this configuration creates:
 * <ul>
 *   <li>{@code controlPlaneDataSource} — fixed pool for the control-plane
 *       database (tenant registry, admin config, pre-auth lookups). Also
 *       designated as the {@link FlywayDataSource} so that the standard
 *       Spring Boot Flyway auto-configuration migrates the control-plane
 *       schema.</li>
 *   <li>{@code dataSource} (primary) — {@link TenantRoutingDataSource} that
 *       routes connections based on the ambient {@code TenantContext}. Null
 *       context routes to the control-plane; set context routes to the
 *       per-tenant database.</li>
 * </ul>
 */
@Configuration
@ConditionalOnProperty(name = "nyravio.tenant.single-tenant", havingValue = "false")
class DataSourceConfig {

    @Bean("controlPlaneDataSource")
    @FlywayDataSource
    DataSource controlPlaneDataSource(DataSourceProperties dsProps) {
        return dsProps.initializeDataSourceBuilder().build();
    }

    @Bean
    TenantDataSourceRegistry tenantDataSourceRegistry(
            @Qualifier("controlPlaneDataSource") DataSource controlPlane,
            TenantProperties tenantProperties,
            SecretResolutionService secretService) {
        return new TenantDataSourceRegistry(controlPlane, tenantProperties, secretService);
    }

    @Bean
    @Primary
    DataSource dataSource(TenantDataSourceRegistry registry,
                          @Qualifier("controlPlaneDataSource") DataSource controlPlane) {
        return new TenantRoutingDataSource(registry, controlPlane);
    }
}
