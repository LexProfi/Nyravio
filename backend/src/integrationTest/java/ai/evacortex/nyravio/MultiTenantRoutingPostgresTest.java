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

import ai.evacortex.nyravio.error.TenantResolutionException;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantDataSourceRegistry;
import ai.evacortex.nyravio.tenant.TenantProvisioningService;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantRepository;
import ai.evacortex.nyravio.tenant.TenantStatus;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Integration test verifying multi-tenant DataSource routing with
 * separate PostgreSQL databases: one control-plane and two tenant DBs.
 *
 * <p>Proves:
 * <ul>
 *   <li>Missing TenantContext fails fast (no silent fallback to control-plane)</li>
 *   <li>Provisioning creates schema, seeds tenant row, activates tenant</li>
 *   <li>Routing sends queries to the correct tenant database</li>
 *   <li>Cross-tenant data isolation between dedicated databases</li>
 *   <li>Suspended tenant cannot be routed</li>
 *   <li>Tenant record visible in control-plane after provisioning</li>
 *   <li>Duplicate DB URL rejected during provisioning</li>
 *   <li>Unknown tenant fails at routing</li>
 *   <li>Transaction guard prevents mid-transaction tenant switch</li>
 * </ul>
 *
 * <p>Requires Docker for Testcontainers. If unavailable, run:
 * <pre>./gradlew integrationTest --tests '*MultiTenantRoutingPostgresTest'</pre>
 * on a runner with Docker access.
 */
@SpringBootTest
@ActiveProfiles({"test", "postgres"})
class MultiTenantRoutingPostgresTest {

    private static final String CONTROL_PLANE_DB = "control_plane";
    private static final String TENANT_A_DB = "tenant_a_db";
    private static final String TENANT_B_DB = "tenant_b_db";

    private static final PostgreSQLContainer<?> CONTROL_PLANE_PG;
    private static final PostgreSQLContainer<?> TENANT_A_PG;
    private static final PostgreSQLContainer<?> TENANT_B_PG;

    static {
        DockerImageName pgImage = DockerImageName.parse("pgvector/pgvector:pg16")
                .asCompatibleSubstituteFor("postgres");

        CONTROL_PLANE_PG = new PostgreSQLContainer<>(pgImage)
                .withDatabaseName(CONTROL_PLANE_DB);
        CONTROL_PLANE_PG.start();
        initPgVector(CONTROL_PLANE_PG);

        TENANT_A_PG = new PostgreSQLContainer<>(pgImage)
                .withDatabaseName(TENANT_A_DB);
        TENANT_A_PG.start();
        initPgVector(TENANT_A_PG);

        TENANT_B_PG = new PostgreSQLContainer<>(pgImage)
                .withDatabaseName(TENANT_B_DB);
        TENANT_B_PG.start();
        initPgVector(TENANT_B_PG);
    }

    /** Install pgvector via JDBC to avoid Testcontainers withInitScript classpath issue. */
    private static void initPgVector(PostgreSQLContainer<?> container) {
        try (java.sql.Connection conn = java.sql.DriverManager.getConnection(
                     container.getJdbcUrl(), container.getUsername(), container.getPassword());
             java.sql.Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE EXTENSION IF NOT EXISTS vector");
        } catch (java.sql.SQLException e) {
            throw new RuntimeException("Failed to initialize pgvector extension", e);
        }
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", CONTROL_PLANE_PG::getJdbcUrl);
        registry.add("spring.datasource.username", CONTROL_PLANE_PG::getUsername);
        registry.add("spring.datasource.password", CONTROL_PLANE_PG::getPassword);
        registry.add("nyravio.tenant.single-tenant", () -> "false");
    }

    @Autowired
    private DataSource dataSource; // routing DataSource

    @Autowired
    @Qualifier("controlPlaneDataSource")
    private DataSource controlPlaneDataSource;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private TenantProvisioningService provisioningService;

    @Autowired
    private TenantDataSourceRegistry dataSourceRegistry;

