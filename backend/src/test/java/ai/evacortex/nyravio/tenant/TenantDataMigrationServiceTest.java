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
package ai.evacortex.nyravio.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import ai.evacortex.nyravio.secret.SecretResolutionService;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * Verifies data migration content verification catches mismatches that
 * count-only checks would miss. Uses H2 in PostgreSQL compatibility mode
 * to support {@code ON CONFLICT DO NOTHING}.
 */
class TenantDataMigrationServiceTest {

    /**
     * Core acceptance test: destination has a row with the same PK but
     * different content. {@code ON CONFLICT DO NOTHING} silently skips
     * the insert, leaving the stale data. Content verification must
     * detect the mismatch and report {@code verified=false}.
     */
    @Test
    void contentMismatchDetectedWithSameRowCount() throws Exception {
        String srcUrl = h2Url("src_mismatch");
        String dstUrl = h2Url("dst_mismatch");

        // Source: control-plane with tenant-scoped table
        try (Connection conn = DriverManager.getConnection(srcUrl, "sa", "");
             Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE users ("
                    + "id VARCHAR(50) PRIMARY KEY, "
                    + "tenant_id VARCHAR(50), "
                    + "name VARCHAR(100))");
            stmt.execute("INSERT INTO users (id, tenant_id, name) "
                    + "VALUES ('u1', 'acme', 'Alice')");
        }

        // Destination: same schema, same PK, DIFFERENT content
        try (Connection conn = DriverManager.getConnection(dstUrl, "sa", "");
             Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE users ("
                    + "id VARCHAR(50) PRIMARY KEY, "
                    + "tenant_id VARCHAR(50), "
                    + "name VARCHAR(100))");
            // Pre-existing row with same PK but different name
            stmt.execute("INSERT INTO users (id, tenant_id, name) "
                    + "VALUES ('u1', 'acme', 'Bob')");
        }

        SecretResolutionService secrets = mock(SecretResolutionService.class);
        // Wrap the source URL as a DataSource
        SingleConnectionDataSource srcDs =
                new SingleConnectionDataSource(srcUrl, "sa", "", true);

        TenantDataMigrationService service =
                new TenantDataMigrationService(srcDs, secrets);

        TenantDataMigrationService.MigrationResult result =
                service.migrate("acme", dstUrl, "sa", null);

        // ON CONFLICT DO NOTHING skipped the insert — row count is 1 in both.
        // Content verification must detect 'Alice' vs 'Bob' mismatch.
        assertThat(result.verified())
                .as("Content mismatch (same PK, different data) must be detected")
                .isFalse();
        assertThat(result.failedTables()).isZero();
    }

    /**
     * When source and destination content is identical, verification
     * should succeed.
     */
    @Test
    void identicalContentPassesVerification() throws Exception {
        String srcUrl = h2Url("src_ok");
        String dstUrl = h2Url("dst_ok");

        try (Connection conn = DriverManager.getConnection(srcUrl, "sa", "");
             Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE users ("
                    + "id VARCHAR(50) PRIMARY KEY, "
                    + "tenant_id VARCHAR(50), "
                    + "name VARCHAR(100))");
            stmt.execute("INSERT INTO users (id, tenant_id, name) "
                    + "VALUES ('u1', 'acme', 'Alice')");
            stmt.execute("INSERT INTO users (id, tenant_id, name) "
                    + "VALUES ('u2', 'acme', 'Bob')");
        }

        // Destination starts empty — migration copies everything
        try (Connection conn = DriverManager.getConnection(dstUrl, "sa", "");
             Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE users ("
                    + "id VARCHAR(50) PRIMARY KEY, "
                    + "tenant_id VARCHAR(50), "
                    + "name VARCHAR(100))");
        }

        SecretResolutionService secrets = mock(SecretResolutionService.class);
        SingleConnectionDataSource srcDs =
                new SingleConnectionDataSource(srcUrl, "sa", "", true);

        TenantDataMigrationService service =
                new TenantDataMigrationService(srcDs, secrets);

        TenantDataMigrationService.MigrationResult result =
                service.migrate("acme", dstUrl, "sa", null);

        assertThat(result.verified())
                .as("Identical content should pass verification")
                .isTrue();
        assertThat(result.totalRowsMigrated()).isEqualTo(2);
    }

    /**
     * When destination has extra rows not present in source (e.g. from
     * a prior run with different tenant data), verification must detect
     * the row count difference.
     */
    @Test
    void extraDestinationRowsDetected() throws Exception {
        String srcUrl = h2Url("src_extra");
        String dstUrl = h2Url("dst_extra");

        try (Connection conn = DriverManager.getConnection(srcUrl, "sa", "");
             Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE users ("
                    + "id VARCHAR(50) PRIMARY KEY, "
                    + "tenant_id VARCHAR(50), "
                    + "name VARCHAR(100))");
            stmt.execute("INSERT INTO users (id, tenant_id, name) "
                    + "VALUES ('u1', 'acme', 'Alice')");
        }

        try (Connection conn = DriverManager.getConnection(dstUrl, "sa", "");
             Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE users ("
                    + "id VARCHAR(50) PRIMARY KEY, "
                    + "tenant_id VARCHAR(50), "
                    + "name VARCHAR(100))");
            // Extra row from a prior run
            stmt.execute("INSERT INTO users (id, tenant_id, name) "
                    + "VALUES ('u1', 'acme', 'Alice')");
            stmt.execute("INSERT INTO users (id, tenant_id, name) "
                    + "VALUES ('u99', 'acme', 'Ghost')");
        }

        SecretResolutionService secrets = mock(SecretResolutionService.class);
        SingleConnectionDataSource srcDs =
                new SingleConnectionDataSource(srcUrl, "sa", "", true);

        TenantDataMigrationService service =
                new TenantDataMigrationService(srcDs, secrets);

        TenantDataMigrationService.MigrationResult result =
                service.migrate("acme", dstUrl, "sa", null);

        assertThat(result.verified())
                .as("Extra destination rows must be detected")
                .isFalse();
    }

