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
import static org.mockito.Mockito.doReturn;

import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.ExternalToolDispatchPort;
import ai.evacortex.nyravio.llm.FinishReason;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.StreamEvent;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import ai.evacortex.nyravio.llm.ToolDispatcher;
import ai.evacortex.nyravio.llm.ToolExecutionProperties;
import ai.evacortex.nyravio.llm.ToolLoopOrchestrator;
import ai.evacortex.nyravio.tenant.TenantContext;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

/**
 * Database-per-tenant PostgreSQL regression test verifying that the execution
 * context snapshot captured at {@link ToolLoopOrchestrator#execute} entry
 * propagates through the entire lifecycle: model dispatch, tool dispatch,
 * approval continuations, and subsequent model iterations.
 *
 * <p>The defect under test: local {@code AsyncContextSnapshot.capture()}
 * calls inside Reactor continuations captured empty context because the
 * continuation thread (boundedElastic) had no ambient TenantContext.
 * The fix passes an authoritative snapshot through the entire lifecycle.
 *
 * <p>Requires Docker for Testcontainers (pgvector/pgvector:pg16).
 */
class ContextLifetimePostgresTest extends PostgresIntegrationTestBase {

    @Autowired private ToolLoopOrchestrator orchestrator;
    @Autowired private ToolDispatcher dispatcher;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ToolExecutionProperties toolProperties;

    @MockitoSpyBean
    private ExternalToolDispatchPort toolPort;

    @AfterEach
    void clearContext() {
        TenantContext.clear();
    }

    /**
     * Exercises the full production path with real PostgreSQL: ToolLoopOrchestrator
     * → ToolDispatcher → ToolExecutionLedger with an asynchronous DispatchFunction
     * that forces Reactor continuation threads, an external tool requiring approval,
     * and a follow-up model iteration.
     */
    @Test
    void authoritativeSnapshotPreservesContextAcrossAsyncContinuationsAndApproval() {
        String tenantId = "test-tenant";
        String executionId = UUID.randomUUID().toString();
        String approvalId = "approval-" + UUID.randomUUID();
        String sharedToolName = "shared::testserver::query";
        String builtInToolName = "search_knowledge";

        TenantContext.set(tenantId);

        ConcurrentLinkedQueue<String> dispatchObservedTenants =
                new ConcurrentLinkedQueue<>();
        ConcurrentLinkedQueue<String> toolDispatchObservedTenants =
                new ConcurrentLinkedQueue<>();

        CompletableFuture<ExternalToolDispatchPort.ApprovalOutcome> approvalFuture =
                new CompletableFuture<>();

        doReturn(false).when(toolPort).isPersonalTool(sharedToolName);
        doReturn(ExternalToolDispatchPort.PolicyDecision.REQUIRE_APPROVAL)
                .when(toolPort)
                .evaluateSharedPolicy(tenantId, "alice", "shared::testserver");
        doReturn(Optional.of("test-fingerprint"))
                .when(toolPort)
                .sharedFingerprint(tenantId, "alice", "shared::testserver");
        doReturn(new ExternalToolDispatchPort.PendingApproval(
                approvalId, approvalFuture))
                .when(toolPort).requestApproval(any());
        doReturn(Optional.empty())
                .when(toolPort)
                .resolveSharedClient(tenantId, "alice", "shared::testserver");

        ToolDispatcher observingDispatcher = (call, ctx) -> {
            toolDispatchObservedTenants.add(TenantContext.get());
            return dispatcher.dispatch(call, ctx);
        };

        ToolLoopOrchestrator testOrchestrator =
                new ToolLoopOrchestrator(observingDispatcher, toolProperties);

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

        ScheduledExecutorService scheduler =
                Executors.newSingleThreadScheduledExecutor();
        scheduler.schedule(
                () -> approvalFuture.complete(
                        ExternalToolDispatchPort.ApprovalOutcome.APPROVED),
                200, TimeUnit.MILLISECONDS);

        try {
            List<StreamEvent> events = testOrchestrator.execute(
                    request, null, null, context, dispatchFn)
                    .collectList()
                    .block(Duration.ofSeconds(15));

            assertThat(events).isNotNull();
            assertThat(turn.get()).isEqualTo(3);

            assertThat(dispatchObservedTenants)
                    .as("DispatchFunction must observe tenant on every turn")
                    .hasSize(3)
                    .allMatch(tenantId::equals);

            assertThat(toolDispatchObservedTenants)
                    .as("Tool dispatch must observe tenant on continuation "
                            + "threads")
                    .isNotEmpty()
                    .allMatch(tenantId::equals);

            int ledgerRows = jdbc.queryForObject(
                    "SELECT count(*) FROM tool_execution_ledger "
                            + "WHERE execution_id = ? AND tenant_id = ?",
                    Integer.class, executionId, tenantId);
            assertThat(ledgerRows)
                    .as("Ledger must record entries with correct tenant")
                    .isGreaterThanOrEqualTo(2);

            int wrongTenantRows = jdbc.queryForObject(
                    "SELECT count(*) FROM tool_execution_ledger "
                            + "WHERE execution_id = ? AND tenant_id != ?",
                    Integer.class, executionId, tenantId);
            assertThat(wrongTenantRows)
                    .as("No ledger entries with incorrect tenant")
                    .isZero();

            int auditRows = jdbc.queryForObject(
                    "SELECT count(*) FROM tool_execution_events "
                            + "WHERE tenant_id = ? AND tool_call_id IN (?, ?)",
                    Integer.class, tenantId, "tool-call-0", "tool-call-1");
            assertThat(auditRows)
                    .as("Audit events must be recorded with correct tenant")
                    .isGreaterThanOrEqualTo(2);
        } finally {
            scheduler.shutdownNow();
        }
    }
}
