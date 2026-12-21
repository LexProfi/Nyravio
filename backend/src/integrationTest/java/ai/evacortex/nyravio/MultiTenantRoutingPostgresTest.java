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

import ai.evacortex.nyravio.corpus.CorpusScope;
import ai.evacortex.nyravio.corpus.CorpusService;
import ai.evacortex.nyravio.corpus.CreateCorpusRequest;
import ai.evacortex.nyravio.error.TenantResolutionException;
import ai.evacortex.nyravio.identity.AuthController;
import ai.evacortex.nyravio.identity.LoginRequest;
import ai.evacortex.nyravio.identity.PasswordService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.upload.FileUploadService;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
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
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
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
@SpringBootTest(properties = {
        "nyravio.ingestion.extract-initial-delay-ms=3600000",
        "nyravio.ingestion.bridge-initial-delay-ms=3600000",
        "nyravio.ingestion.ingest-initial-delay-ms=3600000",
        "nyravio.ingestion.stuck-job-timeout-minutes=5",
        "nyravio.ingestion.max-document-processing-time-minutes=60"
})
@ActiveProfiles({"test", "postgres"})
class MultiTenantRoutingPostgresTest {

    private static final String CONTROL_PLANE_DB = "control_plane";
    private static final String TENANT_A_DB = "tenant_a_db";
    private static final String TENANT_B_DB = "tenant_b_db";

    private static final Database CONTROL_PLANE_PG = openDatabase(CONTROL_PLANE_DB);
    private static final Database TENANT_A_PG = openDatabase(TENANT_A_DB);
    private static final Database TENANT_B_PG = openDatabase(TENANT_B_DB);

    private record Database(String jdbcUrl, String username, String password) {}