    // ── verifyMigration (standalone verification for activation) ────────

    /**
     * Acceptance test: a prepared database (schema + tenant row) that was
     * never populated with user data fails standalone verification.
     */
    @Test
    void verifyMigrationRejectsUnmigratedDatabase() throws Exception {
        String srcUrl = h2Url("src_unmigrated");
        String dstUrl = h2Url("dst_unmigrated");

        // Source: control-plane with tenant data
        try (Connection conn = DriverManager.getConnection(srcUrl, "sa", "");
             Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE users ("
                    + "id VARCHAR(50) PRIMARY KEY, "
                    + "tenant_id VARCHAR(50), "
                    + "name VARCHAR(100))");
            stmt.execute("INSERT INTO users (id, tenant_id, name) "
                    + "VALUES ('u1', 'acme', 'Alice')");
        }

        // Destination: schema exists but NO data migrated
        try (Connection conn = DriverManager.getConnection(dstUrl, "sa", "");
             Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE users ("
                    + "id VARCHAR(50) PRIMARY KEY, "
                    + "tenant_id VARCHAR(50), "
                    + "name VARCHAR(100))");
        }

        SecretResolutionService secrets = mock(SecretResolutionService.class);
        SingleConnectionDataSource srcDs =
                new SingleConnectionDataSource(srcUrl, "sa", "", true);

        TenantDataMigrationService service =
                new TenantDataMigrationService(srcDs, secrets);

        boolean verified = service.verifyMigration("acme", dstUrl, "sa", null);

        assertThat(verified)
                .as("Prepared but unmigrated DB must fail verification")
                .isFalse();
    }

    @Test
    void verifyMigrationSucceedsWithIdenticalData() throws Exception {
        String srcUrl = h2Url("src_verify_ok");
        String dstUrl = h2Url("dst_verify_ok");

        try (Connection conn = DriverManager.getConnection(srcUrl, "sa", "");
             Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE users ("
                    + "id VARCHAR(50) PRIMARY KEY, "
                    + "tenant_id VARCHAR(50), "
                    + "name VARCHAR(100))");
            stmt.execute("INSERT INTO users (id, tenant_id, name) "
                    + "VALUES ('u1', 'acme', 'Alice')");
        }

        // Destination: same schema, same data (simulates successful migration)
        try (Connection conn = DriverManager.getConnection(dstUrl, "sa", "");
             Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE users ("
                    + "id VARCHAR(50) PRIMARY KEY, "
                    + "tenant_id VARCHAR(50), "
                    + "name VARCHAR(100))");
            stmt.execute("INSERT INTO users (id, tenant_id, name) "
                    + "VALUES ('u1', 'acme', 'Alice')");
        }

        SecretResolutionService secrets = mock(SecretResolutionService.class);
        SingleConnectionDataSource srcDs =
                new SingleConnectionDataSource(srcUrl, "sa", "", true);

        TenantDataMigrationService service =
                new TenantDataMigrationService(srcDs, secrets);

        boolean verified = service.verifyMigration("acme", dstUrl, "sa", null);

        assertThat(verified)
                .as("Identical data should pass verification")
                .isTrue();
    }

    // ── Cross-tenant contamination ─────────────────────────────────────

    /**
     * Target database containing rows belonging to another tenant must
     * be rejected even when the migrating tenant's own data is identical.
     */
    @Test
    void foreignTenantDataInTargetRejected() throws Exception {
        String srcUrl = h2Url("src_foreign");
        String dstUrl = h2Url("dst_foreign");

        // Source: acme's data only
        try (Connection conn = DriverManager.getConnection(srcUrl, "sa", "");
             Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE users ("
                    + "id VARCHAR(50) PRIMARY KEY, "
                    + "tenant_id VARCHAR(50), "
                    + "name VARCHAR(100))");
            stmt.execute("INSERT INTO users (id, tenant_id, name) "
                    + "VALUES ('u1', 'acme', 'Alice')");
        }

        // Destination: acme's data (identical) + beta's data (contamination)
        try (Connection conn = DriverManager.getConnection(dstUrl, "sa", "");
             Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE users ("
                    + "id VARCHAR(50) PRIMARY KEY, "
                    + "tenant_id VARCHAR(50), "
                    + "name VARCHAR(100))");
            stmt.execute("INSERT INTO users (id, tenant_id, name) "
                    + "VALUES ('u1', 'acme', 'Alice')");
            stmt.execute("INSERT INTO users (id, tenant_id, name) "
                    + "VALUES ('u2', 'beta', 'Eve')");
        }

        SecretResolutionService secrets = mock(SecretResolutionService.class);
        SingleConnectionDataSource srcDs =
                new SingleConnectionDataSource(srcUrl, "sa", "", true);

        TenantDataMigrationService service =
                new TenantDataMigrationService(srcDs, secrets);

        boolean verified = service.verifyMigration("acme", dstUrl, "sa", null);

        assertThat(verified)
                .as("Target containing other tenants' data must be rejected")
                .isFalse();
    }

    // ── Helpers ──────────────────────────────────────────────────────────

    private static String h2Url(String name) {
        return "jdbc:h2:mem:" + name + "_" + System.nanoTime()
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
    }
}
