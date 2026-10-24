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
 * Runs {@code flyway repair} before every migration to reconcile checksum
 * mismatches caused by past edits to already-applied migration files.
 * <p>
 * {@code repair()} is a safe, idempotent operation — it only updates the
 * metadata in {@code flyway_schema_history} (checksums, descriptions) and
 * marks missing migrations as deleted. It never touches actual schema objects.
 */
@Configuration
class FlywayRepairConfiguration {

    private static final Logger log = LoggerFactory.getLogger(FlywayRepairConfiguration.class);

    @Bean
    FlywayMigrationStrategy repairThenMigrate() {
        return (Flyway flyway) -> {
            log.info("Running Flyway repair to reconcile migration checksums");
            flyway.repair();
            flyway.migrate();
        };
    }
}