    private static Database openDatabase(String databaseName) {
        String routingUrl = System.getenv("NYRAVIO_TEST_ROUTING_DB_BASE_URL");
        if (routingUrl != null && !routingUrl.isBlank()) {
            return new Database(routingUrl + "/" + databaseName,
                    System.getenv("NYRAVIO_TEST_DB_USERNAME"),
                    System.getenv("NYRAVIO_TEST_DB_PASSWORD"));
        }
        DockerImageName pgImage = DockerImageName.parse("pgvector/pgvector:pg16")
                .asCompatibleSubstituteFor("postgres");
        var container = new PostgreSQLContainer<>(pgImage).withDatabaseName(databaseName);
        container.start();
        initPgVector(container);
        return new Database(container.getJdbcUrl(), container.getUsername(), container.getPassword());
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
        registry.add("spring.datasource.url", CONTROL_PLANE_PG::jdbcUrl);
        registry.add("spring.datasource.username", CONTROL_PLANE_PG::username);
        registry.add("spring.datasource.password", CONTROL_PLANE_PG::password);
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

    @Autowired private ApplicationContext applicationContext;
    @Autowired private CorpusService corpusService;
    @Autowired private FileUploadService uploads;

    @Test
    void passwordAttemptsAndSessionsCommitOnlyInTheRoutedTenant(
            @Autowired AuthController auth, @Autowired PasswordService passwords) {
        provisioningService.provision("login-a", "Login A", TENANT_A_PG.jdbcUrl(),
                TENANT_A_PG.username(), "plain:" + TENANT_A_PG.password());
        provisioningService.provision("login-b", "Login B", TENANT_B_PG.jdbcUrl(),
                TENANT_B_PG.username(), "plain:" + TENANT_B_PG.password());

        var jdbc = new JdbcTemplate(dataSource);
        String id = UUID.randomUUID().toString();
        String email = id + "@example.test";
        String password = "local-test-password1";
        for (String tenant : java.util.List.of("login-a", "login-b")) {
            TenantContext.set(tenant);
            jdbc.update("""
                    INSERT INTO users (id, tenant_id, email, display_name, password_hash, role)
                    VALUES (?, ?, ?, 'Login test', ?, 'USER')
                    """, id, tenant, email, passwords.hash(password));
        }

        TenantContext.set("login-a");
        var request = new MockHttpServletRequest();
        assertThat(auth.login(new LoginRequest(email, "wrong"), "login-a", request,
                new MockHttpServletResponse()).getStatusCode().value()).isEqualTo(401);
        String attempts = "SELECT failed_login_attempts FROM users WHERE id = ?";
        assertThat(jdbc.queryForObject(attempts, Integer.class, id)).isOne();

        TenantContext.set("login-b");
        assertThat(jdbc.queryForObject(attempts, Integer.class, id)).isZero();
        assertThat(auth.login(new LoginRequest(email, password), "login-b", request,
                new MockHttpServletResponse()).getStatusCode().value()).isEqualTo(200);
        String sessions = "SELECT count(*) FROM sessions WHERE user_id = ?";
        assertThat(jdbc.queryForObject(sessions, Integer.class, id)).isOne();

        TenantContext.set("login-a");
        assertThat(jdbc.queryForObject(attempts, Integer.class, id)).isOne();
        assertThat(jdbc.queryForObject(sessions, Integer.class, id)).isZero();
    }

    @Test
    void scheduledPipelineAndRecoveryRunInEachActivePhysicalDatabase() {
        provisioningService.provision("jobs-a", "Jobs A", TENANT_A_PG.jdbcUrl(),
                TENANT_A_PG.username(), "plain:" + TENANT_A_PG.password());
        provisioningService.provision("jobs-b", "Jobs B", TENANT_B_PG.jdbcUrl(),
                TENANT_B_PG.username(), "plain:" + TENANT_B_PG.password());

        String a = createPendingDocument("jobs-a");
        String b = createPendingDocument("jobs-b");
        var scheduler = applicationContext.getBean("ingestionPipelineScheduler");

        ReflectionTestUtils.invokeMethod(scheduler, "runExtractStage");
        ReflectionTestUtils.invokeMethod(scheduler, "runBridgeStage");
        ReflectionTestUtils.invokeMethod(scheduler, "runIngestStage");
        assertThat(TenantContext.get()).isNull();
        assertIndexed("jobs-a", a);
        assertIndexed("jobs-b", b);

        setStuck("jobs-a", a);
        setStuck("jobs-b", b);
        provisioningService.suspend("jobs-b");
        ReflectionTestUtils.invokeMethod(scheduler, "recoverStuckJobs");
        assertThat(TenantContext.get()).isNull();

        var aJdbc = new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(
                TENANT_A_PG.jdbcUrl(), TENANT_A_PG.username(), TENANT_A_PG.password()));
        var bJdbc = new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(
                TENANT_B_PG.jdbcUrl(), TENANT_B_PG.username(), TENANT_B_PG.password()));
        for (String table : java.util.List.of("parse_jobs", "ingest_jobs")) {
            assertThat(aJdbc.queryForObject("SELECT status FROM " + table + " WHERE file_id = ?",
                    String.class, a)).isEqualTo("PENDING");
            assertThat(bJdbc.queryForObject("SELECT status FROM " + table + " WHERE file_id = ?",
                    String.class, b)).isEqualTo("IN_PROGRESS");
        }

