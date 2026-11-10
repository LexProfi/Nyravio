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

import org.flywaydb.core.Flyway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Database migration entry point. Never auto-repairs a deployed schema:
 * migrations must be immutable and checksum drift must fail fast.
 * Manual, audited repair is a separate operator-only maintenance action.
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
}
