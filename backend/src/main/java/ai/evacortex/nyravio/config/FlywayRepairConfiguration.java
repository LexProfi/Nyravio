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
import ai.evacortex.nyravio.tenant.MultiTenantFlywayRunner;
import java.util.List;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;

/**
 * Database migration entry point. Never auto-repairs a deployed schema:
 * migrations must be immutable and checksum drift must fail fast.
 * Manual, audited repair is a separate operator-only maintenance action.
 *
 * <p>In multi-tenant mode, additionally creates a {@link MultiTenantFlywayRunner}
 * that migrates each active tenant database at startup.
 */
@Configuration
class FlywayRepairConfiguration {

    private static final Logger log = LoggerFactory.getLogger(FlywayRepairConfiguration.class);

    @Bean
    FlywayMigrationStrategy repairThenMigrate() {
        return (Flyway flyway) -> {
            // Flyway validates applied migrations during migrate(), before
            // applying any pending migrations. A separate validate() here would
            // reject every new migration as pending and prevent application startup.
            log.info("Migrating and validating schema; repair is never automatic");
            flyway.migrate();
            flyway.validate();
        };
    }

    // ── Multi-tenant Flyway support ─────────────────────────────────────

    @Configuration
    @ConditionalOnProperty(name = "nyravio.tenant.single-tenant", havingValue = "false")
    static class MultiTenantFlywayConfig {

        private final MultiTenantFlywayRunner runner;

        MultiTenantFlywayConfig(
                @Qualifier("controlPlaneDataSource") DataSource controlPlane,
                SecretResolutionService secretService,
                Flyway flyway) {
            String[] locations = java.util.Arrays.stream(
                    flyway.getConfiguration().getLocations())
                    .map(loc -> loc.getDescriptor())
                    .toArray(String[]::new);
            this.runner = new MultiTenantFlywayRunner(controlPlane, secretService, locations);
        }

        @Bean
        MultiTenantFlywayRunner multiTenantFlywayRunner() {
            return runner;
        }

        @EventListener(ApplicationReadyEvent.class)
        @Order(0)
        void migrateTenantDatabases() {
            List<String> failures = runner.migrateAll();
            if (!failures.isEmpty()) {
                log.warn("Tenant database migration failed for: {}", failures);
            }
        }
    }
}
