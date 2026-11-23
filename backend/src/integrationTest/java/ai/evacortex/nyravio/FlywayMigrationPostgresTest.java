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

import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Verifies that all Flyway migrations apply cleanly against real PostgreSQL.
 * This catches H2-incompatible SQL that the standard test suite cannot detect.
 */
class FlywayMigrationPostgresTest extends PostgresIntegrationTestBase {

    @Autowired
    private Flyway flyway;

    @Autowired
    private DataSource dataSource;

    @Test
    void allMigrationsApplySuccessfully() {
        MigrationInfo[] applied = flyway.info().applied();
        assertThat(applied)
                .as("At least 60 Flyway migrations should be applied")
                .hasSizeGreaterThanOrEqualTo(60);

        for (MigrationInfo info : applied) {
            assertThat(info.getState().isApplied())
                    .as("Migration %s should be in applied state", info.getVersion())
                    .isTrue();
        }
    }

    @Test
    void coreTablExist() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        // Verify a representative set of tables created by migrations
        for (String table : new String[]{
                "users", "tenants", "audit_log", "chat_threads", "chat_messages",
                "user_sessions", "token_revocations", "agent_tasks",
                "registered_models", "user_preferences"}) {
            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.tables "
                            + "WHERE table_schema = 'public' AND table_name = ?",
                    Integer.class, table);
            assertThat(count)
                    .as("Table '%s' should exist in the public schema", table)
                    .isEqualTo(1);
        }
    }

    @Test
    void securityEpochColumnExists() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.columns "
                        + "WHERE table_name = 'users' AND column_name = 'security_epoch'",
                Integer.class);
        assertThat(count).as("users.security_epoch column (V62)").isEqualTo(1);
    }
}
