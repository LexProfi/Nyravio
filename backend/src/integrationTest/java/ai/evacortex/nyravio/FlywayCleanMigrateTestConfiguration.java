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

import org.flywaydb.core.Flyway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;

/**
 * Overrides the production {@code FlywayMigrationStrategy} for integration tests
 * running against a persistent CI PostgreSQL database. Performs {@code clean()}
 * before {@code migrate()} to handle migration evolution (type changes, removals).
 */
@Configuration
@Profile("postgres")
class FlywayCleanMigrateTestConfiguration {

    private static final Logger log =
            LoggerFactory.getLogger(FlywayCleanMigrateTestConfiguration.class);

    @Bean
    @Primary
    FlywayMigrationStrategy cleanAndMigrate() {
        return (Flyway flyway) -> {
            log.info("Integration test: cleaning database before migration");
            flyway.clean();
            flyway.migrate();
        };
    }
}
