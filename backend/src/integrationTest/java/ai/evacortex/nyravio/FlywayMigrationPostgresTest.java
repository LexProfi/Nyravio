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

import java.util.UUID;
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

    /**
     * TEST-04: Upgrade from V62 (pre event-log) to current version with
     * populated legacy data. Verifies data preservation, new table creation,
     * V71 owner backfill from JSON, and post-upgrade validation.
     */
    @Test
    void upgradeFromV62PreservesExistingData() {
        String schema = "upg_v62_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        try {
            jdbc.execute("CREATE SCHEMA " + schema);

            // Phase 1: Migrate to V62 (pre event-log, pre folder-members-owner)
            Flyway.configure()
                    .dataSource(dataSource)
                    .defaultSchema(schema)
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .target("62")
                    .cleanDisabled(true)
                    .load()
                    .migrate();

            // Phase 2: Seed representative legacy data at V62 schema level
            jdbc.update("INSERT INTO " + schema + ".tenants "
                    + "(id, display_name, created_at) VALUES (?, ?, NOW())",
                    "legacy-t", "Legacy Tenant");
            jdbc.update("INSERT INTO " + schema + ".users "
                    + "(id, tenant_id, email, display_name, password_hash, role, "
                    + "security_epoch, created_at, updated_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?, 0, NOW(), NOW())",
                    "legacy-u", "legacy-t", "legacy@test.com",
                    "LegacyUser", "$2a$04$dummy", "USER");
            jdbc.update("INSERT INTO " + schema + ".sessions "
                    + "(id, user_id, tenant_id, refresh_token_jti, access_token_jti, "
                    + "user_agent, ip_address, created_at, last_active_at, expires_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, NOW(), NOW(), "
                    + "NOW() + INTERVAL '1 hour')",
                    "legacy-s", "legacy-u", "legacy-t",
                    "r-leg", "a-leg", "test-agent", "127.0.0.1");

            // Seed a folder with JSON items to test V71 backfill
            jdbc.update("INSERT INTO " + schema + ".folders "
                    + "(id, tenant_id, owner_id, name, items, created_at, updated_at) "
                    + "VALUES (?, ?, ?, ?, ?::text, NOW(), NOW())",
                    "legacy-f", "legacy-t", "legacy-u", "My Folder",
                    "[{\"id\":\"thread-1\",\"type\":\"thread\"}]");

            // Phase 3: Upgrade to current version (V64-V74 applied incrementally)
            Flyway upgrader = Flyway.configure()
                    .dataSource(dataSource)
                    .defaultSchema(schema)
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .cleanDisabled(true)
                    .load();
            upgrader.migrate();

            // Phase 4: Verify legacy data survived the upgrade
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM " + schema + ".users WHERE id = ?",
                    Integer.class, "legacy-u"))
                    .as("Legacy user must survive upgrade").isEqualTo(1);

            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM " + schema + ".sessions WHERE id = ?",
                    Integer.class, "legacy-s"))
                    .as("Legacy session must survive upgrade").isEqualTo(1);

            assertThat(jdbc.queryForObject(
                    "SELECT security_epoch FROM " + schema + ".users WHERE id = ?",
                    Long.class, "legacy-u"))
                    .as("Security epoch must be preserved").isEqualTo(0L);

            // New tables created by V64-V74
            for (String table : new String[]{
                    "event_log", "event_log_sequences", "agent_task_transcripts",
                    "folder_members"}) {
                assertSchemaTableExists(jdbc, schema, table);
            }

            // New columns created by V65-V74
            assertSchemaColumnExists(jdbc, schema, "agent_tasks", "generation");
            assertSchemaColumnExists(jdbc, schema, "agent_tasks", "owner_instance_id");
            assertSchemaColumnExists(jdbc, schema, "folder_members", "owner_id");
            assertSchemaColumnExists(jdbc, schema, "folder_members", "position");

            // V71 backfill: folder_members populated from folders.items JSON
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM " + schema + ".folder_members "
                    + "WHERE folder_id = ? AND item_id = ?",
                    Integer.class, "legacy-f", "thread-1"))
                    .as("V71 must backfill folder_members from JSON").isEqualTo(1);

            // V71 backfill: owner_id populated from folders.owner_id
            assertThat(jdbc.queryForObject(
                    "SELECT owner_id FROM " + schema + ".folder_members "
                    + "WHERE folder_id = ? AND item_id = ?",
                    String.class, "legacy-f", "thread-1"))
                    .as("V71 must set owner_id from folder").isEqualTo("legacy-u");

            // Phase 5: Repeated validation passes (idempotent)
            upgrader.validate();
            assertThat(upgrader.info().pending())
                    .as("No pending migrations after upgrade").isEmpty();

        } finally {
            jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    /**
     * TEST-04: Partially migrated state — upgrade from V68 (folder_members
     * exists without owner_id) to current version. Verifies V71 handles
     * pre-existing folder_members rows.
     */
    @Test
    void upgradeFromV68ToCurrentCompletesCleanly() {
        String schema = "upg_v68_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        try {
            jdbc.execute("CREATE SCHEMA " + schema);

            // Migrate to V68 (folder_members exists, no owner_id yet)
            Flyway.configure()
                    .dataSource(dataSource)
                    .defaultSchema(schema)
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .target("68")
                    .cleanDisabled(true)
                    .load()
                    .migrate();

            // Seed folder and direct folder_members rows at V68 level
            jdbc.update("INSERT INTO " + schema + ".tenants "
                    + "(id, display_name, created_at) VALUES (?, ?, NOW())",
                    "partial-t", "Partial Tenant");
            jdbc.update("INSERT INTO " + schema + ".users "
                    + "(id, tenant_id, email, display_name, password_hash, role, "
                    + "security_epoch, created_at, updated_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?, 0, NOW(), NOW())",
                    "partial-u", "partial-t", "partial@test.com",
                    "PartialUser", "$2a$04$dummy", "USER");
            jdbc.update("INSERT INTO " + schema + ".folders "
                    + "(id, tenant_id, owner_id, name, created_at, updated_at) "
                    + "VALUES (?, ?, ?, ?, NOW(), NOW())",
                    "partial-f", "partial-t", "partial-u", "Half Migrated");

            // Insert a folder_member at V68 level (no owner_id column yet)
            jdbc.update("INSERT INTO " + schema + ".folder_members "
                    + "(folder_id, item_id, item_type, tenant_id, added_at) "
                    + "VALUES (?, ?, ?, ?, NOW())",
                    "partial-f", "thread-mid", "thread", "partial-t");

            // Complete migration (V69-V74 including V71 backfill)
            Flyway upgrader = Flyway.configure()
                    .dataSource(dataSource)
                    .defaultSchema(schema)
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .cleanDisabled(true)
                    .load();
            upgrader.migrate();

            // V71 must have backfilled owner_id from folder.owner_id
            assertThat(jdbc.queryForObject(
                    "SELECT owner_id FROM " + schema + ".folder_members "
                    + "WHERE folder_id = ? AND item_id = ?",
                    String.class, "partial-f", "thread-mid"))
                    .as("V71 must backfill owner_id on pre-existing folder_members rows")
                    .isEqualTo("partial-u");

            // V74: position column should exist and be initialized
            assertThat(jdbc.queryForObject(
                    "SELECT position FROM " + schema + ".folder_members "
                    + "WHERE folder_id = ? AND item_id = ?",
                    Integer.class, "partial-f", "thread-mid"))
                    .as("V74 must initialize position on existing rows")
                    .isNotNull();

            // No pending migrations
            assertThat(upgrader.info().pending()).isEmpty();

        } finally {
            jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    @Test
    void upgradesBinaryMemoryVectorsWithoutChangingSpaceOrVersion() {
        String schema = "memory_" + UUID.randomUUID().toString().replace("-", "");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        try {
            Flyway.configure().dataSource(dataSource).defaultSchema(schema).schemas(schema)
                    .target("89").load().migrate();
            jdbc.execute("INSERT INTO " + schema + ".memory_fact_vectors "
                    + "(fact_id,tenant_id,embedding,model_id,dimensions,fact_version) "
                    + "VALUES ('sample','tenant',decode('3f800000bf000000','hex'),'encoder',2,42)");
            Flyway.configure().dataSource(dataSource).defaultSchema(schema).schemas(schema).load().migrate();
            assertThat(jdbc.queryForObject("SELECT embedding::text FROM " + schema + ".memory_fact_vectors "
                    + "WHERE fact_id='sample' AND tenant_id='tenant' AND model_id='encoder' "
                    + "AND fact_version=42 AND dimensions=2", String.class)).isEqualTo("[1,-0.5]");
        } finally {
            jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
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

    private void assertSchemaTableExists(JdbcTemplate jdbc, String schema, String table) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables "
                        + "WHERE table_schema = ? AND table_name = ?",
                Integer.class, schema, table);
        assertThat(count)
                .as("Table '%s.%s' should exist", schema, table)
                .isEqualTo(1);
    }

    private void assertSchemaColumnExists(JdbcTemplate jdbc, String schema,
                                           String table, String column) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.columns "
                        + "WHERE table_schema = ? AND table_name = ? AND column_name = ?",
                Integer.class, schema, table, column);
        assertThat(count)
                .as("Column '%s.%s.%s' should exist", schema, table, column)
                .isEqualTo(1);
    }
    @Test
    void upgradingRevokesUnknownHistoricalCredentialsButPreservesTranscriptsAndAudit() {
        String schema = "sharing_" + UUID.randomUUID().toString().replace("-", "");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        try {
            Flyway.configure().dataSource(dataSource).defaultSchema(schema).schemas(schema).target("100").load().migrate();
            jdbc.execute("insert into " + schema + ".tenants(id,display_name) values('site','Example')");
            jdbc.execute("insert into " + schema + ".users(id,tenant_id,email,display_name,password_hash,created_at,updated_at)"
                    + " values('person','site','test@example.test','Test','unused',now(),now())");
            jdbc.execute("insert into " + schema + ".chat_threads(id,tenant_id,owner_id,share_id,created_at,updated_at)"
                    + " values('chat','site','person','invalid-historical-example',now(),now())");
            jdbc.execute("insert into " + schema + ".chat_messages(id,thread_id,tenant_id,role,content,created_at)"
                    + " values('message','chat','site','USER','Preserved',now())");
            jdbc.execute("insert into " + schema + ".audit_log(id,tenant_id,action,resource_type,details)"
                    + " values(gen_random_uuid(),'site','THREAD_SHARED','THREAD','unchanged')");
            jdbc.execute("insert into " + schema + ".chat_threads(id,tenant_id,owner_id,share_id,share_expires_at,created_at,updated_at)"
                    + " values('finite','site','person','finite-example',now()+interval '1 day',now(),now()),"
                    + " ('expired','site','person','expired-example',now()-interval '1 day',now(),now()),"
                    + " ('revoked','site','person',null,null,now(),now())");
            jdbc.execute("create table " + schema + ".pre_upgrade as select * from " + schema + ".chat_threads");
            // Simulate an interrupted migration inside a PostgreSQL transaction.
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                connection.setAutoCommit(false);
                statement.executeUpdate("update " + schema + ".chat_threads set share_id=null");
                connection.rollback();
            } catch (java.sql.SQLException ex) {
                throw new AssertionError(ex);
            }
            assertThat(jdbc.queryForObject("select count(*) from " + schema
                    + ".chat_threads where share_id is not null", Integer.class)).isEqualTo(3);
            var flyway = Flyway.configure().dataSource(dataSource).defaultSchema(schema).schemas(schema).load();
            flyway.migrate();
            assertThat(flyway.migrate().migrationsExecuted).isZero();
            assertThat(jdbc.queryForObject("select count(*) from " + schema + ".chat_threads where share_id is null"
                    + " and publication_id is null and share_ciphertext is null", Integer.class)).isEqualTo(4);
            // The isolated pre-upgrade copy stays offline until all historical authority has been cleared.
            jdbc.update("update " + schema + ".pre_upgrade set share_id=null,share_expires_at=null");
            assertThat(jdbc.queryForObject("select count(*) from " + schema
                    + ".pre_upgrade where share_id is null and share_expires_at is null", Integer.class)).isEqualTo(4);
            assertThat(jdbc.queryForObject("select content from " + schema + ".chat_messages", String.class)).isEqualTo("Preserved");
            assertThat(jdbc.queryForObject("select details from " + schema + ".audit_log", String.class)).isEqualTo("unchanged");
        } finally {
            jdbc.execute("drop schema if exists " + schema + " cascade");
        }
    }


    @Test
    void legacyConversationPreferencesResetWithoutPromotingGrants() {
        String schema = "trust_" + UUID.randomUUID().toString().replace("-", "");
        var db = new JdbcTemplate(dataSource);
        try {
            Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .target("104").load().migrate();
            db.update("INSERT INTO " + schema + ".tenants(id,display_name,created_at) VALUES ('t','Tenant',now())");
            db.update("INSERT INTO " + schema + ".users(id,tenant_id,email,display_name,password_hash,"
                    + "role,security_epoch,created_at,updated_at) VALUES ('u','t','a@example.org','A','dummy','USER',0,now(),now())");
            for (String level : java.util.List.of("ASK", "SESSION", "ALWAYS")) {
                db.update("INSERT INTO " + schema + ".tool_trust_preferences"
                        + "(id,tenant_id,user_id,qualified_tool_name,trust_level) VALUES (?,'t','u',?,?)",
                        level, level, level);
            }
            db.update("INSERT INTO " + schema + ".tool_trust_session_grants "
                    + "VALUES ('g','t','u','chat','tool','fingerprint',now()+interval '1 hour')");
            var upgrade = Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema).load();
            upgrade.migrate();
            assertThat(upgrade.migrate().migrationsExecuted).isZero();
            assertThat(db.queryForList("SELECT id || ':' || trust_level || ':' || session_reset FROM "
                    + schema + ".tool_trust_preferences ORDER BY id", String.class))
                    .containsExactly("ALWAYS:ALWAYS:false", "ASK:ASK:false", "SESSION:ASK:true");
            assertThat(db.queryForObject("SELECT count(*) FROM " + schema
                    + ".tool_trust_session_grants", Integer.class)).isZero();
        } finally {
            db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }
}
