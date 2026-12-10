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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.ExternalToolDispatchPort;
import ai.evacortex.nyravio.llm.FinishReason;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.RichToolContent;
import ai.evacortex.nyravio.llm.RichToolOutput;
import ai.evacortex.nyravio.llm.StreamEvent;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import ai.evacortex.nyravio.llm.ToolDispatcher;
import ai.evacortex.nyravio.llm.ToolExecutionProperties;
import ai.evacortex.nyravio.llm.ToolLoopOrchestrator;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantDataSourceRegistry;
import ai.evacortex.nyravio.tenant.TenantProvisioningService;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

/**
 * Database-per-tenant PostgreSQL regression test verifying that the
 * authoritative {@code AsyncContextSnapshot} captured at
 * {@link ToolLoopOrchestrator#execute} entry propagates through the
 * entire lifecycle — including approval continuations on external
 * threads without ambient {@code TenantContext}.
 *
 * <p>Uses three separate PostgreSQL containers: control-plane, tenant-a,
 * and tenant-b.  Proves physical database isolation: ledger entries
 * written during tool dispatch land in the correct tenant database,
 * not in the control plane or in an unrelated tenant's database.
 *
 * <p>The defect under test: {@code CompletableFuture} callbacks
 * ({@code .thenCompose}, {@code .exceptionally}, {@code .handle},
 * {@code .whenComplete}) execute on the thread that completes the
 * future.  Approval futures complete on WebSocket handler threads
 * that have no ambient {@code TenantContext}.  Without the snapshot
 * wrapping, the multi-tenant routing DataSource cannot resolve the
 * correct database.
 *
 * <p>Requires Docker for Testcontainers (pgvector/pgvector:pg16).
 */
@SpringBootTest
@ActiveProfiles({"test", "postgres"})
class ContextLifetimePostgresTest {

    private static final PostgreSQLContainer<?> CONTROL_PLANE_PG;
    private static final PostgreSQLContainer<?> TENANT_A_PG;
    private static final PostgreSQLContainer<?> TENANT_B_PG;

    static {
        DockerImageName pgImage = DockerImageName.parse("pgvector/pgvector:pg16")
                .asCompatibleSubstituteFor("postgres");

        CONTROL_PLANE_PG = new PostgreSQLContainer<>(pgImage)
                .withDatabaseName("ctx_control_plane");
        CONTROL_PLANE_PG.start();
        initPgVector(CONTROL_PLANE_PG);

        TENANT_A_PG = new PostgreSQLContainer<>(pgImage)
                .withDatabaseName("ctx_tenant_a");
        TENANT_A_PG.start();
        initPgVector(TENANT_A_PG);

        TENANT_B_PG = new PostgreSQLContainer<>(pgImage)
                .withDatabaseName("ctx_tenant_b");
        TENANT_B_PG.start();
        initPgVector(TENANT_B_PG);
    }