    @BeforeEach
    void resetTenantState() {
        TenantContext.clear();
        JdbcTemplate cpJdbc = new JdbcTemplate(controlPlaneDataSource);
        cpJdbc.queryForList("SELECT id FROM tenants", String.class)
                .forEach(dataSourceRegistry::evict);
        cpJdbc.execute("DELETE FROM tenants");
    }

    @AfterEach
    void clearTenantContext() {
        TenantContext.clear();
    }

    // ── Fail-fast: no silent fallback ─────────────────────────────────

    @Test
    void missingTenantContextFailsFast() {
        // Routing DataSource without TenantContext → TenantResolutionException
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        assertThatThrownBy(() -> jdbc.queryForObject("SELECT 1", Integer.class))
                .isInstanceOf(TenantResolutionException.class)
                .hasMessageContaining("TenantContext is not set");
    }

    @Test
    void unknownTenantFailsFast() {
        TenantContext.set("nonexistent-tenant");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        assertThatThrownBy(() -> jdbc.queryForObject("SELECT 1", Integer.class))
                .isInstanceOf(TenantResolutionException.class)
                .hasMessageContaining("not active");
    }

    // ── Provisioning ──────────────────────────────────────────────────

    @Test
    void provisionCreatesSchemaAndSeedsTenantRow() {
        Tenant tenant = provisioningService.provision(
                "tenant-a", "Tenant A",
                TENANT_A_PG.getJdbcUrl(),
                TENANT_A_PG.getUsername(),
                "plain:" + TENANT_A_PG.getPassword());

        assertThat(tenant.getStatus()).isEqualTo(TenantStatus.ACTIVE);

        // Verify schema was created in tenant DB
        JdbcTemplate tenantJdbc = new JdbcTemplate(
                new org.springframework.jdbc.datasource.DriverManagerDataSource(
                        TENANT_A_PG.getJdbcUrl(),
                        TENANT_A_PG.getUsername(),
                        TENANT_A_PG.getPassword()));
        Integer tableCount = tenantJdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables "
                        + "WHERE table_schema = 'public' AND table_name = 'tenants'",
                Integer.class);
        assertThat(tableCount).as("tenants table should exist in tenant DB").isEqualTo(1);

