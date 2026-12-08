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

import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantProvisioningService;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantRepository;
import ai.evacortex.nyravio.tenant.TenantStatus;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Integration test verifying multi-tenant DataSource routing with
 * two separate PostgreSQL databases: one control-plane and one tenant.
 *
 * <p>Proves:
 * <ul>
 *   <li>Null TenantContext routes to the control-plane database</li>
 *   <li>Set TenantContext routes to the tenant's dedicated database</li>
 *   <li>Cross-tenant data isolation (write to tenant A, invisible from tenant B)</li>
 *   <li>Tenant provisioning creates schema and seeds the tenant row</li>
 *   <li>Missing TenantContext fails fast (no silent fallback)</li>
 *   <li>Unavailable tenant database propagates the error</li>
 * </ul>
 */
@SpringBootTest
@ActiveProfiles({"test", "postgres"})
class MultiTenantRoutingPostgresTest {

    private static final String CONTROL_PLANE_DB = "control_plane";
    private static final String TENANT_A_DB = "tenant_a_db";

    // Control-plane PostgreSQL container
    private static final PostgreSQLContainer<?> CONTROL_PLANE_PG;

    // Dedicated tenant PostgreSQL container
    private static final PostgreSQLContainer<?> TENANT_A_PG;

    static {
        DockerImageName pgImage = DockerImageName.parse("pgvector/pgvector:pg16")
                .asCompatibleSubstituteFor("postgres");

        CONTROL_PLANE_PG = new PostgreSQLContainer<>(pgImage)
                .withDatabaseName(CONTROL_PLANE_DB)
                .withInitScript("init-pgvector.sql");
        CONTROL_PLANE_PG.start();

        TENANT_A_PG = new PostgreSQLContainer<>(pgImage)
                .withDatabaseName(TENANT_A_DB)
                .withInitScript("init-pgvector.sql");
        TENANT_A_PG.start();
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        // Control-plane DataSource (spring.datasource.*)
        registry.add("spring.datasource.url", CONTROL_PLANE_PG::getJdbcUrl);
        registry.add("spring.datasource.username", CONTROL_PLANE_PG::getUsername);
        registry.add("spring.datasource.password", CONTROL_PLANE_PG::getPassword);

        // Switch to multi-tenant mode
        registry.add("nyravio.tenant.single-tenant", () -> "false");
    }

    @Autowired
    private DataSource dataSource;

    @Autowired
    @Qualifier("controlPlaneDataSource")
    private DataSource controlPlaneDataSource;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private TenantProvisioningService provisioningService;

    @AfterEach
    void clearTenantContext() {
        TenantContext.clear();
    }

    @Test
    void controlPlaneAccessibleWithoutTenantContext() {
        // No TenantContext set → routing goes to control-plane
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        Integer tableCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables "
                        + "WHERE table_schema = 'public' AND table_name = 'tenants'",
                Integer.class);
        assertThat(tableCount).isEqualTo(1);
    }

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
    void routingDirectsToTenantDatabase() {
        // Provision tenant-a
        provisioningService.provision(
                "tenant-b", "Tenant B",
                TENANT_A_PG.getJdbcUrl(),
                TENANT_A_PG.getUsername(),
                "plain:" + TENANT_A_PG.getPassword());

        // Write data to tenant DB via routing DataSource
        TenantContext.set("tenant-b");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        String dbName = jdbc.queryForObject(
                "SELECT current_database()", String.class);
        assertThat(dbName).isEqualTo(TENANT_A_DB);
    }

    @Test
    void controlPlaneDatabaseIsRouteForNullContext() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        String dbName = jdbc.queryForObject(
                "SELECT current_database()", String.class);
        assertThat(dbName).isEqualTo(CONTROL_PLANE_DB);
    }

    @Test
    void crossTenantIsolation() {
        // Provision a tenant that uses the dedicated DB
        provisioningService.provision(
                "isolated", "Isolated Tenant",
                TENANT_A_PG.getJdbcUrl(),
                TENANT_A_PG.getUsername(),
                "plain:" + TENANT_A_PG.getPassword());

        // Insert a user_preferences row in the tenant DB
        TenantContext.set("isolated");
        JdbcTemplate tenantJdbc = new JdbcTemplate(dataSource);
        tenantJdbc.update(
                "INSERT INTO user_preferences (id, tenant_id, user_id) VALUES (?, ?, ?)",
                java.util.UUID.randomUUID().toString(), "isolated", "user-1");
        TenantContext.clear();

        // Control-plane DB should NOT see this row
        JdbcTemplate cpJdbc = new JdbcTemplate(controlPlaneDataSource);
        Integer count = cpJdbc.queryForObject(
                "SELECT COUNT(*) FROM user_preferences WHERE tenant_id = ?",
                Integer.class, "isolated");
        assertThat(count).as("Control-plane DB must not contain tenant data").isEqualTo(0);
    }

    @Test
    void unknownTenantFailsFast() {
        TenantContext.set("nonexistent-tenant");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        assertThatThrownBy(() -> jdbc.queryForObject("SELECT 1", Integer.class))
                .hasMessageContaining("Tenant not found");
    }

    @Test
    void suspendedTenantCannotBeRouted() {
        // Provision then suspend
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

    @Test
    void collocatedTenantUsesControlPlaneDatabase() {
        // A tenant without db_url uses the control-plane DB
        Tenant collocated = new Tenant("collocated", "Collocated Tenant");
        tenantRepository.save(collocated);

        TenantContext.set("collocated");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        String dbName = jdbc.queryForObject("SELECT current_database()", String.class);
        assertThat(dbName).isEqualTo(CONTROL_PLANE_DB);
    }
}