    private static void initPgVector(PostgreSQLContainer<?> container) {
        try (java.sql.Connection conn = java.sql.DriverManager.getConnection(
                     container.getJdbcUrl(), container.getUsername(),
                     container.getPassword());
             java.sql.Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE EXTENSION IF NOT EXISTS vector");
        } catch (java.sql.SQLException e) {
            throw new RuntimeException(
                    "Failed to initialize pgvector extension", e);
        }
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                CONTROL_PLANE_PG::getJdbcUrl);
        registry.add("spring.datasource.username",
                CONTROL_PLANE_PG::getUsername);
        registry.add("spring.datasource.password",
                CONTROL_PLANE_PG::getPassword);
        registry.add("nyravio.tenant.single-tenant", () -> "false");
    }

    @Autowired private ToolLoopOrchestrator orchestrator;
    @Autowired private ToolDispatcher dispatcher;
    @Autowired private ToolExecutionProperties toolProperties;
    @Autowired private TenantProvisioningService provisioningService;
    @Autowired private TenantDataSourceRegistry dataSourceRegistry;

    @Autowired
    @Qualifier("controlPlaneDataSource")
    private DataSource controlPlaneDataSource;

    @MockitoSpyBean
    private ExternalToolDispatchPort toolPort;

    private JdbcTemplate tenantAJdbc;
    private JdbcTemplate tenantBJdbc;

    @BeforeEach
    void provisionTenants() {
        TenantContext.clear();
        JdbcTemplate cpJdbc = new JdbcTemplate(controlPlaneDataSource);
        cpJdbc.queryForList("SELECT id FROM tenants", String.class)
                .forEach(dataSourceRegistry::evict);
        cpJdbc.execute("DELETE FROM tenants");

        provisioningService.provision("tenant-a", "Tenant A",
                TENANT_A_PG.getJdbcUrl(), TENANT_A_PG.getUsername(),
                "plain:" + TENANT_A_PG.getPassword());
        provisioningService.provision("tenant-b", "Tenant B",
                TENANT_B_PG.getJdbcUrl(), TENANT_B_PG.getUsername(),
                "plain:" + TENANT_B_PG.getPassword());

        tenantAJdbc = new JdbcTemplate(new DriverManagerDataSource(
                TENANT_A_PG.getJdbcUrl(), TENANT_A_PG.getUsername(),
                TENANT_A_PG.getPassword()));
        tenantBJdbc = new JdbcTemplate(new DriverManagerDataSource(
                TENANT_B_PG.getJdbcUrl(), TENANT_B_PG.getUsername(),
                TENANT_B_PG.getPassword()));
    }

    @AfterEach
    void clearContext() {
        TenantContext.clear();
    }

    /**
     * Exercises the full production path with database-per-tenant routing:
     * ToolLoopOrchestrator → DefaultToolDispatcher → ToolExecutionLedger,
     * with an asynchronous approval future completed on a thread that
     * has no ambient TenantContext.
     *
     * <p>Verifies:
     * <ul>
     *   <li>TenantContext observed in every DispatchFunction invocation</li>
     *   <li>TenantContext observed during tool dispatch on continuation threads</li>
     *   <li>Exact terminal ledger states in tenant-a's physical database</li>
     *   <li>Zero ledger entries in tenant-b's physical database (isolation)</li>
     *   <li>Audit events in tenant-a's physical database only</li>
     * </ul>
     */
    @Test
    void snapshotPropagatesContextAcrossApprovalContinuationWithPhysicalIsolation()
            throws InterruptedException {
        String tenantId = "tenant-a";
        String executionId = UUID.randomUUID().toString();
        String approvalId = "approval-" + UUID.randomUUID();
        String sharedToolName = "shared::testserver::query";
        String builtInToolName = "search_knowledge";

        TenantContext.set(tenantId);

        ConcurrentLinkedQueue<String> dispatchObservedTenants =
                new ConcurrentLinkedQueue<>();
        ConcurrentLinkedQueue<String> toolDispatchObservedTenants =
                new ConcurrentLinkedQueue<>();

        CompletableFuture<ExternalToolDispatchPort.ApprovalOutcome>
                approvalFuture = new CompletableFuture<>();

        doReturn(false).when(toolPort).isPersonalTool(sharedToolName);
        doReturn(ExternalToolDispatchPort.PolicyDecision.REQUIRE_APPROVAL)
                .when(toolPort)
                .evaluateSharedPolicy(tenantId, "alice",
                        "shared::testserver");
        doReturn(Optional.of("test-fingerprint"))
                .when(toolPort)
                .sharedFingerprint(tenantId, "alice",
                        "shared::testserver");
        doReturn(new ExternalToolDispatchPort.PendingApproval(
                approvalId, approvalFuture))
                .when(toolPort).requestApproval(any());
        // Tool execution future — completed asynchronously on a thread
        // without TenantContext, after executeWithLedger has started the
        // tool. Exercises the 3-arg callTool(name, args, ExecutionControl)
        // path that the orchestrator always takes.
        CompletableFuture<RichToolOutput> toolFuture =
                new CompletableFuture<>();
        ExternalToolDispatchPort.ToolClient mockClient =
                mock(ExternalToolDispatchPort.ToolClient.class);
        doReturn(toolFuture)
                .when(mockClient).callTool(anyString(), any(), any());
        doReturn(Optional.of(mockClient))
                .when(toolPort)
                .resolveSharedClient(tenantId, "alice",
                        "shared::testserver");

        ToolDispatcher observingDispatcher = (call, ctx) -> {
            toolDispatchObservedTenants.add(TenantContext.get());
            return dispatcher.dispatch(call, ctx);
        };

        ToolLoopOrchestrator testOrchestrator =
                new ToolLoopOrchestrator(observingDispatcher,
                        toolProperties);

        AtomicInteger turn = new AtomicInteger();

        ToolDispatchContext context = new ToolDispatchContext(
                tenantId, "alice", null, executionId, "chat",
                null, null, null, executionId);

        ChatCompletionRequest request = new ChatCompletionRequest(
                "test-model",
                List.of(new MessageEntry(
                        LlmRole.USER, "test", null, null)),
                true, null, null, null, null, null, null, null, null);

        ToolLoopOrchestrator.DispatchFunction dispatchFn =
                (req, route, adapter) -> {
            dispatchObservedTenants.add(TenantContext.get());
            int t = turn.getAndIncrement();
            if (t == 0) {
                return Flux.<StreamEvent>just(
                        new StreamEvent.ValidatedToolsEvent(
                                Set.of(sharedToolName, builtInToolName)),
                        new StreamEvent.ToolCallDelta(
                                0, "tool-call-0", sharedToolName,
                                "{\"q\":\"test\"}"),
                        new StreamEvent.FinishEvent(
                                FinishReason.TOOL_CALL, null))
                        .subscribeOn(Schedulers.boundedElastic());
            }
            if (t == 1) {
                return Flux.<StreamEvent>just(
                        new StreamEvent.ValidatedToolsEvent(
                                Set.of(sharedToolName, builtInToolName)),
                        new StreamEvent.ToolCallDelta(
                                0, "tool-call-1", builtInToolName,
                                "{\"query\":\"second\"}"),
                        new StreamEvent.FinishEvent(
                                FinishReason.TOOL_CALL, null))
                        .subscribeOn(Schedulers.boundedElastic());
            }
            return Flux.<StreamEvent>just(new StreamEvent.FinishEvent(
                    FinishReason.STOP, null))
                    .subscribeOn(Schedulers.boundedElastic());
        };

        // Complete the approval on a separate thread that explicitly
        // does NOT have TenantContext. This reproduces the production
        // condition where WebSocket handler threads complete the
        // approval CompletableFuture without ambient tenant context.
        ScheduledExecutorService scheduler =
                Executors.newSingleThreadScheduledExecutor();
        scheduler.schedule(() -> {
            assertThat(TenantContext.get())
                    .as("Approval thread must NOT have TenantContext")
                    .isNull();
            approvalFuture.complete(
                    ExternalToolDispatchPort.ApprovalOutcome.APPROVED);
        }, 200, TimeUnit.MILLISECONDS);

        // Complete the tool execution future on a separate thread that
        // has no ambient TenantContext — exercises the production path
        // where MCP server responses arrive on transport threads.
        scheduler.schedule(() -> {
            assertThat(TenantContext.get())
                    .as("Tool completion thread must NOT have "
                            + "TenantContext")
                    .isNull();
            toolFuture.complete(new RichToolOutput(
                    List.of(new RichToolContent("text", "tool result")),
                    false));
        }, 500, TimeUnit.MILLISECONDS);

        try {
            List<StreamEvent> events = testOrchestrator.execute(
                    request, null, null, context, dispatchFn)
                    .collectList()
                    .block(Duration.ofSeconds(15));

            assertThat(events).isNotNull();
            assertThat(turn.get()).isEqualTo(3);

            // ── Context propagation across all turns ──

            assertThat(dispatchObservedTenants)
                    .as("DispatchFunction must observe tenant on every turn")
                    .hasSize(3)
                    .allMatch(tenantId::equals);

            assertThat(toolDispatchObservedTenants)
                    .as("Tool dispatch must observe tenant on "
                            + "continuation threads")
                    .isNotEmpty()
                    .allMatch(tenantId::equals);

            // ── Exact terminal ledger states in tenant-a's physical DB ──

            String sharedToolState = tenantAJdbc.queryForObject(
                    "SELECT state FROM tool_execution_ledger "
                            + "WHERE execution_id = ? "
                            + "AND tool_call_id = ?",
                    String.class, executionId, "tool-call-0");
            assertThat(sharedToolState)
                    .as("Shared tool (approval→execution→success) "
                            + "must end in SUCCEEDED")
                    .isEqualTo("SUCCEEDED");

            String builtInToolState = tenantAJdbc.queryForObject(
                    "SELECT state FROM tool_execution_ledger "
                            + "WHERE execution_id = ? "
                            + "AND tool_call_id = ?",
                    String.class, executionId, "tool-call-1");
            assertThat(builtInToolState)
                    .as("Built-in tool (no handler) must end in FAILED")
                    .isEqualTo("FAILED");

            // ── Physical isolation: tenant-b must have zero entries ──

            int tenantBRows = tenantBJdbc.queryForObject(
                    "SELECT count(*) FROM tool_execution_ledger "
                            + "WHERE execution_id = ?",
                    Integer.class, executionId);
            assertThat(tenantBRows)
                    .as("Tenant B's physical database must have zero "
                            + "ledger entries for this execution")
                    .isZero();

            int tenantBEvents = tenantBJdbc.queryForObject(
                    "SELECT count(*) FROM tool_execution_events "
                            + "WHERE tool_call_id IN (?, ?)",
                    Integer.class, "tool-call-0", "tool-call-1");
            assertThat(tenantBEvents)
                    .as("Tenant B's physical database must have zero "
                            + "audit events for these tool calls")
                    .isZero();

            // ── Audit events in tenant-a's physical DB ──

            int tenantAEvents = tenantAJdbc.queryForObject(
                    "SELECT count(*) FROM tool_execution_events "
                            + "WHERE tenant_id = ? "
                            + "AND tool_call_id IN (?, ?)",
                    Integer.class, tenantId,
                    "tool-call-0", "tool-call-1");
            assertThat(tenantAEvents)
                    .as("Audit events must be recorded in tenant-a's "
                            + "physical database")
                    .isGreaterThanOrEqualTo(2);

            // All ledger entries carry the correct tenant identity.
            int wrongTenantRows = tenantAJdbc.queryForObject(
                    "SELECT count(*) FROM tool_execution_ledger "
                            + "WHERE execution_id = ? "
                            + "AND tenant_id != ?",
                    Integer.class, executionId, tenantId);
            assertThat(wrongTenantRows)
                    .as("No ledger entries with incorrect tenant")
                    .isZero();

            // ── audit_log persistence (async AuditService worker) ──
            // AuditService drains a LinkedBlockingQueue via a virtual-
            // thread worker with 1-second poll timeout. Poll with a
            // generous deadline to allow the worker to persist.

            int auditLogRows = 0;
            long auditDeadline = System.currentTimeMillis() + 5_000;
            while (System.currentTimeMillis() < auditDeadline) {
                auditLogRows = tenantAJdbc.queryForObject(
                        "SELECT count(*) FROM audit_log "
                                + "WHERE tenant_id = ?",
                        Integer.class, tenantId);
                if (auditLogRows > 0) break;
                Thread.sleep(100);
            }
            assertThat(auditLogRows)
                    .as("Audit log entries must be persisted in "
                            + "tenant-a's physical database")
                    .isGreaterThanOrEqualTo(1);

            int tenantBAuditRows = tenantBJdbc.queryForObject(
                    "SELECT count(*) FROM audit_log "
                            + "WHERE tenant_id = ?",
                    Integer.class, "tenant-b");
            assertThat(tenantBAuditRows)
                    .as("Tenant B must have zero audit_log entries "
                            + "for this execution")
                    .isZero();
        } finally {
            scheduler.shutdownNow();
        }
    }
}