        aJdbc.update("UPDATE file_uploads SET ingestion_status = 'PROCESSING' WHERE id = ?", a);
        aJdbc.update("""
                UPDATE ingest_jobs SET status = 'IN_PROGRESS', started_at = NOW() - INTERVAL '90 minutes'
                WHERE file_id = ?
                """, a);
        ReflectionTestUtils.invokeMethod(scheduler, "recoverStuckJobs");
        assertThat(aJdbc.queryForObject("SELECT status FROM ingest_jobs WHERE file_id = ?", String.class, a))
                .isEqualTo("FAILED");
        assertThat(aJdbc.queryForObject("SELECT ingestion_status FROM file_uploads WHERE id = ?", String.class, a))
                .isEqualTo("FAILED");
    }

    private String createPendingDocument(String tenantId) {
        TenantContext.set(tenantId);
        try {
            String userId = UUID.randomUUID().toString();
            new JdbcTemplate(dataSource).update("""
                    INSERT INTO users (id, tenant_id, email, display_name, password_hash, role)
                    VALUES (?, ?, ?, 'Ingestion test', 'test-hash', 'USER')
                    """, userId, tenantId, userId + "@example.test");
            var corpus = corpusService.createCorpus(tenantId, userId, Role.USER,
                    new CreateCorpusRequest("Documents", null, CorpusScope.USER_PRIVATE, null));
            var content = ("Document text for " + tenantId).getBytes(StandardCharsets.UTF_8);
            var file = uploads.upload(new MockMultipartFile("file", "test.txt", "text/plain", content),
                    tenantId, userId);
            corpusService.assignFileToCorpus(tenantId, userId, Role.USER, file.id(), corpus.getId());
            return file.id();
        } finally {
            TenantContext.clear();
        }
    }

    private void assertIndexed(String tenantId, String fileId) {
        TenantContext.set(tenantId);
        try {
            var jdbc = new JdbcTemplate(dataSource);
            assertThat(jdbc.queryForObject("SELECT status FROM parse_jobs WHERE file_id = ?",
                    String.class, fileId)).isEqualTo("COMPLETED");
            assertThat(jdbc.queryForObject("SELECT status FROM ingest_jobs WHERE file_id = ?",
                    String.class, fileId)).isEqualTo("COMPLETED");
            assertThat(jdbc.queryForObject("SELECT text_content FROM document_chunks WHERE file_id = ?",
                    String.class, fileId)).isEqualTo("Document text for " + tenantId);
        } finally {
            TenantContext.clear();
        }
    }

    private void setStuck(String tenantId, String fileId) {
        TenantContext.set(tenantId);
        try {
            var jdbc = new JdbcTemplate(dataSource);
            for (String table : java.util.List.of("parse_jobs", "ingest_jobs")) {
                jdbc.update("UPDATE " + table + " SET status = 'IN_PROGRESS', "
                        + "started_at = NOW() - INTERVAL '20 minutes' WHERE file_id = ?", fileId);
            }
        } finally {
            TenantContext.clear();
        }
    }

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
                TENANT_A_PG.jdbcUrl(),
                TENANT_A_PG.username(),
                "plain:" + TENANT_A_PG.password());

        assertThat(tenant.getStatus()).isEqualTo(TenantStatus.ACTIVE);

        // Verify schema was created in tenant DB
        JdbcTemplate tenantJdbc = new JdbcTemplate(
                new org.springframework.jdbc.datasource.DriverManagerDataSource(
                        TENANT_A_PG.jdbcUrl(),
                        TENANT_A_PG.username(),
                        TENANT_A_PG.password()));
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
                TENANT_A_PG.jdbcUrl(),
                TENANT_A_PG.username(),
                "plain:" + TENANT_A_PG.password());

        // TenantRepository reads from control-plane (no TenantContext needed)
        assertThat(tenantRepository.findById("cp-check")).isPresent();
        assertThat(tenantRepository.findById("cp-check").get().getDbUrl())
                .isEqualTo(TENANT_A_PG.jdbcUrl());
    }

    // ── Routing ───────────────────────────────────────────────────────

    @Test
    void routingDirectsToTenantDatabase() {
        provisioningService.provision(
                "routed", "Routed Tenant",
                TENANT_A_PG.jdbcUrl(),
                TENANT_A_PG.username(),
                "plain:" + TENANT_A_PG.password());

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
                TENANT_A_PG.jdbcUrl(),
                TENANT_A_PG.username(),
                "plain:" + TENANT_A_PG.password());

        provisioningService.provision(
                "iso-b", "Isolated B",
                TENANT_B_PG.jdbcUrl(),
                TENANT_B_PG.username(),
                "plain:" + TENANT_B_PG.password());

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
                TENANT_A_PG.jdbcUrl(),
                TENANT_A_PG.username(),
                "plain:" + TENANT_A_PG.password());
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
                TENANT_A_PG.jdbcUrl(),
                TENANT_A_PG.username(),
                "plain:" + TENANT_A_PG.password());

        // Second tenant with the same DB URL must be rejected
        assertThatThrownBy(() -> provisioningService.provision(
                "url-dup", "URL Duplicate",
                TENANT_A_PG.jdbcUrl(),
                TENANT_A_PG.username(),
                "plain:" + TENANT_A_PG.password()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("already used by another active tenant");
    }

    // ── Transaction guard ─────────────────────────────────────────────

    @Test
    void transactionGuardRejectsTenantSwitchWithinRealTransaction() {
        provisioningService.provision(
                "tx-guard", "TX Guard",
                TENANT_A_PG.jdbcUrl(),
                TENANT_A_PG.username(),
                "plain:" + TENANT_A_PG.password());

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