        // Verify tenant row was seeded
        Integer tenantRowCount = tenantJdbc.queryForObject(
                "SELECT COUNT(*) FROM tenants WHERE id = ?",
                Integer.class, "tenant-a");
        assertThat(tenantRowCount).as("tenant row should be seeded in tenant DB").isEqualTo(1);
    }

    @Test
    void tenantRecordInControlPlaneAfterProvision() {
        provisioningService.provision(
                "cp-check", "CP Check",
                TENANT_A_PG.getJdbcUrl(),
                TENANT_A_PG.getUsername(),
                "plain:" + TENANT_A_PG.getPassword());

        // TenantRepository reads from control-plane (no TenantContext needed)
        assertThat(tenantRepository.findById("cp-check")).isPresent();
        assertThat(tenantRepository.findById("cp-check").get().getDbUrl())
                .isEqualTo(TENANT_A_PG.getJdbcUrl());
    }

    // ── Routing ───────────────────────────────────────────────────────

    @Test
    void routingDirectsToTenantDatabase() {
        provisioningService.provision(
                "routed", "Routed Tenant",
                TENANT_A_PG.getJdbcUrl(),
                TENANT_A_PG.getUsername(),
                "plain:" + TENANT_A_PG.getPassword());

        TenantContext.set("routed");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        String dbName = jdbc.queryForObject("SELECT current_database()", String.class);
        assertThat(dbName).isEqualTo(TENANT_A_DB);
    }

    // ── Cross-tenant isolation ────────────────────────────────────────

    @Test
    void crossTenantDataIsolation() {
        provisioningService.provision(
                "iso-a", "Isolated A",
                TENANT_A_PG.getJdbcUrl(),
                TENANT_A_PG.getUsername(),
                "plain:" + TENANT_A_PG.getPassword());

        provisioningService.provision(
                "iso-b", "Isolated B",
                TENANT_B_PG.getJdbcUrl(),
                TENANT_B_PG.getUsername(),
                "plain:" + TENANT_B_PG.getPassword());

        // Write data via routing DataSource for tenant A using a lightweight table
        TenantContext.set("iso-a");
        JdbcTemplate jdbcA = new JdbcTemplate(dataSource);
        jdbcA.execute("CREATE TABLE IF NOT EXISTS _isolation_test (val TEXT)");
        jdbcA.update("INSERT INTO _isolation_test (val) VALUES (?)", "from-a");
        TenantContext.clear();

        // Tenant B's DB must not see tenant A's data
        TenantContext.set("iso-b");
        JdbcTemplate jdbcB = new JdbcTemplate(dataSource);
        jdbcB.execute("CREATE TABLE IF NOT EXISTS _isolation_test (val TEXT)");
        Integer count = jdbcB.queryForObject(
                "SELECT COUNT(*) FROM _isolation_test WHERE val = ?",
                Integer.class, "from-a");
        assertThat(count).as("Tenant B DB must not contain tenant A data").isEqualTo(0);
        TenantContext.clear();

        // Control-plane DB must not have tenant-specific tables
        JdbcTemplate cpJdbc = new JdbcTemplate(controlPlaneDataSource);
        Integer cpCount = cpJdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables "
                        + "WHERE table_schema = 'public' AND table_name = '_isolation_test'",
                Integer.class);
        assertThat(cpCount).as("Control-plane DB must not have tenant-specific tables")
                .isEqualTo(0);
    }

    // ── Suspension ────────────────────────────────────────────────────

    @Test
    void suspendedTenantCannotBeRouted() {
        provisioningService.provision(
                "to-suspend", "Suspendable",
                TENANT_A_PG.getJdbcUrl(),
                TENANT_A_PG.getUsername(),
                "plain:" + TENANT_A_PG.getPassword());
        provisioningService.suspend("to-suspend");

        TenantContext.set("to-suspend");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        assertThatThrownBy(() -> jdbc.queryForObject("SELECT 1", Integer.class))
                .hasMessageContaining("not active");
    }

    // ── DB URL uniqueness ─────────────────────────────────────────────

    @Test
    void duplicateDbUrlRejectedDuringProvisioning() {
        provisioningService.provision(
                "url-owner", "URL Owner",
                TENANT_A_PG.getJdbcUrl(),
                TENANT_A_PG.getUsername(),
                "plain:" + TENANT_A_PG.getPassword());

        // Second tenant with the same DB URL must be rejected
        assertThatThrownBy(() -> provisioningService.provision(
                "url-dup", "URL Duplicate",
                TENANT_A_PG.getJdbcUrl(),
                TENANT_A_PG.getUsername(),
                "plain:" + TENANT_A_PG.getPassword()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("already used by another active tenant");
    }

    // ── Transaction guard ─────────────────────────────────────────────

    @Test
    void transactionGuardRejectsTenantSwitchWithinRealTransaction() {
        provisioningService.provision(
                "tx-guard", "TX Guard",
                TENANT_A_PG.getJdbcUrl(),
                TENANT_A_PG.getUsername(),
                "plain:" + TENANT_A_PG.getPassword());

        TenantContext.set("tx-guard");

        // Use the real (TenantAware) transaction manager to start a
        // Spring-managed transaction, then verify that switching tenant
        // context is rejected within the transaction scope.
        TransactionTemplate tt = new TransactionTemplate(transactionManager);
        tt.executeWithoutResult(status -> {
            JdbcTemplate jdbc = new JdbcTemplate(dataSource);
            String db = jdbc.queryForObject("SELECT current_database()", String.class);
            assertThat(db).isEqualTo(TENANT_A_DB);

            // Switching tenant within the transaction must be rejected
            assertThatThrownBy(() -> TenantContext.set("other-tenant"))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Cannot switch tenant context");
        });
    }
}
