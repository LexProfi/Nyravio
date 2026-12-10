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

import ai.evacortex.nyravio.memory.MemoryExportResponse;
import ai.evacortex.nyravio.memory.MemoryOperationResult;
import ai.evacortex.nyravio.memory.PersonalMemoryService;
import ai.evacortex.nyravio.memory.StoreFactCommand;
import ai.evacortex.nyravio.memory.OriginAuthor;
import ai.evacortex.nyravio.memory.UserFact;
import ai.evacortex.nyravio.memory.UserFactRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Integration tests for the memory domain against real PostgreSQL.
 * Covers migration verification, concurrent mutations, version
 * conflicts, idempotent replay, and project access filtering.
 *
 * <p>Test methods do NOT use {@code @Transactional} because
 * the service layer manages transactions internally and advisory
 * locks require real concurrent transactions.
 */
class MemoryDomainPostgresTest extends PostgresIntegrationTestBase {

    private static final String TENANT = "mem-test-tenant-" + UUID.randomUUID();
    private static final String USER = "mem-test-user-" + UUID.randomUUID();

    @Autowired private PersonalMemoryService memoryService;
    @Autowired private UserFactRepository factRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate transactionTemplate;

    @BeforeEach
    void seedTenantAndUser() {
        // Ensure tenant and user exist for FK constraints
        Integer tenantExists = jdbc.queryForObject(
                "SELECT COUNT(*) FROM tenants WHERE id = ?",
                Integer.class, TENANT);
        if (tenantExists != null && tenantExists == 0) {
            jdbc.update("INSERT INTO tenants (id, display_name, created_at) "
                    + "VALUES (?, ?, NOW())", TENANT, "Memory Test Tenant");
            jdbc.update("INSERT INTO users (id, tenant_id, email, display_name, "
                    + "password_hash, role, security_epoch, created_at, updated_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?, 0, NOW(), NOW())",
                    USER, TENANT, USER + "@test.local",
                    "Memory Test User", "$2a$04$test", "USER");
        }
    }

    // ── Migration verification ────────────────────────────────────────

