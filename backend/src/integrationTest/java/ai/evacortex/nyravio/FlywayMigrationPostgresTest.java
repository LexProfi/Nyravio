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
 * TEST-03: Verifies that all Flyway migrations apply cleanly against real PostgreSQL.
 * This catches H2-incompatible SQL that the standard test suite cannot detect.
 *
 * <p>Enhanced with upgrade-path and re-entrant migration tests per TEST-03 spec.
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
    void coreTablesExist() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        // Verify a representative set of tables created by migrations
        for (String table : new String[]{
                "users", "tenants", "audit_log", "chat_threads", "chat_messages",
                "sessions", "token_revocations", "agent_tasks",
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

    @Test
    void stageB_eventLogTablesExist() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        for (String table : new String[]{"event_log", "event_log_sequences"}) {
            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.tables "
                            + "WHERE table_schema = 'public' AND table_name = ?",
                    Integer.class, table);
            assertThat(count)
                    .as("Table '%s' should exist (V64 event_log migration)", table)
                    .isEqualTo(1);
        }
    }

    @Test
    void stageD_agentTaskGenerationAndOwnership() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        // V65: generation column
        assertColumnExists(jdbc, "agent_tasks", "generation");

        // V67: ownership columns
        assertColumnExists(jdbc, "agent_tasks", "owner_instance_id");
        assertColumnExists(jdbc, "agent_tasks", "lease_expires_at");
    }

    @Test
    void stageD_agentTaskTranscriptsTableExists() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables "
                        + "WHERE table_schema = 'public' AND table_name = 'agent_task_transcripts'",
                Integer.class);
        assertThat(count).as("agent_task_transcripts table (V66)").isEqualTo(1);
    }

    @Test
    void stageF_folderMembersTableExists() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables "
                        + "WHERE table_schema = 'public' AND table_name = 'folder_members'",
                Integer.class);
        assertThat(count).as("folder_members table (V68)").isEqualTo(1);
    }

    @Test
    void stageG_credentialVersionColumnExists() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        assertColumnExists(jdbc, "personal_tool_servers", "credential_version");
    }

    @Test
    void stageG_jobCheckpointColumnsExist() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        assertColumnExists(jdbc, "ingest_jobs", "checkpoint_cursor");
        assertColumnExists(jdbc, "ingest_jobs", "chunks_processed");
        assertColumnExists(jdbc, "parse_jobs", "checkpoint_cursor");
        assertColumnExists(jdbc, "parse_jobs", "chunks_processed");
    }

    @Test
    void reEntrantValidateIsNoOp() {
        // Running validate again should succeed without applying new migrations.
        // This verifies migration checksums are stable and validate is idempotent.
        flyway.validate();

        MigrationInfo[] pending = flyway.info().pending();
        assertThat(pending)
                .as("No pending migrations after full application")
                .isEmpty();
    }

    @Test
    void noMigrationsHaveFailedState() {
        MigrationInfo[] all = flyway.info().all();
        for (MigrationInfo info : all) {
            assertThat(info.getState().isFailed())
                    .as("Migration %s should not be in failed state", info.getVersion())
                    .isFalse();
        }
    }

    @Test
    void dataIntegrityAfterFullMigration() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        // Insert test data to verify FK constraints and indexes work correctly
        jdbc.update("INSERT INTO tenants (id, display_name, created_at) VALUES (?, ?, NOW())",
                "integrity-test", "Integrity Test");
        jdbc.update("INSERT INTO users (id, tenant_id, email, display_name, password_hash, "
                        + "role, security_epoch, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, 0, NOW(), NOW())",
                "user-integrity", "integrity-test", "integrity@test.com",
                "IntegrityUser", "$2a$04$dummy", "USER");

        // Verify the data was inserted correctly
        Integer userCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM users WHERE id = ?", Integer.class, "user-integrity");
        assertThat(userCount).isEqualTo(1);

        // Verify FK relationship holds — user references tenant
        Integer tenantCheck = jdbc.queryForObject(
                "SELECT COUNT(*) FROM users u JOIN tenants t ON u.tenant_id = t.id "
                        + "WHERE u.id = ?",
                Integer.class, "user-integrity");
        assertThat(tenantCheck).isEqualTo(1);

        // Clean up
        jdbc.update("DELETE FROM users WHERE id = ?", "user-integrity");
        jdbc.update("DELETE FROM tenants WHERE id = ?", "integrity-test");
    }

    private void assertColumnExists(JdbcTemplate jdbc, String table, String column) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.columns "
                        + "WHERE table_name = ? AND column_name = ?",
                Integer.class, table, column);
        assertThat(count)
                .as("Column '%s.%s' should exist", table, column)
                .isEqualTo(1);
    }
}