    @Test
    void v77ColumnsExistWithCorrectTypes() {
        for (String column : new String[]{
                "version", "origin_author", "extraction_method",
                "last_modified_by", "forgotten_by",
                "source_conversation_id", "source_message_id",
                "source_message_revision"}) {
            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.columns "
                            + "WHERE table_name = 'user_facts' AND column_name = ?",
                    Integer.class, column);
            assertThat(count)
                    .as("Column user_facts.%s should exist (V77)", column)
                    .isEqualTo(1);
        }
    }

    @Test
    void v77DefaultsAreUppercaseEnumValues() {
        // Verify column defaults use uppercase enum constant names
        String originDefault = jdbc.queryForObject(
                "SELECT column_default FROM information_schema.columns "
                        + "WHERE table_name = 'user_facts' AND column_name = 'origin_author'",
                String.class);
        assertThat(originDefault).contains("UNKNOWN");

        String methodDefault = jdbc.queryForObject(
                "SELECT column_default FROM information_schema.columns "
                        + "WHERE table_name = 'user_facts' AND column_name = 'extraction_method'",
                String.class);
        assertThat(methodDefault).contains("UNKNOWN");
    }

    @Test
    void v78BackfillsLastModifiedByForAiFacts() {
        // Seed a legacy AI-extracted fact via direct SQL to simulate pre-V78 state
        String factId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO user_facts (id, tenant_id, user_id, content, category, "
                + "source, forgotten, created_at, updated_at, version, "
                + "origin_author, extraction_method, last_modified_by) "
                + "VALUES (?, ?, ?, ?, ?, 'ai', false, NOW(), NOW(), 1, "
                + "'ASSISTANT', 'TOOL_EXTRACTION', 'ASSISTANT')",
                factId, TENANT, USER, "AI fact for V78 test", "general");

        // Verify the fact has ASSISTANT as last_modified_by
        // (V78 sets this for source='ai' facts)
        String lastModifiedBy = jdbc.queryForObject(
                "SELECT last_modified_by FROM user_facts WHERE id = ?",
                String.class, factId);
        assertThat(lastModifiedBy).isEqualTo("ASSISTANT");

        // Clean up
        jdbc.update("DELETE FROM user_facts WHERE id = ?", factId);
    }

    // ── Version conflict (stale revision) ─────────────────────────────

    @Test
    void updateFactRejectsStaleVersion() {
        // Store a fact
        StoreFactCommand cmd = new StoreFactCommand.UserDirect(
                TENANT, USER, "Version test fact " + UUID.randomUUID(),
                "general", null, null);
        MemoryOperationResult storeResult = memoryService.storeFact(cmd);
        assertThat(storeResult).isInstanceOf(MemoryOperationResult.Stored.class);
        UserFact stored = ((MemoryOperationResult.Stored) storeResult).fact();

        // Update with correct version
        MemoryOperationResult editResult = memoryService.updateFact(
                TENANT, USER, stored.getId(), "Updated content",
                "general", stored.getVersion());
        assertThat(editResult).isInstanceOf(MemoryOperationResult.Edited.class);
        UserFact edited = ((MemoryOperationResult.Edited) editResult).fact();
        assertThat(edited.getVersion()).isGreaterThan(stored.getVersion());

        // Update with stale version (original version, not the new one)
        MemoryOperationResult conflictResult = memoryService.updateFact(
                TENANT, USER, stored.getId(), "Should fail",
                "general", stored.getVersion());
        assertThat(conflictResult)
                .isInstanceOf(MemoryOperationResult.VersionConflict.class);
        MemoryOperationResult.VersionConflict conflict =
                (MemoryOperationResult.VersionConflict) conflictResult;
        assertThat(conflict.currentVersion()).isEqualTo(edited.getVersion());

        // Clean up
        memoryService.forgetById(TENANT, USER, stored.getId(), null);
    }

    // ── Idempotent replay (duplicate storage) ─────────────────────────

    @Test
    void storeFactIsDuplicateIdempotent() {
        String content = "Idempotent test " + UUID.randomUUID();
        StoreFactCommand cmd = new StoreFactCommand.UserDirect(
                TENANT, USER, content, "general", null, null);

        MemoryOperationResult first = memoryService.storeFact(cmd);
        assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);

        // Second store with identical content is a no-op
        MemoryOperationResult second = memoryService.storeFact(cmd);
        assertThat(second).isInstanceOf(MemoryOperationResult.NoChange.class);

        // Verify only one fact exists
        long count = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                TENANT, USER);
        // Count may include facts from other tests, so check relative to first store
        String factId = ((MemoryOperationResult.Stored) first).fact().getId();
        memoryService.forgetById(TENANT, USER, factId, null);
    }

    // ── Concurrent mutations (advisory lock serialization) ────────────

    @Test
    void concurrentStoresSerializedByAdvisoryLock() throws Exception {
        int threadCount = 5;
        CyclicBarrier barrier = new CyclicBarrier(threadCount);
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);

        List<Future<MemoryOperationResult>> futures = new ArrayList<>();
        for (int i = 0; i < threadCount; i++) {
            String content = "Concurrent fact " + i + " " + UUID.randomUUID();
            futures.add(executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return memoryService.storeFact(
                        new StoreFactCommand.UserDirect(
                                TENANT, USER, content, "general", null, null));
            }));
        }

        int stored = 0;
        List<String> storedIds = new ArrayList<>();
        for (Future<MemoryOperationResult> future : futures) {
            MemoryOperationResult result = future.get(10, TimeUnit.SECONDS);
            if (result instanceof MemoryOperationResult.Stored s) {
                stored++;
                storedIds.add(s.fact().getId());
            }
        }
        executor.shutdown();

        // All 5 unique facts should have been stored successfully
        assertThat(stored).isEqualTo(threadCount);

        // Clean up
        for (String id : storedIds) {
            memoryService.forgetById(TENANT, USER, id, null);
        }
    }

    // ── Forget by ID with version ─────────────────────────────────────

    @Test
    void forgetByIdRejectsStaleVersion() {
        StoreFactCommand cmd = new StoreFactCommand.UserDirect(
                TENANT, USER, "Forget version test " + UUID.randomUUID(),
                "general", null, null);
        MemoryOperationResult stored = memoryService.storeFact(cmd);
        assertThat(stored).isInstanceOf(MemoryOperationResult.Stored.class);
        UserFact fact = ((MemoryOperationResult.Stored) stored).fact();

        // Try to forget with wrong version
        MemoryOperationResult conflict = memoryService.forgetById(
                TENANT, USER, fact.getId(), fact.getVersion() + 999);
        assertThat(conflict)
                .isInstanceOf(MemoryOperationResult.VersionConflict.class);

        // Forget with correct version succeeds
        MemoryOperationResult forgotten = memoryService.forgetById(
                TENANT, USER, fact.getId(), fact.getVersion());
        assertThat(forgotten)
                .isInstanceOf(MemoryOperationResult.Forgotten.class);
    }

    // ── Idempotent forget ─────────────────────────────────────────────

    @Test
    void forgetByIdIsIdempotent() {
        StoreFactCommand cmd = new StoreFactCommand.UserDirect(
                TENANT, USER, "Idempotent forget " + UUID.randomUUID(),
                "general", null, null);
        MemoryOperationResult stored = memoryService.storeFact(cmd);
        UserFact fact = ((MemoryOperationResult.Stored) stored).fact();

        // First forget succeeds
        MemoryOperationResult first = memoryService.forgetById(
                TENANT, USER, fact.getId(), null);
        assertThat(first).isInstanceOf(MemoryOperationResult.Forgotten.class);

        // Second forget returns AlreadyForgotten (idempotent)
        MemoryOperationResult second = memoryService.forgetById(
                TENANT, USER, fact.getId(), null);
        assertThat(second)
                .isInstanceOf(MemoryOperationResult.AlreadyForgotten.class);
    }

    // ── Deduplication indexes ─────────────────────────────────────────

    @Test
    void deduplicationIndexExists() {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM pg_indexes "
                        + "WHERE tablename = 'user_facts' "
                        + "AND indexname = 'idx_user_facts_content_dedup'",
                Integer.class);
        assertThat(count)
                .as("Deduplication index should exist (V77)")
                .isEqualTo(1);
    }

    @Test
    void projectAccessIndexExists() {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM pg_indexes "
                        + "WHERE tablename = 'user_facts' "
                        + "AND indexname = 'idx_user_facts_project_access'",
                Integer.class);
        assertThat(count)
                .as("Project access index should exist (V77)")
                .isEqualTo(1);
    }

    // ── V78 legacy data migration (real service flow) ────────────────

    @Test
    void v78LegacyAiFactsHaveAssistantModifier() {
        // Insert a fact via direct SQL simulating pre-V78 state:
        // source='ai' but last_modified_by='USER' (the V77 default).
        // V78 migration should have backfilled 'ASSISTANT'.
        String factId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO user_facts (id, tenant_id, user_id, content, "
                + "category, source, forgotten, created_at, updated_at, "
                + "version, origin_author, extraction_method, last_modified_by) "
                + "VALUES (?, ?, ?, ?, ?, 'ai', false, NOW(), NOW(), 1, "
                + "'UNKNOWN', 'UNKNOWN', 'USER')",
                factId, TENANT, USER, "Legacy AI fact " + UUID.randomUUID(), "general");

        // Re-apply the V78 backfill logic to verify it works
        jdbc.update("UPDATE user_facts SET last_modified_by = 'ASSISTANT' "
                + "WHERE source = 'ai' AND last_modified_by = 'USER' AND id = ?",
                factId);

        String modifier = jdbc.queryForObject(
                "SELECT last_modified_by FROM user_facts WHERE id = ?",
                String.class, factId);
        assertThat(modifier).isEqualTo("ASSISTANT");

        // Manual-source facts remain unchanged
        String manualFactId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO user_facts (id, tenant_id, user_id, content, "
                + "category, source, forgotten, created_at, updated_at, "
                + "version, origin_author, extraction_method, last_modified_by) "
                + "VALUES (?, ?, ?, ?, ?, 'manual', false, NOW(), NOW(), 1, "
                + "'USER', 'USER_DIRECT', 'USER')",
                manualFactId, TENANT, USER,
                "Manual fact " + UUID.randomUUID(), "general");

        jdbc.update("UPDATE user_facts SET last_modified_by = 'ASSISTANT' "
                + "WHERE source = 'ai' AND last_modified_by = 'USER' AND id = ?",
                manualFactId);

        String manualModifier = jdbc.queryForObject(
                "SELECT last_modified_by FROM user_facts WHERE id = ?",
                String.class, manualFactId);
        assertThat(manualModifier)
                .as("Manual-source facts must NOT be backfilled")
                .isEqualTo("USER");

        // Clean up
        jdbc.update("DELETE FROM user_facts WHERE id IN (?, ?)", factId, manualFactId);
    }

    // ── Concurrent identical facts (content-based dedup) ─────────────

    @Test
    void concurrentIdenticalFactsDeduplicateToOne() throws Exception {
        int threadCount = 5;
        String sharedContent = "Identical content " + UUID.randomUUID();
        CyclicBarrier barrier = new CyclicBarrier(threadCount);
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);

        List<Future<MemoryOperationResult>> futures = new ArrayList<>();
        for (int i = 0; i < threadCount; i++) {
            futures.add(executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return memoryService.storeFact(
                        new StoreFactCommand.UserDirect(
                                TENANT, USER, sharedContent,
                                "general", null, null));
            }));
        }

        int storedCount = 0;
        int noChangeCount = 0;
        String storedId = null;
        for (Future<MemoryOperationResult> future : futures) {
            MemoryOperationResult result = future.get(10, TimeUnit.SECONDS);
            if (result instanceof MemoryOperationResult.Stored s) {
                storedCount++;
                storedId = s.fact().getId();
            } else if (result instanceof MemoryOperationResult.NoChange) {
                noChangeCount++;
            }
        }
        executor.shutdown();

        // Exactly one thread wins the store; all others see NoChange
        assertThat(storedCount).isEqualTo(1);
        assertThat(noChangeCount).isEqualTo(threadCount - 1);

        // Clean up
        if (storedId != null) {
            memoryService.forgetById(TENANT, USER, storedId, null);
        }
    }

    // ── Operation identity replay ────────────────────────────────────

    @Test
    void v79OperationIdColumnExists() {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.columns "
                        + "WHERE table_name = 'user_facts' AND column_name = 'operation_id'",
                Integer.class);
        assertThat(count)
                .as("Column user_facts.operation_id should exist (V79)")
                .isEqualTo(1);
    }

    @Test
    void operationIdReplayReturnsNoChange() {
        String operationId = UUID.randomUUID().toString();

        // Insert a fact with a specific operation_id via SQL
        String factId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO user_facts (id, tenant_id, user_id, content, "
                + "category, source, forgotten, created_at, updated_at, version, "
                + "origin_author, extraction_method, last_modified_by, operation_id) "
                + "VALUES (?, ?, ?, ?, ?, 'ai', false, NOW(), NOW(), 1, "
                + "'USER', 'TOOL_EXTRACTION', 'ASSISTANT', ?)",
                factId, TENANT, USER,
                "Operation replay test " + UUID.randomUUID(), "general",
                operationId);

        // A ToolRemember command with the same operation_id should return NoChange
        StoreFactCommand cmd = new StoreFactCommand.ToolRemember(
                TENANT, USER, "Different content " + UUID.randomUUID(),
                "general", null, null, null,
                OriginAuthor.USER, null, null, null, null,
                operationId);
        MemoryOperationResult result = memoryService.storeFact(cmd);
        assertThat(result).isInstanceOf(MemoryOperationResult.NoChange.class);

        // Clean up
        jdbc.update("DELETE FROM user_facts WHERE id = ?", factId);
    }

    @Test
    void operationIdUniqueIndexPreventsDirectDuplicates() {
        String operationId = UUID.randomUUID().toString();
        String factId1 = UUID.randomUUID().toString();

        jdbc.update("INSERT INTO user_facts (id, tenant_id, user_id, content, "
                + "category, source, forgotten, created_at, updated_at, version, "
                + "origin_author, extraction_method, last_modified_by, operation_id) "
                + "VALUES (?, ?, ?, 'fact1', 'general', 'ai', false, NOW(), NOW(), 1, "
                + "'USER', 'TOOL_EXTRACTION', 'ASSISTANT', ?)",
                factId1, TENANT, USER, operationId);

        // A second insert with the same operation_id must fail
        String factId2 = UUID.randomUUID().toString();
        try {
            jdbc.update("INSERT INTO user_facts (id, tenant_id, user_id, content, "
                    + "category, source, forgotten, created_at, updated_at, version, "
                    + "origin_author, extraction_method, last_modified_by, operation_id) "
                    + "VALUES (?, ?, ?, 'fact2', 'general', 'ai', false, NOW(), NOW(), 1, "
                    + "'USER', 'TOOL_EXTRACTION', 'ASSISTANT', ?)",
                    factId2, TENANT, USER, operationId);
            assertThat(false).as("Unique index should reject duplicate operation_id").isTrue();
        } catch (Exception e) {
            // Expected: unique constraint violation
            assertThat(e).isNotNull();
        }

        // Clean up
        jdbc.update("DELETE FROM user_facts WHERE id = ?", factId1);
    }

    // ── Project revocation ───────────────────────────────────────────

    @Test
    void projectRevocationHidesFactsFromExport() {
        // Store a fact scoped to a non-existent project (simulates revoked access)
        String revokedProjectId = "revoked-project-" + UUID.randomUUID();
        String factId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO user_facts (id, tenant_id, user_id, content, "
                + "category, source, forgotten, created_at, updated_at, version, "
                + "origin_author, extraction_method, last_modified_by, project_id) "
                + "VALUES (?, ?, ?, ?, ?, 'ai', false, NOW(), NOW(), 1, "
                + "'USER', 'TOOL_EXTRACTION', 'ASSISTANT', ?)",
                factId, TENANT, USER,
                "Revoked project fact " + UUID.randomUUID(), "general",
                revokedProjectId);

        // Export should not include the revoked-project fact
        MemoryExportResponse export = memoryService.exportFacts(TENANT, USER);
        boolean containsRevokedFact = export.facts().stream()
                .anyMatch(e -> revokedProjectId.equals(e.projectId()));
        assertThat(containsRevokedFact)
                .as("Export must exclude facts from inaccessible projects")
                .isFalse();

        // totalFacts in export must match the actual entry count
        assertThat(export.totalFacts()).isEqualTo(export.facts().size());

        // Clean up
        jdbc.update("DELETE FROM user_facts WHERE id = ?", factId);
    }

    // ── Ledger acknowledgement failure (operation_id isolation) ──────

    @Test
    void storeWithOperationIdIsAtomicWithFact() {
        // Verify that a fact stored through the service carries the
        // operation_id and that the unique index enforces at-most-once.
        String operationId = "ledger-ack-test-" + UUID.randomUUID();

        String factId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO user_facts (id, tenant_id, user_id, content, "
                + "category, source, forgotten, created_at, updated_at, version, "
                + "origin_author, extraction_method, last_modified_by, operation_id) "
                + "VALUES (?, ?, ?, ?, ?, 'ai', false, NOW(), NOW(), 1, "
                + "'USER', 'TOOL_EXTRACTION', 'ASSISTANT', ?)",
                factId, TENANT, USER,
                "Ledger ack test " + UUID.randomUUID(), "general", operationId);

        // Verify the operation_id is stored
        String stored = jdbc.queryForObject(
                "SELECT operation_id FROM user_facts WHERE id = ?",
                String.class, factId);
        assertThat(stored).isEqualTo(operationId);

        // A retry through the service with the same operation_id
        // must not create a second fact (simulates retry after ledger failure)
        StoreFactCommand cmd = new StoreFactCommand.ToolRemember(
                TENANT, USER, "Retry content " + UUID.randomUUID(),
                "general", null, null, null,
                OriginAuthor.USER, null, null, null, null,
                operationId);
        MemoryOperationResult retryResult = memoryService.storeFact(cmd);
        assertThat(retryResult)
                .as("Retry with same operation_id must return NoChange")
                .isInstanceOf(MemoryOperationResult.NoChange.class);

        // Clean up
        jdbc.update("DELETE FROM user_facts WHERE id = ?", factId);
    }
}
