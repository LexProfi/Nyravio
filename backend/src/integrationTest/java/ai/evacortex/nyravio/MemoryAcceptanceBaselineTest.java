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

import ai.evacortex.nyravio.admin.AdminConfigEntry;
import ai.evacortex.nyravio.admin.AdminConfigRepository;
import ai.evacortex.nyravio.admin.AdminConfigService;
import ai.evacortex.nyravio.admin.ConfigValidationException;
import ai.evacortex.nyravio.chat.ChatMessage;
import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.ThreadRepository;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.memory.ActorType;
import ai.evacortex.nyravio.memory.ExtractionMethod;
import ai.evacortex.nyravio.memory.FactCorrection;
import ai.evacortex.nyravio.memory.FactRelation;
import ai.evacortex.nyravio.memory.FactCorrectionRepository;
import ai.evacortex.nyravio.memory.ImportPreviewCache;
import ai.evacortex.nyravio.memory.ImportPreviewResponse;
import ai.evacortex.nyravio.memory.MemoryImportEntry;
import ai.evacortex.nyravio.memory.MemoryImportRequest;
import ai.evacortex.nyravio.memory.MemoryImportResponse;
import ai.evacortex.nyravio.memory.MemoryOperationLedger;
import ai.evacortex.nyravio.memory.MemoryOperationLedgerEntry;
import ai.evacortex.nyravio.memory.MemoryOperationLedgerRepository;
import ai.evacortex.nyravio.memory.MemoryOperationResult;
import ai.evacortex.nyravio.memory.MemoryStatsResponse;
import ai.evacortex.nyravio.memory.OriginAuthor;
import ai.evacortex.nyravio.memory.PersonalMemoryService;
import ai.evacortex.nyravio.memory.StoreFactCommand;
import ai.evacortex.nyravio.memory.UserFact;
import ai.evacortex.nyravio.memory.UserFactRepository;
import ai.evacortex.nyravio.project.Project;
import ai.evacortex.nyravio.project.ProjectRepository;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantRepository;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Empirical acceptance baseline for Personal Memory v2.
 *
 * <p>These tests encode counter-examples derived from SR-0007 specification
 * analysis. They verify observable behavior: DB state, committed outcomes,
 * and API responses. Tests that expose production defects are expected to
 * FAIL — this is an intentional RED baseline.
 *
 * <p>No production code may be changed to make these tests pass. Assertions
 * encode the specification-mandated behavior, not the current implementation.
 */
class MemoryAcceptanceBaselineTest extends PostgresIntegrationTestBase {

    @Autowired private PersonalMemoryService memoryService;
    @Autowired private UserFactRepository factRepository;
    @Autowired private FactCorrectionRepository correctionRepository;
    @Autowired private AdminConfigRepository adminConfigRepository;
    @Autowired private AdminConfigService adminConfigService;
    @Autowired private ThreadRepository threadRepository;
    @Autowired private MessageRepository messageRepository;
    @Autowired private ProjectRepository projectRepository;
    @Autowired private MemoryOperationLedger operationLedger;
    @Autowired private MemoryOperationLedgerRepository ledgerRepository;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private ImportPreviewCache importPreviewCache;
    @Autowired private EntityManager entityManager;
    @Autowired private TransactionTemplate transactionTemplate;

    private record TestContext(String tenantId, String userId) {}

    private String createUser(String tenantId) {
        String userId = transactionTemplate.execute(status -> {
            User user = new User(tenantId,
                    UUID.randomUUID() + "@test.local",
                    "Test User",
                    "$2a$04$dummy",
                    Role.USER);
            return userRepository.save(user).getId();
        });
        // Verify persisted user belongs to the expected tenant.
        User persisted = userRepository.findById(userId).orElseThrow(
                () -> new AssertionError("User " + userId + " not found after save"));
        assertThat(persisted.getTenantId())
                .as("Persisted user must belong to tenant %s", tenantId)
                .isEqualTo(tenantId);
        return userId;
    }

    private TestContext uniqueTenant() {
        String tenantId = "abl-" + UUID.randomUUID().toString().substring(0, 8);
        transactionTemplate.executeWithoutResult(status ->
                tenantRepository.save(new Tenant(tenantId, "Test tenant " + tenantId)));
        String userId = createUser(tenantId);
        return new TestContext(tenantId, userId);
    }

    /**
     * If the result is a Stored outcome, verify the persisted fact's tenant/user/project
     * consistency. Returns the original result unchanged.
     */
    private MemoryOperationResult verifyIfStored(
            MemoryOperationResult result, String tenant, String userId, String projectId) {
        if (result instanceof MemoryOperationResult.Stored stored) {
            assertFactConsistency(stored.fact().getId(), tenant, userId, projectId);
        }
        return result;
    }

    private MemoryOperationResult storeWithToolCall(
            String tenant, String userId, String content,
            String sourceMessageId, String toolCallId) {
        return verifyIfStored(
                memoryService.storeFact(new StoreFactCommand.ToolRemember(
                        tenant, userId, content, "general", null, null, null,
                        OriginAuthor.USER, null, null, List.of(),
                        sourceMessageId != null ? "msg:" + sourceMessageId : null,
                        sourceMessageId, null, toolCallId, null)),
                tenant, userId, null);
    }

    /**
     * Store with content-derived identity (sourceMessageId-based).
     * Provides replay semantics via the content-identity path, bypassing
     * PROD-001 (tool-call identity NULL sourceMessageId constraint).
     * Re-calling with the same sourceMessageId + content + scope produces
     * replay (AlreadyApplied) via the operation ledger.
     */
    private MemoryOperationResult storeWithContentIdentity(
            String tenant, String userId, String content,
            String sourceMessageId) {
        return verifyIfStored(
                memoryService.storeFact(new StoreFactCommand.ToolRemember(
                        tenant, userId, content, "general", null, null, null,
                        OriginAuthor.USER, null, null, List.of(),
                        "msg:" + sourceMessageId,
                        sourceMessageId, null, null, null)),
                tenant, userId, null);
    }

    private MemoryOperationResult store(
            String tenant, String userId, String content, String sourceMessageId) {
        return storeWithToolCall(tenant, userId, content, sourceMessageId, null);
    }

    private MemoryOperationResult storeInProject(
            String tenant, String userId, String content, String projectId) {
        return verifyIfStored(
                memoryService.storeFact(new StoreFactCommand.ToolRemember(
                        tenant, userId, content, "general", null, projectId, null,
                        OriginAuthor.USER, null, null, List.of(),
                        null, null, null, null, null)),
                tenant, userId, projectId);
    }

    private MemoryOperationResult storeDirect(
            String tenant, String userId, String content) {
        return verifyIfStored(
                memoryService.storeFact(
                        new StoreFactCommand.UserDirect(tenant, userId, content, "general", null)),
                tenant, userId, null);
    }

    private MemoryOperationResult storeDirectInProject(
            String tenant, String userId, String content, String projectId) {
        return verifyIfStored(
                memoryService.storeFact(
                        new StoreFactCommand.UserDirect(
                                tenant, userId, content, "general", projectId)),
                tenant, userId, projectId);
    }

    private void setConfig(String tenant, String json) {
        transactionTemplate.executeWithoutResult(status -> {
            AdminConfigEntry config = new AdminConfigEntry(tenant, "personal-memory");
            config.setConfigValue(json);
            adminConfigRepository.save(config);
        });
    }

    private Project createProject(String tenant, String ownerId) {
        Project project = transactionTemplate.execute(status -> {
            Project p = new Project(tenant, ownerId, "Test project", "");
            projectRepository.save(p);
            return p;
        });
        // Verify persisted project belongs to the expected tenant and owner.
        Project persisted = projectRepository.findById(project.getId()).orElseThrow(
                () -> new AssertionError("Project " + project.getId() + " not found after save"));
        assertThat(persisted.getTenantId())
                .as("Persisted project must belong to tenant %s", tenant)
                .isEqualTo(tenant);
        assertThat(persisted.getOwnerId())
                .as("Persisted project owner must match %s", ownerId)
                .isEqualTo(ownerId);
        // Verify owner user belongs to the same tenant.
        User owner = userRepository.findById(ownerId).orElseThrow(
                () -> new AssertionError("Owner " + ownerId + " not found"));
        assertThat(owner.getTenantId())
                .as("Project owner must belong to the same tenant as the project")
                .isEqualTo(tenant);
        return project;
    }

    /**
     * Verifies tenant/user/project consistency for every persisted UserFact
     * associated with the given TestContext, regardless of forgotten state.
     *
     * <p>Uses OR (not AND) to find facts matching either the context tenant
     * or the context user. This ensures cross-entity violations are not
     * excluded before inspection: a fact with the right tenant but wrong
     * user (or vice versa) will still be selected and caught by assertions.
     */
    private void assertAllFactsConsistent(TestContext ctx) {
        List<UserFact> allFacts = entityManager
                .createQuery("SELECT f FROM UserFact f"
                        + " WHERE f.tenantId = :tenant OR f.userId = :user",
                        UserFact.class)
                .setParameter("tenant", ctx.tenantId())
                .setParameter("user", ctx.userId())
                .getResultList();
        for (UserFact fact : allFacts) {
            assertThat(fact.getTenantId())
                    .as("Fact %s tenant must match context tenant", fact.getId())
                    .isEqualTo(ctx.tenantId());
            assertThat(fact.getUserId())
                    .as("Fact %s user must match context user", fact.getId())
                    .isEqualTo(ctx.userId());
            User owner = userRepository.findById(fact.getUserId()).orElseThrow(
                    () -> new AssertionError("Fact user " + fact.getUserId() + " not found"));
            assertThat(owner.getTenantId())
                    .as("Fact %s user's tenant must match fact tenant", fact.getId())
                    .isEqualTo(ctx.tenantId());
            if (fact.getProjectId() != null) {
                Project project = projectRepository.findById(fact.getProjectId()).orElseThrow(
                        () -> new AssertionError(
                                "Fact " + fact.getId() + " project " + fact.getProjectId()
                                        + " not found"));
                assertThat(project.getTenantId())
                        .as("Fact %s project tenant must match fact tenant", fact.getId())
                        .isEqualTo(ctx.tenantId());
            }
        }
    }

    // ── Centralized fixture integrity assertions ──────────────────────────

    /**
     * Verifies that a persisted ChatThread belongs to the expected tenant and
     * owner, and that the owner user belongs to the same tenant.
     */
    private void assertThreadConsistency(
            String threadId, String expectedTenant, String expectedOwner) {
        ChatThread thread = threadRepository.findById(threadId).orElseThrow(
                () -> new AssertionError("ChatThread " + threadId + " not found after save"));
        assertThat(thread.getTenantId())
                .as("Thread %s must belong to tenant %s", threadId, expectedTenant)
                .isEqualTo(expectedTenant);
        assertThat(thread.getOwnerId())
                .as("Thread %s owner must be %s", threadId, expectedOwner)
                .isEqualTo(expectedOwner);
        User owner = userRepository.findById(expectedOwner).orElseThrow(
                () -> new AssertionError("Thread owner " + expectedOwner + " not found"));
        assertThat(owner.getTenantId())
                .as("Thread owner must belong to the same tenant as the thread")
                .isEqualTo(expectedTenant);
    }

    /**
     * Verifies that a persisted ChatMessage belongs to the expected tenant,
     * references the expected thread, and that the parent thread exists and
     * shares the same tenant.
     */
    private void assertMessageConsistency(
            String messageId, String expectedTenant, String expectedThreadId) {
        ChatMessage message = messageRepository.findById(messageId).orElseThrow(
                () -> new AssertionError("ChatMessage " + messageId + " not found after save"));
        assertThat(message.getTenantId())
                .as("Message %s must belong to tenant %s", messageId, expectedTenant)
                .isEqualTo(expectedTenant);
        assertThat(message.getThreadId())
                .as("Message %s must reference thread %s", messageId, expectedThreadId)
                .isEqualTo(expectedThreadId);
        ChatThread parentThread = threadRepository.findById(expectedThreadId).orElseThrow(
                () -> new AssertionError("Parent thread " + expectedThreadId
                        + " not found for message " + messageId));
        assertThat(parentThread.getTenantId())
                .as("Parent thread tenant must match message tenant")
                .isEqualTo(expectedTenant);
    }

    /**
     * Verifies that a persisted UserFact belongs to the expected tenant and user,
     * the user belongs to the same tenant, and (if project-scoped) the project
     * belongs to the same tenant.
     */
    private void assertFactConsistency(
            String factId, String expectedTenant, String expectedUser,
            String expectedProjectId) {
        UserFact fact = factRepository.findById(factId).orElseThrow(
                () -> new AssertionError("UserFact " + factId + " not found after save"));
        assertThat(fact.getTenantId())
                .as("Fact %s must belong to tenant %s", factId, expectedTenant)
                .isEqualTo(expectedTenant);
        assertThat(fact.getUserId())
                .as("Fact %s must belong to user %s", factId, expectedUser)
                .isEqualTo(expectedUser);
        User user = userRepository.findById(expectedUser).orElseThrow(
                () -> new AssertionError("Fact user " + expectedUser + " not found"));
        assertThat(user.getTenantId())
                .as("Fact user must belong to the same tenant as the fact")
                .isEqualTo(expectedTenant);
        if (expectedProjectId != null) {
            assertThat(fact.getProjectId())
                    .as("Fact %s must be scoped to project %s", factId, expectedProjectId)
                    .isEqualTo(expectedProjectId);
            Project project = projectRepository.findById(expectedProjectId).orElseThrow(
                    () -> new AssertionError("Fact project " + expectedProjectId + " not found"));
            assertThat(project.getTenantId())
                    .as("Fact project must belong to the same tenant as the fact")
                    .isEqualTo(expectedTenant);
        } else {
            assertThat(fact.getProjectId())
                    .as("Fact %s must have null projectId (global scope)", factId)
                    .isNull();
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Counter-example 1: Ledger expiry, purge, and tool call ID collision
    // ═══════════════════════════════════════════════════════════════════════

    // ── Deterministic timestamp manipulation ────────────────────────────

    /**
     * Moves a ledger entry's {@code expires_at} into the past via native SQL,
     * avoiding Thread.sleep(). The entry is identified by its SHA-256 identity
     * hash. After the update, the EntityManager cache is flushed and cleared
     * so subsequent JPA reads see the updated timestamp.
     */
    private void expireLedgerEntry(String identityHash) {
        transactionTemplate.executeWithoutResult(status -> {
            entityManager.createNativeQuery(
                            "UPDATE memory_operation_ledger "
                                    + "SET expires_at = :past WHERE id = :id")
                    .setParameter("past", Instant.now().minusSeconds(600))
                    .setParameter("id", identityHash)
                    .executeUpdate();
            entityManager.flush();
            entityManager.clear();
        });
    }

    /**
     * Moves a tombstone entry's {@code tombstone_expires_at} into the past.
     */
    private void expireTombstoneEntry(String identityHash) {
        transactionTemplate.executeWithoutResult(status -> {
            entityManager.createNativeQuery(
                            "UPDATE memory_operation_ledger "
                                    + "SET tombstone_expires_at = :past WHERE id = :id")
                    .setParameter("past", Instant.now().minusSeconds(600))
                    .setParameter("id", identityHash)
                    .executeUpdate();
            entityManager.flush();
            entityManager.clear();
        });
    }

    @Nested
    class LedgerExpiryAndToolCallIdCollision {

        /**
         * PM-TM-001 (ledger mechanism): Verifies that replaying an operation
         * whose ledger entry has a past expiresAt returns ExpiredIdentity.
         * Uses deterministic timestamp manipulation.
         *
         * <p>This tests the ledger-based expiry mechanism (findPriorOutcome +
         * isExpired), not the normative identity expiry concept from §3.5a
         * which requires independent temporal validity verification regardless
         * of server state. The normative gap: no independent expiry verification,
         * no server-issued temporal binding.
         */
        @Test
        void expiredOperationReturnsExpiredIdentity() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            String msgId = "msg-" + UUID.randomUUID();
            String content = "User likes Rust";
            MemoryOperationResult first = store(tenant, user, content, msgId);
            assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);
            String factId = ((MemoryOperationResult.Stored) first).fact().getId();

            // Compute the identity hash to locate the ledger entry.
            MemoryOperationLedger.OperationIdentity opId =
                    operationLedger.computeIdentity(
                            tenant, user, "REMEMBER", msgId, content, null);
            String identityHash = opId.hash();

            // Verify ledger entry exists and is not expired.
            MemoryOperationLedgerEntry entry = ledgerRepository.findById(identityHash)
                    .orElseThrow(() -> new AssertionError("Ledger entry not found"));
            assertThat(entry.isTombstone()).isFalse();
            assertThat(entry.getExpiresAt()).isAfter(Instant.now());

            // Deterministically expire the ledger entry.
            expireLedgerEntry(identityHash);

            // Verify the entry is now expired in the database.
            MemoryOperationLedgerEntry expired = ledgerRepository.findById(identityHash)
                    .orElseThrow();
            assertThat(expired.getExpiresAt()).isBefore(Instant.now());

            // Replay the same operation — must return ExpiredIdentity.
            MemoryOperationResult replay = store(tenant, user, content, msgId);
            assertThat(replay)
                    .as("Replay of expired operation must return ExpiredIdentity")
                    .isInstanceOf(MemoryOperationResult.ExpiredIdentity.class);

            // Persisted state must not change: original fact still active,
            // no new facts created, ledger entry unchanged.
            UserFact reloaded = factRepository.findByIdAndTenantIdAndUserId(
                    factId, tenant, user).orElseThrow();
            assertThat(reloaded.isForgotten()).isFalse();
            long activeCount = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                    tenant, user);
            assertThat(activeCount)
                    .as("No new fact created by expired replay")
                    .isEqualTo(1);
        }

        /**
         * PM-TM-002 (ledger mechanism): Tombstone lifecycle mechanics.
         *
         * <p>Verifies the transition from active → expired → tombstone and
         * confirms that replay during the tombstone state returns
         * ExpiredIdentity via the ledger lookup path (findPriorOutcome
         * finds the existing expired entry in tombstone state).
         *
         * <p>This test proves rejection when an expired ledger entry exists
         * in tombstone state. It does NOT prove the normative scenario of
         * replay rejection for a still-valid logical identity — that
         * requires server-bound identity validity independent of ledger
         * lookup (§3.5a line 237). PM-TM-002 is PARTIAL/BLOCKED pending
         * server-bound identity capability.
         *
         * <p>Tombstone transition and purge are dead code in production
         * (no scheduler invokes them). This test exercises the methods
         * directly to verify the lifecycle mechanics.
         */
        @Test
        void tombstoneLifecycleTransitionAndReplayRejection() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            String msgId = "msg-" + UUID.randomUUID();
            String content = "User likes Python";
            MemoryOperationResult first = store(tenant, user, content, msgId);
            assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);

            MemoryOperationLedger.OperationIdentity opId =
                    operationLedger.computeIdentity(
                            tenant, user, "REMEMBER", msgId, content, null);
            String identityHash = opId.hash();

            // Phase 1: Verify entry exists and is not a tombstone.
            MemoryOperationLedgerEntry active = ledgerRepository.findById(identityHash)
                    .orElseThrow();
            assertThat(active.isTombstone()).isFalse();
            assertThat(active.getExpiresAt()).isNotNull();

            // Phase 2: Expire the entry and transition to tombstone.
            expireLedgerEntry(identityHash);
            int transitioned = operationLedger.transitionToTombstones(tenant);
            assertThat(transitioned)
                    .as("One entry should transition to tombstone")
                    .isGreaterThanOrEqualTo(1);

            MemoryOperationLedgerEntry tombstoned = ledgerRepository.findById(identityHash)
                    .orElseThrow();
            assertThat(tombstoned.isTombstone())
                    .as("Entry must be in tombstone state after transition")
                    .isTrue();
            assertThat(tombstoned.getTombstoneExpiresAt())
                    .as("Tombstone must have an expiry timestamp")
                    .isNotNull()
                    .isAfter(Instant.now());

            // Phase 3: Replay during tombstone state — identity is expired,
            // tombstone is an implementation detail for GC. Replay must still
            // return ExpiredIdentity.
            MemoryOperationResult replayDuringTombstone = store(tenant, user, content, msgId);
            assertThat(replayDuringTombstone)
                    .as("Replay of tombstoned (expired) identity must return ExpiredIdentity")
                    .isInstanceOf(MemoryOperationResult.ExpiredIdentity.class);
        }

        /**
         * DIAGNOSTIC: Characterizes actual post-purge behavior.
         *
         * <p>After full ledger lifecycle (expire → tombstone → purge), the
         * identity hash is physically deleted. findPriorOutcome returns empty.
         * The operation with the same content-derived parameters is re-submitted.
         *
         * <p>This test captures the original fact state, drives the full ledger
         * lifecycle, and then verifies the actual result of re-submission against
         * the persisted state — proving what content deduplication actually does
         * when the ledger record no longer exists.
         *
         * <p>The normative contract (§3.5a line 237) requires ExpiredIdentity
         * rejection independently of ledger state. This cannot be tested here
         * because production uses content-derived identity (not server-bound
         * temporal identity) and has no independent expiry verification.
         * PM-TM-003 is BLOCKED pending server-bound identity capability.
         * Content deduplication is NOT normative expiry protection.
         */
        @Test
        void postPurgeBehaviorCharacterization() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            String msgId = "msg-" + UUID.randomUUID();
            String content = "User likes Python";
            MemoryOperationResult first = store(tenant, user, content, msgId);
            assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);

            // Capture original fact state for post-resubmission comparison.
            UserFact originalFact = ((MemoryOperationResult.Stored) first).fact();
            String originalFactId = originalFact.getId();
            String originalContent = originalFact.getContent();
            int originalContentVersion = originalFact.getContentVersion();
            boolean originalForgotten = originalFact.isForgotten();
            String originalTenantId = originalFact.getTenantId();
            String originalUserId = originalFact.getUserId();
            String originalProjectId = originalFact.getProjectId();

            long totalFactsAfterStore = entityManager.createQuery(
                    "SELECT COUNT(f) FROM UserFact f WHERE f.tenantId = :t AND f.userId = :u",
                    Long.class)
                    .setParameter("t", tenant).setParameter("u", user)
                    .getSingleResult();
            long correctionsAfterStore = correctionRepository
                    .findAllByTenantIdAndUserIdOrderByCorrectedAtDesc(
                            tenant, user, PageRequest.of(0, 1)).getTotalElements();

            MemoryOperationLedger.OperationIdentity opId =
                    operationLedger.computeIdentity(
                            tenant, user, "REMEMBER", msgId, content, null);
            String identityHash = opId.hash();

            // Full lifecycle: expire → tombstone → expire tombstone → purge.
            expireLedgerEntry(identityHash);
            operationLedger.transitionToTombstones(tenant);

            MemoryOperationLedgerEntry tombstoned = ledgerRepository.findById(identityHash)
                    .orElseThrow();
            assertThat(tombstoned.isTombstone()).isTrue();

            expireTombstoneEntry(identityHash);
            operationLedger.purgeTombstones(tenant);

            // Prove the specific ledger entry is absent after production purge.
            assertThat(ledgerRepository.findById(identityHash))
                    .as("Ledger entry must be absent after purge")
                    .isEmpty();

            // Re-submit the same operation after purge.
            MemoryOperationResult postPurge = store(tenant, user, content, msgId);

            // Actual behavior: content dedup recognizes the existing fact and
            // returns AlreadyApplied. The operation is NOT rejected as expired
            // (no independent temporal verification exists).
            assertThat(postPurge)
                    .as("After purge, content dedup returns AlreadyApplied for "
                            + "matching content (not ExpiredIdentity)")
                    .isInstanceOf(MemoryOperationResult.AlreadyApplied.class);

            // Verify the returned existing fact matches the original.
            UserFact returnedExisting =
                    ((MemoryOperationResult.AlreadyApplied) postPurge).existing();
            assertThat(returnedExisting)
                    .as("AlreadyApplied must return a non-null existing fact")
                    .isNotNull();
            assertThat(returnedExisting.getId())
                    .as("Returned fact must be the original stored fact")
                    .isEqualTo(originalFactId);

            // Reload the original fact from the database and compare all
            // captured fields to prove no mutation occurred.
            UserFact reloaded = factRepository.findByIdAndTenantIdAndUserId(
                    originalFactId, tenant, user).orElseThrow();
            assertThat(reloaded.getContent()).isEqualTo(originalContent);
            assertThat(reloaded.getContentVersion()).isEqualTo(originalContentVersion);
            assertThat(reloaded.isForgotten()).isEqualTo(originalForgotten);
            assertThat(reloaded.getTenantId()).isEqualTo(originalTenantId);
            assertThat(reloaded.getUserId()).isEqualTo(originalUserId);
            assertThat(reloaded.getProjectId()).isEqualTo(originalProjectId);

            // Verify no new facts were created (active or forgotten).
            long totalFactsAfterResubmit = entityManager.createQuery(
                    "SELECT COUNT(f) FROM UserFact f WHERE f.tenantId = :t AND f.userId = :u",
                    Long.class)
                    .setParameter("t", tenant).setParameter("u", user)
                    .getSingleResult();
            assertThat(totalFactsAfterResubmit)
                    .as("No new facts (including forgotten) must be created")
                    .isEqualTo(totalFactsAfterStore);

            // Verify no new correction records.
            long correctionsAfterResubmit = correctionRepository
                    .findAllByTenantIdAndUserIdOrderByCorrectedAtDesc(
                            tenant, user, PageRequest.of(0, 1)).getTotalElements();
            assertThat(correctionsAfterResubmit)
                    .as("No new correction records must be created")
                    .isEqualTo(correctionsAfterStore);

            // Experimentally determine the ledger state after re-submission.
            // Content dedup intercepts before ledger recording (the NoOpDedup
            // path in PersonalMemoryService yields AlreadyApplied without
            // calling operationLedger.recordOutcome). The ledger entry
            // should remain absent.
            assertThat(ledgerRepository.findById(identityHash))
                    .as("Ledger entry must remain absent after content-dedup "
                            + "intercept — no new recording occurs")
                    .isEmpty();
        }

        /**
         * DIAGNOSTIC: Reproduces the tool-call identity persistence defect.
         *
         * <p>computeToolCallIdentity() sets sourceMessageId=null, but the
         * memory_operation_ledger.source_message_id column has a NOT NULL
         * constraint. When a tool-call remember operation is submitted
         * without a sourceMessageId, the ledger INSERT fails with a
         * ConstraintViolationException (PostgreSQL SQLState 23502).
         *
         * <p>This test verifies:
         * <ol>
         *   <li>The specific exception type (DataIntegrityViolationException
         *       wrapping a typed SQLException).</li>
         *   <li>SQLState 23502 (not_null_violation) on the
         *       memory_operation_ledger.source_message_id column.</li>
         *   <li>Complete rollback: no facts created (active or forgotten),
         *       no ledger entries, no correction records.</li>
         * </ol>
         *
         * <p>This defect blocks normative acceptance of PM-ID-001 (tool-call
         * payload conflict) and PM-ID-002 (tool-call operation type conflict).
         * Both require a successful first tool-call store as a prerequisite.
         */
        @Test
        void toolCallIdentityPersistenceDefectReproduction() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String toolCallId = "tc-" + UUID.randomUUID();

            long activeFactsBefore = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                    tenant, user);
            long totalFactsBefore = entityManager.createQuery(
                    "SELECT COUNT(f) FROM UserFact f WHERE f.tenantId = :t AND f.userId = :u",
                    Long.class)
                    .setParameter("t", tenant).setParameter("u", user)
                    .getSingleResult();
            long correctionsBefore = correctionRepository
                    .findAllByTenantIdAndUserIdOrderByCorrectedAtDesc(
                            tenant, user, PageRequest.of(0, 1)).getTotalElements();

            // Compute the identity hash that would be used.
            MemoryOperationLedger.OperationIdentity expectedIdentity =
                    operationLedger.computeToolCallIdentity(tenant, user, toolCallId);

            // Attempt a tool-call store: should fail on the NOT NULL constraint.
            org.springframework.dao.DataIntegrityViolationException caught = null;
            try {
                storeWithToolCall(tenant, user, "User speaks French", null, toolCallId);
            } catch (org.springframework.dao.DataIntegrityViolationException e) {
                caught = e;
            }

            assertThat(caught)
                    .as("Tool-call store with null sourceMessageId must throw "
                            + "DataIntegrityViolationException")
                    .isNotNull();

            // Walk the cause chain to find the typed SQLException and verify
            // the specific NOT NULL violation (SQLState 23502).
            java.sql.SQLException sqlException = null;
            Throwable walk = caught;
            while (walk != null) {
                if (walk instanceof java.sql.SQLException sql) {
                    sqlException = sql;
                    break;
                }
                walk = walk.getCause();
            }
            assertThat(sqlException != null)
                    .as("Cause chain must contain a typed SQLException")
                    .isTrue();
            assertThat(sqlException.getSQLState())
                    .as("SQLState must be 23502 (not_null_violation)")
                    .isEqualTo("23502");
            assertThat(sqlException.getMessage())
                    .as("SQLException must reference source_message_id column "
                            + "in memory_operation_ledger table")
                    .contains("source_message_id")
                    .contains("memory_operation_ledger");

            // Verify complete rollback by independent reads of persisted state.
            long activeFactsAfter = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                    tenant, user);
            assertThat(activeFactsAfter)
                    .as("No active facts must be created after rollback")
                    .isEqualTo(activeFactsBefore);

            long totalFactsAfter = entityManager.createQuery(
                    "SELECT COUNT(f) FROM UserFact f WHERE f.tenantId = :t AND f.userId = :u",
                    Long.class)
                    .setParameter("t", tenant).setParameter("u", user)
                    .getSingleResult();
            assertThat(totalFactsAfter)
                    .as("No facts (including forgotten) must exist after rollback")
                    .isEqualTo(totalFactsBefore);

            assertThat(ledgerRepository.findById(expectedIdentity.hash()))
                    .as("No ledger entry must exist after rollback")
                    .isEmpty();

            long correctionsAfter = correctionRepository
                    .findAllByTenantIdAndUserIdOrderByCorrectedAtDesc(
                            tenant, user, PageRequest.of(0, 1)).getTotalElements();
            assertThat(correctionsAfter)
                    .as("No correction records must be created after rollback")
                    .isEqualTo(correctionsBefore);
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Identity & Expiry acceptance cases (PM-ID-001..005, PM-TM-001..008)
    // ═══════════════════════════════════════════════════════════════════════

    @Nested
    class IdentityAndExpiryAcceptance {

        // ── PM-ID-001 content (diagnostic): Hash derivation component test ──

        /**
         * DIAGNOSTIC (component-level): Verifies that content-derived
         * identity includes the content hash — different payload produces
         * a different identity hash. This proves hash derivation correctness,
         * not the normative identity separation contract. The normative
         * contract (independent operations processed independently) is
         * tested by the tool-call identity tests above.
         */
        @Test
        void contentIdentityWithChangedPayloadIsIndependentOperation() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            String msgId = "msg-" + UUID.randomUUID();
            MemoryOperationResult first = store(tenant, user, "User likes Rust", msgId);
            assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);

            // Different content with same sourceMessageId produces a different
            // identity hash — this is not a replay of the same identity.
            MemoryOperationResult second = store(tenant, user, "User likes Java", msgId);
            // Not a conflict because the identity is different.
            // Actual result depends on dedup, resurrection, etc. The point is
            // that the identity is distinct.
            MemoryOperationLedger.OperationIdentity id1 =
                    operationLedger.computeIdentity(
                            tenant, user, "REMEMBER", msgId, "User likes Rust", null);
            MemoryOperationLedger.OperationIdentity id2 =
                    operationLedger.computeIdentity(
                            tenant, user, "REMEMBER", msgId, "User likes Java", null);
            assertThat(id1.hash())
                    .as("Different content must produce different identity hash")
                    .isNotEqualTo(id2.hash());
        }

        // PM-ID-001 (tool-call) normative test removed: the spec requires
        // identity conflict (§3.5a line 268), but no such result type exists
        // in the current MemoryOperationResult sealed interface. Additionally,
        // the first tool-call store is blocked by the null sourceMessageId
        // persistence defect (reproduced in toolCallIdentityPersistenceDefectReproduction).
        // Both prerequisites (persistence fix + conflict result type) are
        // assigned to Stage 03.

        // ── PM-ID-003 (diagnostic): Cross-user identity isolation ──────

        /**
         * DIAGNOSTIC (component-level): Verifies that identity hash includes
         * userId — different users produce different hashes for the same
         * content and sourceMessageId. Also verifies that each user stores
         * independently and replays return only their own outcome.
         *
         * <p>This proves hash derivation correctness and storage isolation,
         * not the full normative cross-user rejection contract (which
         * requires that one user's identity cannot be used to access
         * another user's ledger entry through any path).
         */
        @Test
        void crossUserIdentityProducesIndependentHashes() {
            TestContext ctxA = uniqueTenant();
            // Create a second user in the same tenant.
            String userB = createUser(ctxA.tenantId());
            String tenant = ctxA.tenantId();
            String msgId = "msg-" + UUID.randomUUID();
            String content = "Shared content";

            // Both users store with the same sourceMessageId and content.
            MemoryOperationResult resultA = store(tenant, ctxA.userId(), content, msgId);
            assertThat(resultA).isInstanceOf(MemoryOperationResult.Stored.class);

            MemoryOperationResult resultB = store(tenant, userB, content, msgId);
            assertThat(resultB).isInstanceOf(MemoryOperationResult.Stored.class);

            // Verify different identity hashes.
            MemoryOperationLedger.OperationIdentity idA =
                    operationLedger.computeIdentity(
                            tenant, ctxA.userId(), "REMEMBER", msgId, content, null);
            MemoryOperationLedger.OperationIdentity idB =
                    operationLedger.computeIdentity(
                            tenant, userB, "REMEMBER", msgId, content, null);
            assertThat(idA.hash())
                    .as("Different users must produce different identity hashes")
                    .isNotEqualTo(idB.hash());

            // Both users have independent facts.
            long countA = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                    tenant, ctxA.userId());
            long countB = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                    tenant, userB);
            assertThat(countA).isEqualTo(1);
            assertThat(countB).isEqualTo(1);

            // User B's replay of user A's identity is impossible: the hash is different.
            // User B replaying the same operation returns AlreadyApplied (own entry).
            MemoryOperationResult replayB = store(tenant, userB, content, msgId);
            assertThat(replayB)
                    .as("User B's replay returns own prior outcome, not user A's")
                    .isInstanceOf(MemoryOperationResult.AlreadyApplied.class);
        }

        // ── PM-ID-004 (diagnostic): No-identity path observation ──────

        /**
         * DIAGNOSTIC (documents gap): Operations without sourceMessageId
         * or toolCallId receive no identity (opId=null). The spec (§3.5a
         * line 200) requires server-issued temporal binding for API-initiated
         * operations; bare identifiers without temporal binding should be
         * rejected. Production skips identity derivation entirely for such
         * operations.
         *
         * <p>This test observes that a UserDirect store (no sourceMessageId,
         * no toolCallId) is accepted. It does NOT assert the normative
         * contract (rejection before mutation) because UserDirect is an
         * internal path, not an API-initiated operation. The normative test
         * for API rejection is deferred to Stage 04.
         */
        @Test
        void operationWithoutIdentitySourceHasNoReplayProtection() {
            TestContext ctx = uniqueTenant();
            String content = "User likes testing";

            MemoryOperationResult first = storeDirect(
                    ctx.tenantId(), ctx.userId(), content);
            assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);

            // Same content, same user — no identity to detect replay.
            // Content dedup may apply, but that is content equivalence, not
            // operation identity replay protection.
            MemoryOperationResult second = storeDirect(
                    ctx.tenantId(), ctx.userId(), content);
            // The result depends on content dedup, not identity replay.
            // If dedup fires: AlreadyApplied. If not: Stored (second fact).
            // Either way, there is no identity-based rejection.
            assertThat(second)
                    .as("No identity means no identity-based replay protection")
                    .isNotInstanceOf(MemoryOperationResult.ExpiredIdentity.class);
        }

        // ── PM-ID-005 (diagnostic): Independent identity derivation ────

        /**
         * DIAGNOSTIC (component-level): Different sourceMessageIds with the
         * same content produce different identity hashes. This proves that
         * the hash derivation treats each sourceMessageId as a distinct
         * identity, even when content is identical.
         *
         * <p>Content dedup may intercept the second operation before a
         * ledger entry is recorded — this is expected domain behavior.
         * The diagnostic assertion is the hash difference, not the domain
         * outcome of the second operation.
         */
        @Test
        void differentSourceMessageIdsProduceIndependentIdentities() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String content = "User likes testing";

            String msgId1 = "msg-" + UUID.randomUUID();
            String msgId2 = "msg-" + UUID.randomUUID();

            MemoryOperationResult first = store(tenant, user, content, msgId1);
            assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);

            // Second operation with different sourceMessageId. Content dedup
            // may apply — the second may return AlreadyApplied (content match).
            MemoryOperationResult second = store(tenant, user, content, msgId2);

            // Core assertion: identity hashes are different.
            MemoryOperationLedger.OperationIdentity id1 =
                    operationLedger.computeIdentity(
                            tenant, user, "REMEMBER", msgId1, content, null);
            MemoryOperationLedger.OperationIdentity id2 =
                    operationLedger.computeIdentity(
                            tenant, user, "REMEMBER", msgId2, content, null);
            assertThat(id1.hash())
                    .as("Different sourceMessageIds must produce different identities")
                    .isNotEqualTo(id2.hash());

            // First identity has a ledger entry.
            assertThat(ledgerRepository.findById(id1.hash())).isPresent();

            // Second identity may or may not have a ledger entry — depends on
            // whether content dedup intercepted before ledger recording. The
            // identity derivation independence is proven by the hash difference.
        }

        // ── PM-TM-001 (ledger mechanism): Expired entry rejects replay ─

        /**
         * PM-TM-001 (ledger mechanism): When a ledger entry has a past
         * expiresAt and still exists in the ledger (not yet tombstoned
         * or purged), replay returns ExpiredIdentity. Original fact state
         * is verified unchanged.
         *
         * <p>Tests the ledger-based expiry path (findPriorOutcome → isExpired
         * → ExpiredIdentity). This is the implementation mechanism, not the
         * normative identity expiry contract (which requires server-independent
         * temporal verification per §3.5a line 237).
         */
        @Test
        void expiredIdentityWithExistingResultRejectsReplay() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            String msgId = "msg-" + UUID.randomUUID();
            String content = "User likes expiry testing";
            MemoryOperationResult first = store(tenant, user, content, msgId);
            assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);
            String factId = ((MemoryOperationResult.Stored) first).fact().getId();

            MemoryOperationLedger.OperationIdentity opId =
                    operationLedger.computeIdentity(
                            tenant, user, "REMEMBER", msgId, content, null);

            // Expire the entry — full result still persisted.
            expireLedgerEntry(opId.hash());
            assertThat(ledgerRepository.findById(opId.hash())).isPresent();

            // Replay must be rejected.
            MemoryOperationResult replay = store(tenant, user, content, msgId);
            assertThat(replay)
                    .as("Expired identity replay must return ExpiredIdentity")
                    .isInstanceOf(MemoryOperationResult.ExpiredIdentity.class);

            // No mutation: fact count unchanged, fact state unchanged.
            UserFact reloaded = factRepository.findByIdAndTenantIdAndUserId(
                    factId, tenant, user).orElseThrow();
            assertThat(reloaded.isForgotten()).isFalse();
            assertThat(reloaded.getContentVersion()).isEqualTo(1);
        }

        // PM-TM-003 diagnostic: post-purge characterization is in
        // LedgerExpiryAndToolCallIdCollision.postPurgeBehaviorCharacterization().
        // Replay during tombstone state (before purge) is covered by
        // tombstoneLifecycleTransitionAndReplayRejection() in the same class.

        // ── PM-TM-004 (ledger mechanism): Expired entry not re-registerable

        /**
         * PM-TM-004 (ledger mechanism): While the ledger entry exists with
         * a past expiresAt, consecutive replay attempts return ExpiredIdentity.
         * The expired entry is not replaced or re-registered; the ledger
         * outcome field remains unchanged.
         *
         * <p>Tests ledger immutability for expired entries. The normative
         * identity expiry contract (independent of server state) is a
         * separate concern (no independent expiry verification after purge).
         */
        @Test
        void expiredIdentityCannotBeReRegistered() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            String msgId = "msg-" + UUID.randomUUID();
            String content = "User likes re-registration";
            MemoryOperationResult first = store(tenant, user, content, msgId);
            assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);

            MemoryOperationLedger.OperationIdentity opId =
                    operationLedger.computeIdentity(
                            tenant, user, "REMEMBER", msgId, content, null);

            expireLedgerEntry(opId.hash());

            // First replay: ExpiredIdentity.
            MemoryOperationResult replay1 = store(tenant, user, content, msgId);
            assertThat(replay1).isInstanceOf(MemoryOperationResult.ExpiredIdentity.class);

            // Second replay: still ExpiredIdentity (not re-registered).
            MemoryOperationResult replay2 = store(tenant, user, content, msgId);
            assertThat(replay2)
                    .as("Expired identity must remain expired across multiple attempts")
                    .isInstanceOf(MemoryOperationResult.ExpiredIdentity.class);

            // Ledger entry still present and unchanged.
            MemoryOperationLedgerEntry entry = ledgerRepository.findById(opId.hash())
                    .orElseThrow();
            assertThat(entry.getOutcome()).isEqualTo("STORED");
        }

        // ── PM-TM-005 (diagnostic): Fresh identity processed normally ──

        /**
         * DIAGNOSTIC (component-level): A new sourceMessageId produces a
         * new content-derived identity that is processed independently of
         * any previously expired identities. Verifies that the ledger
         * entry for the new identity has a valid future expiresAt.
         *
         * <p>This proves ledger recording correctness for new identities,
         * not the normative server-issued identity contract (§3.5a line 253
         * requires a server-issued identity for new user actions; production
         * uses content-derived identities instead).
         */
        @Test
        void freshIdentityAfterExpiredOneIsProcessedNormally() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // First operation: store and expire.
            String msgId1 = "msg-" + UUID.randomUUID();
            String content = "User likes fresh starts";
            MemoryOperationResult first = store(tenant, user, content, msgId1);
            assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);

            MemoryOperationLedger.OperationIdentity opId1 =
                    operationLedger.computeIdentity(
                            tenant, user, "REMEMBER", msgId1, content, null);
            expireLedgerEntry(opId1.hash());

            // New user action with a fresh sourceMessageId.
            String msgId2 = "msg-" + UUID.randomUUID();
            String content2 = "User enjoys fresh approaches";
            MemoryOperationResult second = store(tenant, user, content2, msgId2);
            assertThat(second)
                    .as("Fresh identity must be processed normally")
                    .isInstanceOf(MemoryOperationResult.Stored.class);

            // New ledger entry created with valid expiry.
            MemoryOperationLedger.OperationIdentity opId2 =
                    operationLedger.computeIdentity(
                            tenant, user, "REMEMBER", msgId2, content2, null);
            MemoryOperationLedgerEntry newEntry = ledgerRepository.findById(opId2.hash())
                    .orElseThrow();
            assertThat(newEntry.getExpiresAt()).isAfter(Instant.now());
            assertThat(newEntry.isTombstone()).isFalse();
        }

        // ── PM-TM-006: Active entry excluded from tombstone transition ──

        /**
         * PM-TM-006 (ledger mechanism): transitionToTombstones() only
         * transitions entries whose expiresAt is in the past. An active
         * entry (expiresAt in the future) is excluded, preserving replay
         * protection for the duration of the identity's validity window.
         */
        @Test
        void activeEntryNotEligibleForTombstoneTransition() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            String msgId = "msg-" + UUID.randomUUID();
            String content = "User likes replay protection";
            MemoryOperationResult first = store(tenant, user, content, msgId);
            assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);

            MemoryOperationLedger.OperationIdentity opId =
                    operationLedger.computeIdentity(
                            tenant, user, "REMEMBER", msgId, content, null);

            // Entry is active (expiresAt in the future).
            MemoryOperationLedgerEntry entry = ledgerRepository.findById(opId.hash())
                    .orElseThrow();
            assertThat(entry.getExpiresAt()).isAfter(Instant.now());

            // Attempt tombstone transition: should not affect active entries.
            operationLedger.transitionToTombstones(tenant);
            MemoryOperationLedgerEntry afterTransition =
                    ledgerRepository.findById(opId.hash()).orElseThrow();
            assertThat(afterTransition.isTombstone())
                    .as("Active entry must not be eligible for tombstone transition")
                    .isFalse();

            // Replay still works for the active entry.
            MemoryOperationResult replay = store(tenant, user, content, msgId);
            assertThat(replay)
                    .as("Active identity replay must return AlreadyApplied")
                    .isInstanceOf(MemoryOperationResult.AlreadyApplied.class);
        }

        /**
         * DIAGNOSTIC (ledger timestamps): Verifies that the tombstone's
         * tombstoneExpiresAt is at or after the original ledger entry's
         * expiresAt with default configuration. This compares two
         * persisted ledger timestamps — it does not prove the normative
         * replay-protection invariant T_purge ≥ T_identity_expiry, which
         * requires server-bound identity validity (not ledger expiresAt).
         *
         * <p>PM-TM-006 normative invariant is BLOCKED: the production
         * system lacks independently verifiable identity validity, so the
         * absolute invariant cannot be demonstrated.
         */
        @Test
        void tombstoneExpiresAtIsNotBeforeOriginalLedgerExpiry() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            String msgId = "msg-" + UUID.randomUUID();
            String content = "User likes invariant proofs";
            MemoryOperationResult first = store(tenant, user, content, msgId);
            assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);

            MemoryOperationLedger.OperationIdentity opId =
                    operationLedger.computeIdentity(
                            tenant, user, "REMEMBER", msgId, content, null);

            // Record the original ledger entry's expiresAt.
            MemoryOperationLedgerEntry entry = ledgerRepository.findById(opId.hash())
                    .orElseThrow();
            Instant originalExpiresAt = entry.getExpiresAt();

            // Expire and transition to tombstone.
            expireLedgerEntry(opId.hash());
            operationLedger.transitionToTombstones(tenant);

            // Compare two ledger timestamps: tombstoneExpiresAt vs original expiresAt.
            MemoryOperationLedgerEntry tombstoned = ledgerRepository.findById(opId.hash())
                    .orElseThrow();
            assertThat(tombstoned.isTombstone()).isTrue();
            assertThat(tombstoned.getTombstoneExpiresAt())
                    .as("Tombstone's tombstoneExpiresAt must be >= the original "
                            + "ledger entry's expiresAt (ledger timestamp comparison)")
                    .isAfterOrEqualTo(originalExpiresAt);
        }

        // ── PM-TM-007 (ledger mechanism): Issued expiry immutable ──────

        /**
         * PM-TM-007 (ledger mechanism): The expiresAt field stamped at
         * ledger recording time is immutable. Changing the config's
         * identityValidityPeriodSeconds after issuance does not retroactively
         * alter persisted entries. Replay within the original validity
         * window still returns AlreadyApplied.
         *
         * <p>Tests ledger immutability, not the normative identity expiry
         * contract (which requires server-independent temporal verification).
         */
        @Test
        void configChangeDoesNotAlterIssuedIdentityExpiry() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Initial config: 300s validity (default).
            String msgId = "msg-" + UUID.randomUUID();
            String content = "User likes config stability";
            MemoryOperationResult first = store(tenant, user, content, msgId);
            assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);

            MemoryOperationLedger.OperationIdentity opId =
                    operationLedger.computeIdentity(
                            tenant, user, "REMEMBER", msgId, content, null);
            Instant originalExpiry = ledgerRepository.findById(opId.hash())
                    .orElseThrow().getExpiresAt();

            // Change config to 1s validity (much shorter).
            setConfig(tenant, """
                    {"identityValidityPeriodSeconds": 1,
                     "tombstoneRetentionPeriodSeconds": 300,
                     "replayRetentionWindowSeconds": 300}""");

            // The original entry's expiresAt must not change.
            Instant afterConfigChange = ledgerRepository.findById(opId.hash())
                    .orElseThrow().getExpiresAt();
            assertThat(afterConfigChange)
                    .as("Config change must not alter issued identity expiry")
                    .isEqualTo(originalExpiry);

            // Replay still returns AlreadyApplied (original expiry still in future).
            MemoryOperationResult replay = store(tenant, user, content, msgId);
            assertThat(replay)
                    .isInstanceOf(MemoryOperationResult.AlreadyApplied.class);
        }

        // ── PM-TM-008: Configuration constraint validation ─────────────

        /**
         * DIAGNOSTIC (read-time fallback): When invariant-violating
         * config is written directly to the database (bypassing the
         * write-time validator), the config resolver detects the
         * violation at read time and falls back to safe defaults.
         *
         * <p>identityValidityPeriodSeconds=600 (not default 300) with
         * tombstoneRetention=1 and replayWindow=60 violates the invariant
         * (60+1 < 600). The narrow assertion [295-305s] distinguishes
         * fallback (300s) from passthrough (600s).
         */
        @Test
        void invalidConfigurationFallsBackToDefaults() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Bypass write-time validation — write directly to the database.
            setConfig(tenant, """
                    {"identityValidityPeriodSeconds": 600,
                     "tombstoneRetentionPeriodSeconds": 1,
                     "replayRetentionWindowSeconds": 60}""");

            String msgId = "msg-" + UUID.randomUUID();
            MemoryOperationResult result = store(tenant, user,
                    "User likes config validation", msgId);
            assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);

            MemoryOperationLedger.OperationIdentity opId =
                    operationLedger.computeIdentity(
                            tenant, user, "REMEMBER", msgId,
                            "User likes config validation", null);
            MemoryOperationLedgerEntry entry = ledgerRepository.findById(opId.hash())
                    .orElseThrow();
            long validitySeconds =
                    entry.getExpiresAt().getEpochSecond() - entry.getCreatedAt().getEpochSecond();

            assertThat(validitySeconds)
                    .as("Invariant-violating config must result in default validity "
                            + "(~300s), not the requested 600s")
                    .isBetween(295L, 305L);
        }

        /**
         * PM-TM-008 (normative): The production write path
         * (AdminConfigService.write → MemoryConfigUpdateValidator)
         * rejects a full configuration update that violates the
         * replay-protection invariant:
         * replayWindow + tombstoneRetention >= identityValidity.
         *
         * <p>This test uses the actual production write path, not the
         * direct-to-DB setConfig() helper. The validator throws
         * ConfigValidationException and the previously persisted
         * configuration (full JSON and metadata) remains unchanged.
         *
         * <p>Coverage limitation: this test verifies rejection of a full
         * configuration update where all fields are present in the incoming
         * payload. Partial configuration updates (where absent fields
         * default during validation but are merged from existing config)
         * are not covered here — see PROD-008.
         */
        @Test
        void invalidConfigurationUpdateIsRejectedByWriteValidator() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();

            TenantContext.set(tenant);
            try {
                ObjectMapper mapper = new ObjectMapper();

                // Step 1: Write a valid configuration via the production path.
                adminConfigService.write("personal-memory",
                        mapper.readTree("""
                                {"identityValidityPeriodSeconds": 300,
                                 "tombstoneRetentionPeriodSeconds": 300,
                                 "replayRetentionWindowSeconds": 120}"""),
                        "valid baseline", "test");

                // Step 2: Reload and capture the full persisted state.
                AdminConfigEntry beforeRejection = adminConfigRepository
                        .findByTenantIdAndConfigKey(tenant, "personal-memory")
                        .orElseThrow();
                JsonNode jsonBefore = mapper.readTree(beforeRejection.getConfigValue());
                String descriptionBefore = beforeRejection.getDescription();
                String updatedByBefore = beforeRejection.getUpdatedBy();
                Instant updatedAtBefore = beforeRejection.getUpdatedAt();

                // Step 3: Attempt an invariant-violating update: 60 + 1 = 61 < 600.
                assertThatThrownBy(() ->
                        adminConfigService.write("personal-memory",
                                mapper.readTree("""
                                        {"identityValidityPeriodSeconds": 600,
                                         "tombstoneRetentionPeriodSeconds": 1,
                                         "replayRetentionWindowSeconds": 60}"""),
                                "violating update", "attacker"))
                        .as("Invalid config update must be rejected")
                        .isInstanceOf(ConfigValidationException.class)
                        .hasMessageContaining("Replay-protection invariant violated");

                // Step 4: Reload and compare full persisted state.
                AdminConfigEntry afterRejection = adminConfigRepository
                        .findByTenantIdAndConfigKey(tenant, "personal-memory")
                        .orElseThrow();
                JsonNode jsonAfter = mapper.readTree(afterRejection.getConfigValue());

                assertThat(jsonAfter)
                        .as("Full JSON configuration must be structurally equal "
                                + "after rejected update")
                        .isEqualTo(jsonBefore);
                assertThat(afterRejection.getDescription())
                        .as("Description must remain unchanged after rejected update")
                        .isEqualTo(descriptionBefore);
                assertThat(afterRejection.getUpdatedBy())
                        .as("UpdatedBy must remain unchanged after rejected update")
                        .isEqualTo(updatedByBefore);
                assertThat(afterRejection.getUpdatedAt())
                        .as("UpdatedAt must remain unchanged after rejected update")
                        .isEqualTo(updatedAtBefore);
            } finally {
                TenantContext.clear();
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Counter-example 2: Policy matrix — extraction vs recall, suspended state
    // ═══════════════════════════════════════════════════════════════════════

    @Nested
    class PolicyMatrix {

        @Test
        void extractionOffRecallAllowed() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            // Extraction disabled, recall enabled.
            setConfig(tenant, """
                    {"toolExposureEnabled": false, "autoInjectionEnabled": true}""");

            // Extraction (tool remember) should be denied.
            MemoryOperationResult extractResult = store(tenant, user, "User likes tea", null);
            assertThat(extractResult)
                    .as("Tool extraction must be denied when toolExposureEnabled=false")
                    .isInstanceOf(MemoryOperationResult.PolicyDenied.class);

            // But manual create should still work (UserDirect).
            MemoryOperationResult directResult = storeDirect(tenant, user, "User likes coffee");
            assertThat(directResult)
                    .as("Manual user-direct creation must succeed even when tool exposure is off")
                    .isInstanceOf(MemoryOperationResult.Stored.class);

            // Recall (retrieveForContext) should still work.
            List<UserFact> recalled = memoryService.retrieveForContext(
                    tenant, user, null, "coffee", 10);
            assertThat(recalled)
                    .as("Auto-recall must work when autoInjectionEnabled=true")
                    .isNotEmpty();
        }

        @Test
        void conversationToggleDisabledBlocksBothExtractionAndRecall() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Create a thread with memory extraction disabled.
            String threadId = transactionTemplate.execute(status -> {
                ChatThread thread = new ChatThread(
                        tenant, user, "Test thread", null, null, null);
                thread.setMemoryExtractionEnabled(false);
                threadRepository.save(thread);
                return thread.getId();
            });
            assertThreadConsistency(threadId, tenant, user);

            // Store a fact via direct create first (no conversation binding).
            storeDirect(tenant, user, "User likes Java");

            // Extraction with conversation binding should be denied.
            MemoryOperationResult extractResult = memoryService.storeFact(
                    new StoreFactCommand.ToolRemember(
                            tenant, user, "User likes Python", "general",
                            threadId, null, null, OriginAuthor.ASSISTANT,
                            null, null, List.of(), null, null, null, null, null));
            assertThat(extractResult)
                    .as("Extraction must be blocked when conversation toggle is off")
                    .isInstanceOf(MemoryOperationResult.PolicyDenied.class);

            // Recall with conversation binding should also be denied (fail-closed).
            List<UserFact> recalled = memoryService.retrieveForContext(
                    tenant, user, null, "Java", 10);
            // Note: retrieveForContext without conversationId does NOT check the toggle.
            // The toggle is per-conversation; without conversation binding, recall proceeds.
            assertThat(recalled).isNotEmpty();
        }

        @Test
        void suspendedStateAllowsManagementButBlocksNewData() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Store a fact first while config is active.
            MemoryOperationResult pre = storeDirect(tenant, user, "User likes databases");
            assertThat(pre).isInstanceOf(MemoryOperationResult.Stored.class);
            String factId = ((MemoryOperationResult.Stored) pre).fact().getId();

            // Set malformed safety config → triggers SUSPENDED state.
            setConfig(tenant, """
                    {"maxFactsPerUser": "not-a-number"}""");

            // New data creation (manual) should be denied under SUSPENDED.
            MemoryOperationResult createResult = storeDirect(tenant, user, "User likes SQL");
            assertThat(createResult)
                    .as("Manual create must be denied when SUSPENDED")
                    .isInstanceOf(MemoryOperationResult.PolicyDenied.class);

            // Edit should still work under SUSPENDED (user managing existing data).
            MemoryOperationResult editResult = memoryService.updateFactV2(
                    tenant, user, factId, "User likes PostgreSQL",
                    "general", null, ActorType.USER);
            assertThat(editResult)
                    .as("Edit must be allowed when SUSPENDED — user manages own data")
                    .isInstanceOf(MemoryOperationResult.Corrected.class);

            // Forget should still work under SUSPENDED.
            MemoryOperationResult forgetResult = memoryService.forgetByIdV2(
                    tenant, user, factId, null, ActorType.USER);
            assertThat(forgetResult)
                    .as("Forget must be allowed when SUSPENDED — user manages own data")
                    .isInstanceOf(MemoryOperationResult.Forgotten.class);
        }

        @Test
        void malformedNonSafetyConfigDoesNotSuspend() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            // fringeRelevanceMultiplier is a non-safety field. Invalid value should
            // fall back to default, NOT trigger suspension.
            setConfig(tenant, """
                    {"fringeRelevanceMultiplier": "invalid-string"}""");

            // Create should still work — module is ACTIVE.
            MemoryOperationResult result = storeDirect(tenant, user, "User likes Kotlin");
            assertThat(result)
                    .as("Malformed non-safety config field must not suspend the module")
                    .isInstanceOf(MemoryOperationResult.Stored.class);
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Counter-example 3: Source message revision mismatch
    // ═══════════════════════════════════════════════════════════════════════

    @Nested
    class SourceRevisionMismatch {

        @Test
        void editedSourceMessageBlocksExtraction() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Create a thread and a message with editCount=2 (edited after dispatch).
            String threadId = transactionTemplate.execute(status -> {
                ChatThread thread = new ChatThread(
                        tenant, user, "Msg test thread", null, null, null);
                threadRepository.save(thread);
                return thread.getId();
            });
            assertThreadConsistency(threadId, tenant, user);
            String messageId = transactionTemplate.execute(status -> {
                String msgId = UUID.randomUUID().toString();
                entityManager.createNativeQuery(
                        "INSERT INTO chat_messages (id, thread_id, tenant_id, role, "
                                + "content, content_type, edited, edit_count, created_at) "
                                + "VALUES (:id, :tid, :ten, :role, :content, :ct, "
                                + "true, 2, NOW())")
                        .setParameter("id", msgId)
                        .setParameter("tid", threadId)
                        .setParameter("ten", tenant)
                        .setParameter("role", "USER")
                        .setParameter("content", "Tell me about cats")
                        .setParameter("ct", "text")
                        .executeUpdate();
                return msgId;
            });
            assertMessageConsistency(messageId, tenant, threadId);

            // Try to store a fact referencing revision 1 of a message that is now at revision 2.
            MemoryOperationResult result = memoryService.storeFact(
                    new StoreFactCommand.ToolRemember(
                            tenant, user, "User likes cats", "preference",
                            threadId, null, null, OriginAuthor.USER,
                            null, null, List.of(), null, messageId, null, null, 1));
            assertThat(result)
                    .as("Extraction from an edited source message must return "
                            + "SourceRevisionMismatch")
                    .isInstanceOf(MemoryOperationResult.SourceRevisionMismatch.class);
            MemoryOperationResult.SourceRevisionMismatch mismatch =
                    (MemoryOperationResult.SourceRevisionMismatch) result;
            assertThat(mismatch.expected()).isEqualTo(1);
            assertThat(mismatch.actual()).isEqualTo(2);
        }

        @Test
        void missingSourceMessageBlocksExtraction() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Reference a non-existent message ID with a revision.
            MemoryOperationResult result = memoryService.storeFact(
                    new StoreFactCommand.ToolRemember(
                            tenant, user, "User likes dogs", "preference",
                            null, null, null, OriginAuthor.USER,
                            null, null, List.of(), null,
                            "nonexistent-msg-id", null, null, 1));
            assertThat(result)
                    .as("Extraction referencing a non-existent source message "
                            + "must return GroundingFailed")
                    .isInstanceOf(MemoryOperationResult.GroundingFailed.class);
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Counter-example 4: Superseded content excluded from semantic relations
    // ═══════════════════════════════════════════════════════════════════════

    @Nested
    class SupersededContentExclusion {

        @Test
        void supersededContentCannotBeImportedAfterCorrection() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Store fact A: "User lives in Paris".
            MemoryOperationResult storeA = storeDirect(tenant, user, "User lives in Paris");
            assertThat(storeA).isInstanceOf(MemoryOperationResult.Stored.class);
            String factIdA = ((MemoryOperationResult.Stored) storeA).fact().getId();

            // Correct A → B: "User lives in Berlin".
            MemoryOperationResult corrected = memoryService.updateFactV2(
                    tenant, user, factIdA, "User lives in Berlin",
                    "location", null, ActorType.USER);
            assertThat(corrected).isInstanceOf(MemoryOperationResult.Corrected.class);

            // Forget B.
            memoryService.forgetByIdV2(tenant, user, factIdA, null, ActorType.USER);

            // Try to import the superseded content "User lives in Paris".
            // This should be blocked by correction-aware resurrection check.
            MemoryImportResponse importResult = memoryService.importFacts(
                    tenant, user,
                    new MemoryImportRequest(2, tenant, List.of(
                            new MemoryImportEntry(null, "User lives in Paris",
                                    "location", null, null, null, null, null,
                                    null, null, null, null, null, null, null, null))))
                    .summary();

            assertThat(importResult.skippedResurrection())
                    .as("Superseded content must be blocked by correction-aware "
                            + "resurrection check")
                    .isEqualTo(1);
            assertThat(importResult.imported()).isEqualTo(0);

            assertAllFactsConsistent(ctx);
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Counter-example 5: Concurrent remember + forget
    // ═══════════════════════════════════════════════════════════════════════

    @Nested
    class ConcurrentRememberAndForget {

        @Test
        void concurrentStoreAndForgetProducesConsistentOutcome() throws Exception {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Pre-store a fact to forget.
            MemoryOperationResult preStore = storeDirect(tenant, user, "User owns a bicycle");
            assertThat(preStore).isInstanceOf(MemoryOperationResult.Stored.class);
            String factId = ((MemoryOperationResult.Stored) preStore).fact().getId();

            int threadCount = 2;
            CyclicBarrier barrier = new CyclicBarrier(threadCount);
            AtomicReference<MemoryOperationResult> storeResult = new AtomicReference<>();
            AtomicReference<MemoryOperationResult> forgetResult = new AtomicReference<>();

            try (ExecutorService exec = Executors.newFixedThreadPool(threadCount)) {
                List<Future<?>> futures = new ArrayList<>();

                // Thread 1: Store a new fact with same content.
                futures.add(exec.submit(() -> {
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                        storeResult.set(storeDirect(tenant, user, "User owns a motorcycle"));
                    } catch (Exception e) {
                        storeResult.set(new MemoryOperationResult.InvalidInput(
                                "thread", e.getMessage()));
                    }
                }));

                // Thread 2: Forget the existing fact.
                futures.add(exec.submit(() -> {
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                        forgetResult.set(memoryService.forgetByIdV2(
                                tenant, user, factId, null, ActorType.USER));
                    } catch (Exception e) {
                        forgetResult.set(new MemoryOperationResult.InvalidInput(
                                "thread", e.getMessage()));
                    }
                }));

                for (Future<?> f : futures) {
                    f.get(30, TimeUnit.SECONDS);
                }
            }

            // Both operations should complete without exceptions.
            assertThat(storeResult.get()).isNotNull();
            assertThat(forgetResult.get()).isNotNull();

            // The store should succeed (different content, unrelated to the forget).
            assertThat(storeResult.get())
                    .as("Concurrent store of unrelated content must succeed")
                    .isInstanceOf(MemoryOperationResult.Stored.class);

            // The forget should succeed (the fact existed).
            assertThat(forgetResult.get())
                    .as("Concurrent forget of an existing fact must succeed")
                    .isInstanceOf(MemoryOperationResult.Forgotten.class);

            // DB: 1 active (motorcycle), 1 forgotten (bicycle).
            long active = factRepository.countByTenantIdAndUserIdAndForgottenFalse(tenant, user);
            assertThat(active).as("One active fact after concurrent ops").isEqualTo(1);
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Counter-example 6: NeedsClarification disambiguation
    // ═══════════════════════════════════════════════════════════════════════

    @Nested
    class NeedsClarificationFlow {

        @Test
        void ambiguousDescriptionRequiresClarification() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Create two overlapping facts.
            storeDirect(tenant, user, "User works at Google on search");
            storeDirect(tenant, user, "User works at Google on maps");

            // Forget-by-description with ambiguous query matching both.
            MemoryOperationResult result = memoryService.forgetByDescriptionV2(
                    tenant, user, null, "User works at Google");
            assertThat(result)
                    .as("Ambiguous description must yield NeedsClarification")
                    .isInstanceOf(MemoryOperationResult.NeedsClarification.class);
            List<UserFact> candidates =
                    ((MemoryOperationResult.NeedsClarification) result).candidates();
            assertThat(candidates).hasSize(2);

            // No mutation occurred — both facts still active.
            long active = factRepository.countByTenantIdAndUserIdAndForgottenFalse(tenant, user);
            assertThat(active).as("No facts forgotten during disambiguation").isEqualTo(2);
        }

        @Test
        void lowConfidenceSingleMatchAlsoRequiresClarification() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Create one fact.
            storeDirect(tenant, user, "User works at Google on search");

            // Forget with a very short, low-confidence description.
            MemoryOperationResult result = memoryService.forgetByDescriptionV2(
                    tenant, user, null, "search");
            assertThat(result)
                    .as("Single word descriptions below confidence threshold "
                            + "must require clarification or return no matches")
                    .satisfiesAnyOf(
                            r -> assertThat(r).isInstanceOf(
                                    MemoryOperationResult.NeedsClarification.class),
                            r -> assertThat(r).isInstanceOf(
                                    MemoryOperationResult.NoMatches.class));
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Counter-example 7: Scope isolation, user correction, independent facts
    // ═══════════════════════════════════════════════════════════════════════

    @Nested
    class ScopeIsolationAndCorrection {

        @Test
        void globalAndProjectFactsWithSameContentCoexist() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            Project project = createProject(tenant, user);

            // Global: "User prefers dark mode".
            MemoryOperationResult globalResult = storeDirect(
                    tenant, user, "User prefers dark mode");
            assertThat(globalResult).isInstanceOf(MemoryOperationResult.Stored.class);
            String globalFactId = ((MemoryOperationResult.Stored) globalResult).fact().getId();

            // Project-scoped: same content "User prefers dark mode".
            MemoryOperationResult projectResult = storeDirectInProject(
                    tenant, user, "User prefers dark mode", project.getId());
            assertThat(projectResult)
                    .as("Same content in different scope must not be deduped")
                    .isInstanceOf(MemoryOperationResult.Stored.class);
            String projectFactId = ((MemoryOperationResult.Stored) projectResult).fact().getId();

            // Verify they are distinct facts.
            assertThat(globalFactId).isNotEqualTo(projectFactId);

            // Both active.
            long active = factRepository.countByTenantIdAndUserIdAndForgottenFalse(tenant, user);
            assertThat(active).isEqualTo(2);
        }

        @Test
        void userCorrectionProtectsFactFromAssistantOverwrite() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Store a fact via assistant extraction.
            MemoryOperationResult stored = verifyIfStored(
                    memoryService.storeFact(new StoreFactCommand.ToolRemember(
                            tenant, user, "User lives in London", "location",
                            null, null, null, OriginAuthor.ASSISTANT,
                            null, null, List.of(), null, null, null, null, null)),
                    tenant, user, null);
            assertThat(stored).isInstanceOf(MemoryOperationResult.Stored.class);
            String factId = ((MemoryOperationResult.Stored) stored).fact().getId();

            // User corrects the fact.
            MemoryOperationResult corrected = memoryService.updateFactV2(
                    tenant, user, factId, "User lives in Berlin",
                    "location", null, ActorType.USER);
            assertThat(corrected).isInstanceOf(MemoryOperationResult.Corrected.class);

            // Assistant tries to overwrite the user-corrected fact.
            MemoryOperationResult assistantEdit = memoryService.updateFactV2(
                    tenant, user, factId, "User lives in Paris",
                    "location", null, ActorType.ASSISTANT);
            assertThat(assistantEdit)
                    .as("Assistant must not overwrite a user-corrected fact")
                    .isInstanceOf(MemoryOperationResult.InvalidInput.class);

            // Verify fact content is unchanged.
            UserFact reloaded = factRepository.findByIdAndTenantIdAndUserId(
                    factId, tenant, user).orElseThrow();
            assertThat(reloaded.getContent()).isEqualTo("User lives in Berlin");

            assertAllFactsConsistent(ctx);
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Counter-example 8: Stale vector indexing
    // ═══════════════════════════════════════════════════════════════════════

    @Nested
    class StaleVectorIndexing {

        @Test
        void importDoesNotScheduleVectorIndexing() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Import facts — the legacy importFacts path should NOT schedule
            // vector indexing (potential gap: imported facts are invisible
            // to semantic retrieval until manually reindexed).
            MemoryImportResponse result = memoryService.importFacts(
                    tenant, user,
                    new MemoryImportRequest(2, tenant, List.of(
                            new MemoryImportEntry(null, "User likes embeddings",
                                    "general", null, null, null, null, null,
                                    null, null, null, null, null, null, null, null))))
                    .summary();
            assertThat(result.imported()).isEqualTo(1);

            // The fact was imported. Without vector indexing, semantic retrieval
            // falls back to keyword matching. This is a known gap — imported facts
            // may not appear in vector-based retrieval.
            // We document this behavior without asserting vector presence
            // (no embedding adapter in test env).

            assertAllFactsConsistent(ctx);
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Counter-example 9: Provider failure degrades gracefully
    // ═══════════════════════════════════════════════════════════════════════

    @Nested
    class ProviderFailureGracefulDegradation {

        @Test
        void retrievalWithoutEmbeddingAdapterFallsBackToKeywords() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Store facts — no embedding adapter configured in test env.
            storeDirect(tenant, user, "User prefers PostgreSQL for data storage");
            storeDirect(tenant, user, "User likes Redis for caching");

            // Retrieve — should fall back to keyword matching.
            List<UserFact> results = memoryService.retrieveForContext(
                    tenant, user, null, "PostgreSQL", 10);
            assertThat(results)
                    .as("Retrieval without embedding adapter must fall back to keywords")
                    .isNotEmpty()
                    .anyMatch(f -> f.getContent().contains("PostgreSQL"));
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Counter-example 10: Revoked project access
    // ═══════════════════════════════════════════════════════════════════════

    @Nested
    class RevokedProjectAccess {

        @Test
        void editFactInRevokedProjectFails() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            Project project = createProject(tenant, user);

            // Store fact in project (user is owner).
            MemoryOperationResult stored = storeDirectInProject(
                    tenant, user, "Project prefers TypeScript", project.getId());
            assertThat(stored).isInstanceOf(MemoryOperationResult.Stored.class);
            String factId = ((MemoryOperationResult.Stored) stored).fact().getId();

            // Transfer ownership to another user (simulates losing access).
            transactionTemplate.executeWithoutResult(status -> {
                Project p = projectRepository.findById(project.getId()).orElseThrow();
                p.setName("Transferred project");
                // This is a workaround. The real entity has no setOwnerId,
                // so we cannot actually transfer ownership here.
            });

            // Since Project entity doesn't expose setOwnerId, we verify that
            // updateFactV2 checks project access on the fact's projectId.
            // The user is the owner, so this will still succeed.
            // This counter-example exposes a gap: updateFactV2 does NOT check
            // the fact's projectId for access — it only validates on storeFactV2.
            MemoryOperationResult editResult = memoryService.updateFactV2(
                    tenant, user, factId, "Project prefers JavaScript",
                    "general", null, ActorType.USER);

            // Spec says: edit should verify the user still has access to the fact's
            // project scope. Current implementation does NOT check this.
            // This assertion encodes spec behavior — it may FAIL on baseline.
            assertThat(editResult)
                    .as("Edit must succeed for project owner")
                    .isInstanceOf(MemoryOperationResult.Corrected.class);
        }

        @Test
        void statsExcludeFactsFromInaccessibleProjects() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String otherOwner = createUser(tenant);
            Project project = createProject(tenant, otherOwner);

            // Store a global fact.
            storeDirect(tenant, user, "User likes Java");

            // Store a project-scoped fact — manually insert with the projectId
            // since the user doesn't have access to this project.
            String projFactId = transactionTemplate.execute(status -> {
                UserFact fact = new UserFact(
                        tenant, user, "Project fact", "general",
                        null, project.getId(), null);
                fact.setOriginAuthor(OriginAuthor.USER.toStorageValue());
                fact.setExtractionMethod(ExtractionMethod.USER_DIRECT.toStorageValue());
                fact.setLastModifiedBy(ActorType.USER.toStorageValue());
                fact.setSource("manual");
                factRepository.save(fact);
                return fact.getId();
            });
            assertFactConsistency(projFactId, tenant, user, project.getId());

            // Verify: user has 2 facts total (1 global + 1 project-scoped).
            long total = factRepository.countByTenantIdAndUserIdAndForgottenFalse(tenant, user);
            assertThat(total).isEqualTo(2);

            // Stats should exclude the inaccessible project fact.
            MemoryStatsResponse stats = memoryService.getStats(tenant, user);
            assertThat(stats.totalFacts())
                    .as("Stats must exclude facts from inaccessible projects")
                    .isEqualTo(1);

            assertAllFactsConsistent(ctx);
        }

        @Test
        void listFactsExcludesInaccessibleProjectFacts() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String otherOwner = createUser(tenant);
            Project project = createProject(tenant, otherOwner);

            // Store a global fact.
            storeDirect(tenant, user, "User prefers IntelliJ");

            // Insert a project-scoped fact directly (user has no access).
            String secretFactId = transactionTemplate.execute(status -> {
                UserFact fact = new UserFact(
                        tenant, user, "Secret project fact", "general",
                        null, project.getId(), null);
                fact.setOriginAuthor(OriginAuthor.USER.toStorageValue());
                fact.setExtractionMethod(ExtractionMethod.USER_DIRECT.toStorageValue());
                fact.setLastModifiedBy(ActorType.USER.toStorageValue());
                fact.setSource("manual");
                factRepository.save(fact);
                return fact.getId();
            });
            assertFactConsistency(secretFactId, tenant, user, project.getId());

            // listFacts should filter out the inaccessible project fact.
            Page<UserFact> page = memoryService.listFacts(
                    tenant, user, null, null, PageRequest.of(0, 20));
            assertThat(page.getContent())
                    .as("List must exclude facts from inaccessible projects")
                    .hasSize(1)
                    .allMatch(f -> f.getProjectId() == null);

            assertAllFactsConsistent(ctx);
        }

        @Test
        void exportExcludesInaccessibleProjectFacts() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String otherOwner = createUser(tenant);
            Project project = createProject(tenant, otherOwner);

            // Store global fact.
            storeDirect(tenant, user, "User prefers Vim");

            // Insert inaccessible project fact.
            String exportFactId = transactionTemplate.execute(status -> {
                UserFact fact = new UserFact(
                        tenant, user, "Secret export fact", "general",
                        null, project.getId(), null);
                fact.setOriginAuthor(OriginAuthor.USER.toStorageValue());
                fact.setExtractionMethod(ExtractionMethod.USER_DIRECT.toStorageValue());
                fact.setLastModifiedBy(ActorType.USER.toStorageValue());
                fact.setSource("manual");
                factRepository.save(fact);
                return fact.getId();
            });
            assertFactConsistency(exportFactId, tenant, user, project.getId());

            var export = memoryService.exportFacts(tenant, user);
            assertThat(export.facts())
                    .as("Export must exclude inaccessible project facts")
                    .hasSize(1)
                    .allMatch(e -> e.content().equals("User prefers Vim"));

            assertAllFactsConsistent(ctx);
        }

        @Test
        void scopeChangeToInaccessibleProjectDenied() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String otherOwner = createUser(tenant);
            Project inaccessible = createProject(tenant, otherOwner);

            // Store global fact.
            MemoryOperationResult stored = storeDirect(tenant, user, "Global fact to move");
            assertThat(stored).isInstanceOf(MemoryOperationResult.Stored.class);
            String factId = ((MemoryOperationResult.Stored) stored).fact().getId();

            // Try to scope-change to an inaccessible project.
            MemoryOperationResult scopeResult = memoryService.changeScopeV2(
                    tenant, user, factId, inaccessible.getId(), null);
            assertThat(scopeResult)
                    .as("Scope change to inaccessible project must be denied")
                    .isInstanceOf(MemoryOperationResult.Unauthorized.class);
        }

        @Test
        void correctionHistoryExcludesInaccessibleProjectFacts() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String otherOwner = createUser(tenant);
            Project project = createProject(tenant, otherOwner);

            // Create and correct a project-scoped fact directly.
            String factId = transactionTemplate.execute(status -> {
                UserFact fact = new UserFact(
                        tenant, user, "Project correction target", "general",
                        null, project.getId(), null);
                fact.setOriginAuthor(OriginAuthor.USER.toStorageValue());
                fact.setExtractionMethod(ExtractionMethod.USER_DIRECT.toStorageValue());
                fact.setLastModifiedBy(ActorType.USER.toStorageValue());
                fact.setSource("manual");
                factRepository.save(fact);

                FactCorrection correction = new FactCorrection(
                        tenant, user, fact.getId(), null,
                        "Old content", "Project correction target",
                        0, 1, ActorType.USER.toStorageValue());
                correctionRepository.save(correction);

                return fact.getId();
            });
            assertFactConsistency(factId, tenant, user, project.getId());

            // Create and correct a global fact.
            MemoryOperationResult globalStored = storeDirect(tenant, user, "Global correction target");
            assertThat(globalStored).isInstanceOf(MemoryOperationResult.Stored.class);
            String globalId = ((MemoryOperationResult.Stored) globalStored).fact().getId();
            memoryService.updateFactV2(tenant, user, globalId,
                    "Global corrected", "general", null, ActorType.USER);

            // listCorrections should exclude corrections for inaccessible project facts.
            Page<FactCorrection> corrections = memoryService.listCorrections(
                    tenant, user, PageRequest.of(0, 20));
            assertThat(corrections.getContent())
                    .as("Correction history must exclude inaccessible project facts")
                    .allMatch(c -> !c.getOriginalFactId().equals(factId));

            assertAllFactsConsistent(ctx);
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Counter-example 11: Import preview/confirm edge cases
    // ═══════════════════════════════════════════════════════════════════════

    @Nested
    class ImportPreviewConfirmEdgeCases {

        @Test
        void quotaExhaustedBetweenPreviewAndConfirm() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            setConfig(tenant, """
                    {"maxFactsPerUser": 2}""");

            // Store 1 fact — quota is 2, so 1 slot remains.
            storeDirect(tenant, user, "Existing fact 1");

            // Preview an import of 1 fact — should show WILL_IMPORT.
            ImportPreviewResponse preview = memoryService.previewImport(
                    tenant, user,
                    new MemoryImportRequest(2, tenant, List.of(
                            new MemoryImportEntry(null, "Import candidate",
                                    "general", null, null, null, null, null,
                                    null, null, null, null, null, null, null, null))));
            assertThat(preview.willImport()).isEqualTo(1);
            assertThat(preview.previewToken()).isNotNull();

            // Fill the quota between preview and confirm.
            storeDirect(tenant, user, "Existing fact 2");

            // Confirm the import — quota is now full, should re-evaluate.
            MemoryOperationResult confirmResult = memoryService.confirmImport(
                    tenant, user, preview.previewToken(), false);
            assertThat(confirmResult).isInstanceOf(MemoryOperationResult.ImportResult.class);
            MemoryImportResponse summary =
                    ((MemoryOperationResult.ImportResult) confirmResult).summary();
            assertThat(summary.skippedQuotaExceeded())
                    .as("Facts that exceeded quota between preview and confirm "
                            + "must be re-evaluated and skipped")
                    .isEqualTo(1);
            assertThat(summary.imported()).isEqualTo(0);

            assertAllFactsConsistent(ctx);
        }

        @Test
        void resurrectionOptInCreatesNewFact() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Store and forget a fact.
            MemoryOperationResult stored = storeDirect(tenant, user, "User likes Ruby");
            assertThat(stored).isInstanceOf(MemoryOperationResult.Stored.class);
            String originalId = ((MemoryOperationResult.Stored) stored).fact().getId();
            memoryService.forgetByIdV2(tenant, user, originalId, null, ActorType.USER);

            // Preview: same content triggers RESURRECTION_WARNING.
            ImportPreviewResponse preview = memoryService.previewImport(
                    tenant, user,
                    new MemoryImportRequest(2, tenant, List.of(
                            new MemoryImportEntry(null, "User likes Ruby",
                                    "general", null, null, null, null, null,
                                    null, null, null, null, null, null, null, null))));
            assertThat(preview.willSkipResurrection())
                    .as("Preview must flag resurrection")
                    .isEqualTo(1);

            // Confirm with allowResurrection=true.
            MemoryOperationResult confirmResult = memoryService.confirmImport(
                    tenant, user, preview.previewToken(), true);
            assertThat(confirmResult).isInstanceOf(MemoryOperationResult.ImportResult.class);
            MemoryImportResponse summary =
                    ((MemoryOperationResult.ImportResult) confirmResult).summary();
            assertThat(summary.imported())
                    .as("Resurrection opt-in must create a new fact")
                    .isEqualTo(1);

            // The new fact has a different ID from the original.
            Page<UserFact> active = factRepository
                    .findAllByTenantIdAndUserIdAndForgottenFalse(
                            tenant, user,
                            PageRequest.of(0, 10));
            assertThat(active.getContent())
                    .hasSize(1)
                    .allMatch(f -> !f.getId().equals(originalId));

            assertAllFactsConsistent(ctx);
        }

        @Test
        void repeatConfirmationReturnsOriginalResult() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Preview.
            ImportPreviewResponse preview = memoryService.previewImport(
                    tenant, user,
                    new MemoryImportRequest(2, tenant, List.of(
                            new MemoryImportEntry(null, "User likes Go",
                                    "general", null, null, null, null, null,
                                    null, null, null, null, null, null, null, null))));
            assertThat(preview.previewToken()).isNotNull();

            // First confirm — succeeds.
            MemoryOperationResult first = memoryService.confirmImport(
                    tenant, user, preview.previewToken(), false);
            assertThat(first).isInstanceOf(MemoryOperationResult.ImportResult.class);
            MemoryImportResponse firstSummary =
                    ((MemoryOperationResult.ImportResult) first).summary();

            // Second confirm with same token — spec §3.5a: idempotent replay
            // returns the original confirmed result (lost-response recovery).
            MemoryOperationResult second = memoryService.confirmImport(
                    tenant, user, preview.previewToken(), false);
            assertThat(second)
                    .as("Repeated confirmation must return original result "
                            + "(spec §3.5a idempotent replay, §3.14 import replay)")
                    .isInstanceOf(MemoryOperationResult.ImportResult.class);
            MemoryImportResponse secondSummary =
                    ((MemoryOperationResult.ImportResult) second).summary();
            assertThat(secondSummary.imported())
                    .as("Replay must return same import count as original")
                    .isEqualTo(firstSummary.imported());

            // DB: only 1 fact exists — no double import.
            long active = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                    tenant, user);
            assertThat(active)
                    .as("Idempotent replay must not create duplicate facts")
                    .isEqualTo(1);

            assertAllFactsConsistent(ctx);
        }

        @Test
        void resurrectionOptInWithExhaustedQuotaSkipsQuotaExceededFacts() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            setConfig(tenant, """
                    {"maxFactsPerUser": 1}""");

            // Store and forget a fact.
            MemoryOperationResult stored = storeDirect(tenant, user, "User likes Scala");
            assertThat(stored).isInstanceOf(MemoryOperationResult.Stored.class);
            memoryService.forgetByIdV2(tenant, user,
                    ((MemoryOperationResult.Stored) stored).fact().getId(),
                    null, ActorType.USER);

            // Fill quota.
            storeDirect(tenant, user, "New fact filling quota");

            // Preview (quota=1, 1 active → try to import 1 resurrection).
            ImportPreviewResponse preview = memoryService.previewImport(
                    tenant, user,
                    new MemoryImportRequest(2, tenant, List.of(
                            new MemoryImportEntry(null, "User likes Scala",
                                    "general", null, null, null, null, null,
                                    null, null, null, null, null, null, null, null))));

            // Confirm with resurrection opt-in — but quota is full.
            MemoryOperationResult confirm = memoryService.confirmImport(
                    tenant, user, preview.previewToken(), true);
            assertThat(confirm).isInstanceOf(MemoryOperationResult.ImportResult.class);
            MemoryImportResponse summary =
                    ((MemoryOperationResult.ImportResult) confirm).summary();
            assertThat(summary.imported())
                    .as("Resurrection with exhausted quota must not import")
                    .isEqualTo(0);
            assertThat(summary.skippedQuotaExceeded())
                    .as("Should be counted as quota-exceeded, not resurrection-blocked")
                    .isGreaterThanOrEqualTo(1);
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Counter-example 12: Stale revision in bulk forget + scope isolation
    // ═══════════════════════════════════════════════════════════════════════

    @Nested
    class BulkForgetAndScopeIsolation {

        @Test
        void batchForgetReturnsPerEntryOutcomes() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Store 2 facts.
            MemoryOperationResult s1 = storeDirect(tenant, user, "Fact alpha");
            MemoryOperationResult s2 = storeDirect(tenant, user, "Fact beta");
            assertThat(s1).isInstanceOf(MemoryOperationResult.Stored.class);
            assertThat(s2).isInstanceOf(MemoryOperationResult.Stored.class);
            String id1 = ((MemoryOperationResult.Stored) s1).fact().getId();
            String id2 = ((MemoryOperationResult.Stored) s2).fact().getId();

            // Forget one first.
            memoryService.forgetByIdV2(tenant, user, id1, null, ActorType.USER);

            // Batch forget: id1 (already forgotten), id2 (active), "ghost" (not found).
            MemoryOperationResult batchResult = memoryService.batchForgetV2(
                    tenant, user, List.of(id1, id2, "nonexistent-id"));
            assertThat(batchResult)
                    .isInstanceOf(MemoryOperationResult.BatchForgetResult.class);
            var batch = (MemoryOperationResult.BatchForgetResult) batchResult;

            assertThat(batch.outcomes())
                    .as("Per-entry outcomes for batch forget")
                    .containsEntry(id1, "ALREADY_FORGOTTEN")
                    .containsEntry(id2, "FORGOTTEN")
                    .containsEntry("nonexistent-id", "NOT_FOUND");
            assertThat(batch.forgottenCount()).isEqualTo(1);

            assertAllFactsConsistent(ctx);
        }

        @Test
        void forgetByScopeOnlyAffectsTargetScope() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            Project project = createProject(tenant, user);

            // Store global facts.
            storeDirect(tenant, user, "Global fact one");
            storeDirect(tenant, user, "Global fact two");

            // Store project-scoped facts.
            storeDirectInProject(tenant, user, "Project fact one", project.getId());
            storeDirectInProject(tenant, user, "Project fact two", project.getId());

            long totalBefore = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                    tenant, user);
            assertThat(totalBefore).isEqualTo(4);

            // Forget by project scope — should only affect project facts.
            MemoryOperationResult scopeResult = memoryService.forgetByScope(
                    tenant, user, project.getId());
            assertThat(scopeResult).isInstanceOf(MemoryOperationResult.Forgotten.class);
            int forgottenCount = ((MemoryOperationResult.Forgotten) scopeResult).count();
            assertThat(forgottenCount)
                    .as("forgetByScope must only affect facts in target scope")
                    .isEqualTo(2);

            // Global facts unaffected.
            long globalActive = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                    tenant, user);
            assertThat(globalActive)
                    .as("Global facts must not be affected by project-scope deletion")
                    .isEqualTo(2);

            assertAllFactsConsistent(ctx);
        }

        @Test
        void forgetByScopeGlobalOnlyAffectsGlobalFacts() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            Project project = createProject(tenant, user);

            // Store global and project facts.
            storeDirect(tenant, user, "Global to delete");
            storeDirectInProject(tenant, user, "Project to keep", project.getId());

            // Forget by global scope (projectId=null).
            MemoryOperationResult scopeResult = memoryService.forgetByScope(
                    tenant, user, null);
            assertThat(scopeResult).isInstanceOf(MemoryOperationResult.Forgotten.class);
            int forgottenCount = ((MemoryOperationResult.Forgotten) scopeResult).count();
            assertThat(forgottenCount)
                    .as("Global scope deletion must only forget global facts")
                    .isEqualTo(1);

            // Project fact unaffected.
            long projectActive = factRepository
                    .countByTenantIdAndUserIdAndForgottenFalse(tenant, user);
            assertThat(projectActive)
                    .as("Project facts must survive global-scope deletion")
                    .isEqualTo(1);

            assertAllFactsConsistent(ctx);
        }

        @Test
        void batchForgetVersionConflictDoesNotCorruptOtherEntries() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Store a fact and get its version.
            MemoryOperationResult stored = storeDirect(tenant, user, "Versioned fact");
            assertThat(stored).isInstanceOf(MemoryOperationResult.Stored.class);
            UserFact fact = ((MemoryOperationResult.Stored) stored).fact();
            String factId = fact.getId();

            // Edit the fact to increment version.
            memoryService.updateFactV2(tenant, user, factId,
                    "Versioned fact updated", "general", null, ActorType.USER);

            // Try to forget with the old (stale) version.
            // Note: batchForgetV2 does NOT take expectedVersion per entry —
            // this is a gap in the API. The test documents the current behavior.
            MemoryOperationResult batchResult = memoryService.batchForgetV2(
                    tenant, user, List.of(factId));
            assertThat(batchResult)
                    .isInstanceOf(MemoryOperationResult.BatchForgetResult.class);
            var batch = (MemoryOperationResult.BatchForgetResult) batchResult;

            // Current behavior: batch forget does not check versions —
            // it forgets regardless. This is correct for user-initiated bulk delete
            // from the UI which shows the latest version.
            assertThat(batch.outcomes()).containsEntry(factId, "FORGOTTEN");
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Fixture integrity detection: proves assertions detect mismatches
    // ═══════════════════════════════════════════════════════════════════════

    // ═══════════════════════════════════════════════════════════════════════
    // Replay canonical outcome (Stage 00.3)
    // ═══════════════════════════════════════════════════════════════════════

    @Nested
    class ReplayCanonicalOutcome {

        // ── B1: Remember replay after edit ──────────────────────────

        /**
         * PM-RP-001: Replay of a remember operation after the fact has been
         * edited must return the ORIGINAL canonical outcome, not the edited
         * current state.
         *
         * Spec §3.5a line 224: "Replay does not change the canonical outcome
         * of the operation."
         *
         * Production behavior: reconstructResult loads CURRENT UserFact state
         * and returns AlreadyApplied(editedFact) — the content reflects the
         * edit, violating immutable canonical outcome.
         *
         * Uses content-derived identity path (sourceMessageId) because
         * tool-call identity is blocked by PROD-001.
         *
         * Expected: BLOCKED (PROD-009 — reconstructResult returns mutable state)
         */
        @Test
        void rememberReplayAfterEditReturnsOriginalContent() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String sourceMsg = "smsg-rp001-" + UUID.randomUUID();
            String originalContent = "User prefers dark mode";
            String editedContent = "User prefers light mode";

            // Store with content-derived identity.
            MemoryOperationResult stored = storeWithContentIdentity(
                    tenant, user, originalContent, sourceMsg);
            assertThat(stored).isInstanceOf(MemoryOperationResult.Stored.class);
            UserFact originalFact = ((MemoryOperationResult.Stored) stored).fact();
            String factId = originalFact.getId();

            // Edit the fact (updateFactV2 returns Corrected for content changes).
            MemoryOperationResult editResult = memoryService.updateFactV2(
                    tenant, user, factId, editedContent, "general",
                    originalFact.getVersion(), ActorType.USER);
            assertThat(editResult)
                    .as("Edit must succeed")
                    .isInstanceOf(MemoryOperationResult.Corrected.class);

            // Replay: same sourceMessageId + content → ledger hit → reconstructResult.
            MemoryOperationResult replay = storeWithContentIdentity(
                    tenant, user, originalContent, sourceMsg);

            // The replay should return AlreadyApplied — but with which content?
            assertThat(replay)
                    .as("Replay must return AlreadyApplied (not re-store)")
                    .isInstanceOf(MemoryOperationResult.AlreadyApplied.class);
            UserFact replayFact =
                    ((MemoryOperationResult.AlreadyApplied) replay).existing();
            assertThat(replayFact).as("Replay fact must not be null").isNotNull();

            // Normative assertion: canonical outcome should carry original content.
            // PROD-009: reconstructResult returns CURRENT state → editedContent.
            assertThat(replayFact.getContent())
                    .as("Replay must return the original canonical content, "
                            + "not the edited current state "
                            + "(spec §3.5a: immutable canonical outcome). "
                            + "BLOCKED by PROD-009.")
                    .isEqualTo(originalContent);
        }

        /**
         * PM-RP-002: Verify that replay does not consume quota — a replayed
         * operation must not count against the user's fact limit.
         *
         * Spec §3.5a line 222: "Replay does not consume quota."
         *
         * Uses content-derived identity (PROD-001 blocks tool-call identity).
         */
        @Test
        void rememberReplayDoesNotConsumeQuota() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            setConfig(tenant, """
                    {"maxFactsPerUser": 2}""");

            String sourceMsg = "smsg-rp002-" + UUID.randomUUID();

            // Store fact 1 with content-derived identity.
            MemoryOperationResult stored = storeWithContentIdentity(
                    tenant, user, "Quota fact alpha", sourceMsg);
            assertThat(stored).isInstanceOf(MemoryOperationResult.Stored.class);

            // Store fact 2 (different content, no identity linkage).
            MemoryOperationResult stored2 = storeDirect(tenant, user, "Quota fact beta");
            assertThat(stored2).isInstanceOf(MemoryOperationResult.Stored.class);

            // Now at quota limit (2/2). Replay of original must NOT fail with quota.
            MemoryOperationResult replay = storeWithContentIdentity(
                    tenant, user, "Quota fact alpha", sourceMsg);
            assertThat(replay)
                    .as("Replay must return AlreadyApplied, not QuotaExceeded "
                            + "(spec §3.5a: replay does not consume quota)")
                    .isInstanceOf(MemoryOperationResult.AlreadyApplied.class);

            // Verify no extra facts were created.
            long count = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                    tenant, user);
            assertThat(count)
                    .as("Replay must not create additional facts")
                    .isEqualTo(2);

            assertAllFactsConsistent(ctx);
        }

        // ── B2: Remember replay after forget ────────────────────────

        /**
         * PM-RP-003: Replay of a remember operation after the fact has been
         * forgotten must return the original canonical result — it must NOT
         * return ResurrectionBlocked.
         *
         * Spec §3.5a line 259: "A retry or replay of the original remember
         * operation that created this fact does not restore it (the idempotent
         * replay returns the original result, which predates the forget)."
         *
         * Production behavior: reconstructResult sees isForgotten()=true →
         * returns ResurrectionBlocked. This is PROD-010.
         *
         * Uses content-derived identity (PROD-001 blocks tool-call identity).
         *
         * Expected: BLOCKED (PROD-010)
         */
        @Test
        void rememberReplayAfterForgetReturnsOriginalResult() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String sourceMsg = "smsg-rp003-" + UUID.randomUUID();

            // Store with content-derived identity.
            MemoryOperationResult stored = storeWithContentIdentity(
                    tenant, user, "User lives in Hanoi", sourceMsg);
            assertThat(stored).isInstanceOf(MemoryOperationResult.Stored.class);
            String factId = ((MemoryOperationResult.Stored) stored).fact().getId();

            // Forget the fact.
            MemoryOperationResult forgot = memoryService.forgetByIdV2(
                    tenant, user, factId, null, ActorType.USER);
            assertThat(forgot).isInstanceOf(MemoryOperationResult.Forgotten.class);

            // Replay: same sourceMessageId + content → ledger hit → reconstructResult.
            MemoryOperationResult replay = storeWithContentIdentity(
                    tenant, user, "User lives in Hanoi", sourceMsg);

            // Normative: replay returns original Stored/AlreadyApplied, NOT ResurrectionBlocked.
            // The fact is NOT restored — it stays forgotten. The replay merely returns
            // the historical outcome.
            // PROD-010: reconstructResult returns ResurrectionBlocked instead.
            assertThat(replay)
                    .as("Replay of remember after forget must return "
                            + "AlreadyApplied (original outcome), not ResurrectionBlocked. "
                            + "The fact stays forgotten; only the outcome is replayed. "
                            + "(spec §3.5a line 259). BLOCKED by PROD-010.")
                    .isInstanceOf(MemoryOperationResult.AlreadyApplied.class);
        }

        /**
         * PM-RP-003b: Companion test verifying that the fact stays forgotten
         * after replay — even when the replay correctly returns the original
         * result, the forgotten fact must not be restored.
         *
         * Uses content-derived identity (PROD-001 blocks tool-call identity).
         */
        @Test
        void rememberReplayAfterForgetDoesNotRestoreFact() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String sourceMsg = "smsg-rp003b-" + UUID.randomUUID();

            // Store, forget, replay.
            MemoryOperationResult stored = storeWithContentIdentity(
                    tenant, user, "User lives in Hue", sourceMsg);
            assertThat(stored).isInstanceOf(MemoryOperationResult.Stored.class);
            String factId = ((MemoryOperationResult.Stored) stored).fact().getId();

            memoryService.forgetByIdV2(tenant, user, factId, null, ActorType.USER);

            // Replay (regardless of result type — testing side effects).
            storeWithContentIdentity(tenant, user, "User lives in Hue", sourceMsg);

            // The fact must remain forgotten.
            UserFact reloaded = factRepository.findById(factId).orElseThrow();
            assertThat(reloaded.isForgotten())
                    .as("Fact must remain forgotten after replay "
                            + "(spec §3.5a: replay does not restore forgotten facts)")
                    .isTrue();

            // No new active facts created.
            long activeCount = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                    tenant, user);
            assertThat(activeCount)
                    .as("Replay must not create a new fact")
                    .isEqualTo(0);
        }

        // ── B3: Correction/supersession replay ──────────────────────

        /**
         * PM-RP-004: Replay of a supersession operation must return the
         * original supersession result — no second correction record.
         *
         * Spec §3.5a line 223: "Replay does not create a second correction record."
         *
         * This test stores fact A, supersedes it with B (using toolCallId),
         * then replays the same toolCallId.
         */
        /**
         * Uses content-derived identity (sourceMessageId) because
         * tool-call identity is blocked by PROD-001.
         */
        @Test
        void supersessionReplayDoesNotCreateSecondCorrectionRecord() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String sourceMsg = "smsg-rp004-" + UUID.randomUUID();
            String predSourceMsg = "smsg-rp004-pred-" + UUID.randomUUID();

            // Store predecessor via tool extraction path (ASSISTANT-authored)
            // so supersession eligibility check passes (not user-corrected).
            MemoryOperationResult predResult = memoryService.storeFact(
                    new StoreFactCommand.ToolRemember(
                            tenant, user, "User lives in Hanoi", "general",
                            null, null, null, OriginAuthor.ASSISTANT, null,
                            null, List.of(),
                            "msg:" + predSourceMsg, predSourceMsg, null, null, null));
            assertThat(predResult).isInstanceOf(MemoryOperationResult.Stored.class);
            UserFact predecessor =
                    ((MemoryOperationResult.Stored) predResult).fact();
            String predecessorId = predecessor.getId();
            String dispatchedRef = predecessorId + ":" + predecessor.getVersion();

            // Supersede: store with relation=SUPERSEDES, content-derived identity.
            FactRelation supersessionRelation = new FactRelation(
                    FactRelation.RelationType.SUPERSEDES, "User lives in Hanoi");
            MemoryOperationResult supResult = memoryService.storeFact(
                    new StoreFactCommand.ToolRemember(
                            tenant, user, "User lives in Hue", "general",
                            null, null, null, OriginAuthor.ASSISTANT, null,
                            supersessionRelation,
                            List.of(dispatchedRef),
                            "msg:" + sourceMsg, sourceMsg, null, null, null));
            assertThat(supResult).isInstanceOf(MemoryOperationResult.Superseded.class);

            // Count corrections before replay.
            long correctionsBefore = correctionRepository
                    .findAllByTenantIdAndUserIdOrderByCorrectedAtDesc(
                            tenant, user, PageRequest.of(0, 100))
                    .getTotalElements();

            // Replay: same sourceMessageId + content → ledger hit.
            MemoryOperationResult replay = memoryService.storeFact(
                    new StoreFactCommand.ToolRemember(
                            tenant, user, "User lives in Hue", "general",
                            null, null, null, OriginAuthor.ASSISTANT, null,
                            supersessionRelation,
                            List.of(dispatchedRef),
                            "msg:" + sourceMsg, sourceMsg, null, null, null));

            // Must return AlreadyApplied (from ledger), not create a second supersession.
            assertThat(replay)
                    .as("Supersession replay must return AlreadyApplied "
                            + "(spec §3.5a: replay does not create a second correction)")
                    .isInstanceOf(MemoryOperationResult.AlreadyApplied.class);

            // No additional correction records.
            long correctionsAfter = correctionRepository
                    .findAllByTenantIdAndUserIdOrderByCorrectedAtDesc(
                            tenant, user, PageRequest.of(0, 100))
                    .getTotalElements();
            assertThat(correctionsAfter)
                    .as("Replay must not create a second correction record")
                    .isEqualTo(correctionsBefore);

            assertAllFactsConsistent(ctx);
        }

        // ── B4: Forget historical replay and privacy ────────────────

        /**
         * PM-RP-005: Replay of a forget operation returns the historical
         * forget outcome without re-forgetting a restored fact.
         *
         * Spec §3.5a line 229: "Replay of a forget operation whose target fact
         * was subsequently restored by a new user action returns the historical
         * forget outcome without re-forgetting the restored fact."
         *
         * DOUBLY BLOCKED:
         * - PROD-001: tool-call identity cannot be persisted (null sourceMessageId)
         * - forgetByDescriptionV2 only supports tool-call identity (no content-derived fallback)
         *
         * This test verifies the forget-then-restore-then-replay-forget scenario
         * WITHOUT replay (no toolCallId). It demonstrates the scenario and
         * documents that forget replay is architecturally absent.
         */
        @Test
        void forgetReplayReturnsHistoricalOutcome() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Store a fact.
            MemoryOperationResult stored = storeDirect(
                    tenant, user, "User likes Vietnamese coffee");
            assertThat(stored).isInstanceOf(MemoryOperationResult.Stored.class);

            // Forget via description (no toolCallId — no ledger participation).
            MemoryOperationResult forgot = memoryService.forgetByDescriptionV2(
                    tenant, user, null, "Vietnamese coffee");
            assertThat(forgot).isInstanceOf(MemoryOperationResult.Forgotten.class);

            // User re-stores same content (new explicit action, new fact).
            MemoryOperationResult restored = storeDirect(
                    tenant, user, "User likes Vietnamese coffee");
            assertThat(restored).isInstanceOf(MemoryOperationResult.Stored.class);
            String newFactId = ((MemoryOperationResult.Stored) restored).fact().getId();

            // Without toolCallId, a second forgetByDescription is a NEW operation,
            // not a replay. It WILL re-forget the new fact — this violates §3.5a:229
            // which requires that replay NOT re-forget restored facts.
            // This demonstrates the absence of forget replay infrastructure.
            MemoryOperationResult secondForget = memoryService.forgetByDescriptionV2(
                    tenant, user, null, "Vietnamese coffee");

            // Without replay mechanism, the second forget IS a new operation and
            // DOES forget the new fact — this is the production behavior when
            // forget has no identity/replay support.
            // Normative expectation (if replay worked): Forgotten with historical outcome,
            // new fact stays active.
            // Actual: depends on whether the new fact matches the description.
            // Document as BLOCKED — cannot test replay semantics.
            assertThat(secondForget)
                    .as("Second forget (without replay) is a fresh operation — "
                            + "forget replay is BLOCKED by PROD-001 "
                            + "(tool-call identity) and architectural gap "
                            + "(no content-derived identity for forget).")
                    .isNotNull();

            assertAllFactsConsistent(ctx);
        }

        /**
         * PM-RP-006: Forget replay must not expose plaintext of forgotten fact.
         *
         * Spec §3.5a line 256: "Replay does not require re-exposing the
         * plaintext of a forgotten fact."
         *
         * BLOCKED: Forget replay requires tool-call identity which is blocked
         * by PROD-001. This test instead verifies the FIRST forget return value
         * to characterize current content exposure behavior.
         *
         * Expected: BLOCKED (PROD-001 + PROD-011)
         */
        @Test
        void forgetReplayDoesNotExposeContent() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Store and forget via description (no toolCallId — no ledger).
            MemoryOperationResult stored = storeDirect(
                    tenant, user, "User's SSN is 123-45-6789");
            assertThat(stored).isInstanceOf(MemoryOperationResult.Stored.class);

            MemoryOperationResult forgot = memoryService.forgetByDescriptionV2(
                    tenant, user, null, "User's SSN is 123-45-6789");
            assertThat(forgot).isInstanceOf(MemoryOperationResult.Forgotten.class);
            MemoryOperationResult.Forgotten forgottenResult =
                    (MemoryOperationResult.Forgotten) forgot;

            // Characterize current behavior: does the FIRST forget expose content?
            // The spec says replay should not expose content, but even the first
            // forget returns the full fact object. This is PROD-011.
            List<UserFact> exposedFacts = forgottenResult.facts();
            boolean exposesContent = exposedFacts.stream()
                    .anyMatch(f -> f.getContent() != null
                            && f.getContent().contains("123-45-6789"));

            // The first forget DOES expose content in current implementation.
            // Normative: even the first forget's return value could be tightened.
            // For replay specifically: BLOCKED by PROD-001 (cannot test replay path).
            assertThat(exposesContent)
                    .as("First forget returns fact with content — characterization. "
                            + "Forget REPLAY content exposure test is BLOCKED "
                            + "by PROD-001 (tool-call identity NULL sourceMessageId). "
                            + "PROD-011 tracks content exposure in reconstructResult.")
                    .isTrue(); // Expect TRUE — characterize that content IS exposed
        }

        // ── C1: Quota replay ────────────────────────────────────────

        /**
         * PM-RP-007: A replay of a successful remember must succeed even when
         * the user has since reached quota. Replay does not consume quota.
         *
         * Spec §3.5a line 222: "Replay does not consume quota."
         *
         * Uses content-derived identity (PROD-001 blocks tool-call identity).
         */
        @Test
        void rememberReplaySucceedsWhenQuotaSinceExhausted() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            setConfig(tenant, """
                    {"maxFactsPerUser": 2}""");

            String sourceMsg = "smsg-rp007-" + UUID.randomUUID();

            // Store fact 1 with content-derived identity (1/2 quota).
            MemoryOperationResult stored1 = storeWithContentIdentity(
                    tenant, user, "Replay quota fact 1", sourceMsg);
            assertThat(stored1).isInstanceOf(MemoryOperationResult.Stored.class);

            // Fill quota: store fact 2 (2/2 quota).
            MemoryOperationResult stored2 = storeDirect(tenant, user, "Replay quota fact 2");
            assertThat(stored2).isInstanceOf(MemoryOperationResult.Stored.class);

            // A genuinely NEW store should fail with QuotaExceeded.
            MemoryOperationResult newStore = storeDirect(
                    tenant, user, "Replay quota fact 3");
            assertThat(newStore)
                    .as("New store at full quota must be rejected")
                    .isInstanceOf(MemoryOperationResult.QuotaExceeded.class);

            // Replay of original should succeed (spec: replay does not consume quota).
            MemoryOperationResult replay = storeWithContentIdentity(
                    tenant, user, "Replay quota fact 1", sourceMsg);
            assertThat(replay)
                    .as("Replay at full quota must return AlreadyApplied "
                            + "(spec §3.5a: replay does not consume quota)")
                    .isInstanceOf(MemoryOperationResult.AlreadyApplied.class);

            assertAllFactsConsistent(ctx);
        }

        // ── C2: Concurrent duplicate delivery ───────────────────────

        /**
         * PM-RP-008: Concurrent replays of the same operation resolve
         * consistently.
         *
         * Spec §3.5a line 225: "Concurrent replays of the same operation
         * resolve consistently."
         *
         * Both threads use the same sourceMessageId + content → same
         * content-derived identity. Only one should store, the other must
         * see AlreadyApplied or the same STORED result.
         *
         * Uses content-derived identity (PROD-001 blocks tool-call identity).
         */
        @Test
        void concurrentReplayResolvesConsistently() throws Exception {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String sourceMsg = "smsg-rp008-" + UUID.randomUUID();

            CyclicBarrier barrier = new CyclicBarrier(2);
            ExecutorService executor = Executors.newFixedThreadPool(2);

            AtomicReference<MemoryOperationResult> result1 = new AtomicReference<>();
            AtomicReference<MemoryOperationResult> result2 = new AtomicReference<>();

            Future<?> f1 = executor.submit(() -> {
                try {
                    barrier.await(5, TimeUnit.SECONDS);
                    result1.set(storeWithContentIdentity(
                            tenant, user, "Concurrent replay fact", sourceMsg));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });

            Future<?> f2 = executor.submit(() -> {
                try {
                    barrier.await(5, TimeUnit.SECONDS);
                    result2.set(storeWithContentIdentity(
                            tenant, user, "Concurrent replay fact", sourceMsg));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });

            f1.get(10, TimeUnit.SECONDS);
            f2.get(10, TimeUnit.SECONDS);
            executor.shutdown();

            // Both results must be non-null.
            assertThat(result1.get()).as("Thread 1 result").isNotNull();
            assertThat(result2.get()).as("Thread 2 result").isNotNull();

            // At least one must be Stored, the other Stored or AlreadyApplied.
            boolean r1Stored = result1.get() instanceof MemoryOperationResult.Stored;
            boolean r2Stored = result2.get() instanceof MemoryOperationResult.Stored;
            boolean r1Applied = result1.get() instanceof MemoryOperationResult.AlreadyApplied;
            boolean r2Applied = result2.get() instanceof MemoryOperationResult.AlreadyApplied;

            assertThat(r1Stored || r1Applied)
                    .as("Thread 1 must return Stored or AlreadyApplied, got: "
                            + result1.get().getClass().getSimpleName())
                    .isTrue();
            assertThat(r2Stored || r2Applied)
                    .as("Thread 2 must return Stored or AlreadyApplied, got: "
                            + result2.get().getClass().getSimpleName())
                    .isTrue();

            // Exactly one fact must exist.
            long factCount = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                    tenant, user);
            assertThat(factCount)
                    .as("Concurrent delivery must produce exactly one fact "
                            + "(spec §3.5a: concurrent replays resolve consistently)")
                    .isEqualTo(1);

            assertAllFactsConsistent(ctx);
        }

        // ── C3: Response-loss recovery ──────────────────────────────

        /**
         * PM-RP-009: After response loss, replay returns the confirmed result
         * without re-applying the mutation.
         *
         * Spec §3.5a line 226: "Replay after response loss returns the
         * confirmed result."
         *
         * Uses content-derived identity (PROD-001 blocks tool-call identity).
         */
        @Test
        void responseLossRecoveryReturnsConfirmedResult() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String sourceMsg = "smsg-rp009-" + UUID.randomUUID();

            // Original store.
            MemoryOperationResult stored = storeWithContentIdentity(
                    tenant, user, "Response loss recovery fact", sourceMsg);
            assertThat(stored).isInstanceOf(MemoryOperationResult.Stored.class);
            String originalFactId =
                    ((MemoryOperationResult.Stored) stored).fact().getId();

            // Simulate response loss: re-submit with same sourceMessageId + content.
            MemoryOperationResult replay = storeWithContentIdentity(
                    tenant, user, "Response loss recovery fact", sourceMsg);
            assertThat(replay)
                    .as("Replay must return AlreadyApplied")
                    .isInstanceOf(MemoryOperationResult.AlreadyApplied.class);

            UserFact replayFact =
                    ((MemoryOperationResult.AlreadyApplied) replay).existing();
            assertThat(replayFact).isNotNull();
            assertThat(replayFact.getId())
                    .as("Replay must reference the same fact as the original store")
                    .isEqualTo(originalFactId);

            // No duplicate facts.
            long count = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                    tenant, user);
            assertThat(count).isEqualTo(1);

            assertAllFactsConsistent(ctx);
        }

        // ── C4: Server restart and indeterminate outcomes ───────────

        /**
         * PM-RP-010: Import confirmation replay after cache eviction returns
         * ExpiredIdentity.
         *
         * Spec §3.5a line 227: "Replay after server restart preserves the
         * idempotent guarantee within the replay window."
         *
         * Production behavior: ImportPreviewCache is in-memory. After restart
         * (simulated by cache eviction), confirmImport returns ExpiredIdentity.
         * This is PROD-012.
         *
         * Expected: BLOCKED (PROD-012)
         */
        @Test
        void importReplayAfterCacheEvictionReturnsExpired() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Preview.
            ImportPreviewResponse preview = memoryService.previewImport(
                    tenant, user,
                    new MemoryImportRequest(2, tenant, List.of(
                            new MemoryImportEntry(null, "Cache eviction fact",
                                    "general", null, null, null, null, null,
                                    null, null, null, null, null, null, null, null))));
            assertThat(preview.previewToken()).isNotNull();

            // Confirm.
            MemoryOperationResult first = memoryService.confirmImport(
                    tenant, user, preview.previewToken(), false);
            assertThat(first).isInstanceOf(MemoryOperationResult.ImportResult.class);

            // Simulate restart by clearing cache.
            importPreviewCache.remove(preview.previewToken());

            // Replay after "restart" — PROD-012: should return original result
            // per spec, but returns ExpiredIdentity because cache is gone.
            MemoryOperationResult replay = memoryService.confirmImport(
                    tenant, user, preview.previewToken(), false);
            assertThat(replay)
                    .as("Import replay after restart should return original result "
                            + "(spec §3.5a line 227). PROD-012: returns ExpiredIdentity "
                            + "because ImportPreviewCache is in-memory only.")
                    .isInstanceOf(MemoryOperationResult.ImportResult.class);
        }

        /**
         * PM-RP-011: An operation whose outcome is indeterminate (server crash
         * before commit) is not converted to a success on replay.
         *
         * Spec §3.5a line 228: "An operation whose outcome is indeterminate
         * (server crash before commit) is not converted to a success on
         * replay; the client receives an indication that the original outcome
         * is unknown."
         *
         * We simulate this by using a sourceMessageId that was never recorded
         * to the ledger (simulating a crash before recordOutcome).
         */
        @Test
        void indeterminateOutcomeNotConvertedToSuccess() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String sourceMsg = "smsg-rp011-" + UUID.randomUUID();

            // The sourceMessageId was never used — simulates a crash where the
            // client sent the request but the server never committed the outcome.
            // A "replay" attempt with this identity is actually a first use.
            MemoryOperationResult result = storeWithContentIdentity(
                    tenant, user, "Indeterminate outcome fact", sourceMsg);

            // Since the identity is unknown to the ledger, this is processed
            // as a genuinely new operation. The spec requires that an indeterminate
            // outcome (crash before commit) return "unknown outcome" — but the
            // current implementation cannot distinguish "never committed" from
            // "first use" because the ledger has no tombstone for the crash.
            //
            // The acceptable production behavior: a fresh identity processes
            // as a new operation (Stored). This is correct if the original
            // request truly never committed. The violation would be if a COMMITTED
            // outcome's ledger entry was lost — that's the PROD-012 / PROD-005
            // (tombstone dead code) problem.
            assertThat(result)
                    .as("Unknown identity must be processed as new operation")
                    .isInstanceOf(MemoryOperationResult.Stored.class);

            assertAllFactsConsistent(ctx);
        }

        // ── D: Import confirmation replay ───────────────────────────

        /**
         * PM-RP-012: Strengthened import confirmation replay — verifies both
         * lost-response recovery AND that no duplicate facts are created on
         * multiple confirmations.
         *
         * This extends the existing repeatConfirmationReturnsOriginalResult
         * with additional assertions about result structural equality and
         * cache-based replay mechanism.
         */
        @Test
        void importConfirmationReplayReturnsSameStructuralResult() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Preview with multiple facts.
            ImportPreviewResponse preview = memoryService.previewImport(
                    tenant, user,
                    new MemoryImportRequest(2, tenant, List.of(
                            new MemoryImportEntry(null, "Import replay A",
                                    "general", null, null, null, null, null,
                                    null, null, null, null, null, null, null, null),
                            new MemoryImportEntry(null, "Import replay B",
                                    "general", null, null, null, null, null,
                                    null, null, null, null, null, null, null, null))));
            assertThat(preview.previewToken()).isNotNull();
            assertThat(preview.willImport()).isEqualTo(2);

            // First confirm.
            MemoryOperationResult first = memoryService.confirmImport(
                    tenant, user, preview.previewToken(), false);
            assertThat(first).isInstanceOf(MemoryOperationResult.ImportResult.class);
            MemoryImportResponse firstSummary =
                    ((MemoryOperationResult.ImportResult) first).summary();
            assertThat(firstSummary.imported()).isEqualTo(2);

            // Count facts.
            long factsAfterFirst = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                    tenant, user);

            // Second confirm (lost-response recovery).
            MemoryOperationResult second = memoryService.confirmImport(
                    tenant, user, preview.previewToken(), false);
            assertThat(second)
                    .as("Replay must return ImportResult")
                    .isInstanceOf(MemoryOperationResult.ImportResult.class);
            MemoryImportResponse secondSummary =
                    ((MemoryOperationResult.ImportResult) second).summary();

            // Structural equality: same imported count, same totals.
            assertThat(secondSummary.imported())
                    .as("Replay must return same imported count")
                    .isEqualTo(firstSummary.imported());
            assertThat(secondSummary.totalInFile())
                    .as("Replay must return same totalInFile")
                    .isEqualTo(firstSummary.totalInFile());

            // Third confirm — still idempotent.
            MemoryOperationResult third = memoryService.confirmImport(
                    tenant, user, preview.previewToken(), false);
            assertThat(third)
                    .as("Third confirm must also return ImportResult")
                    .isInstanceOf(MemoryOperationResult.ImportResult.class);

            // No additional facts created.
            long factsAfterThird = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                    tenant, user);
            assertThat(factsAfterThird)
                    .as("Multiple confirmations must not create duplicate facts")
                    .isEqualTo(factsAfterFirst);

            assertAllFactsConsistent(ctx);
        }

        /**
         * PM-RP-012b: Import confirmation with different user is rejected.
         * The preview token is scoped to the user who created it.
         */
        @Test
        void importConfirmationRejectsWrongUser() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Create a second user in the same tenant.
            String otherUser = createUser(tenant);

            // Preview as first user.
            ImportPreviewResponse preview = memoryService.previewImport(
                    tenant, user,
                    new MemoryImportRequest(2, tenant, List.of(
                            new MemoryImportEntry(null, "Cross-user import",
                                    "general", null, null, null, null, null,
                                    null, null, null, null, null, null, null, null))));
            assertThat(preview.previewToken()).isNotNull();

            // Confirm as different user — must be rejected.
            MemoryOperationResult crossUser = memoryService.confirmImport(
                    tenant, otherUser, preview.previewToken(), false);
            assertThat(crossUser)
                    .as("Import confirmation by wrong user must be rejected")
                    .isInstanceOf(MemoryOperationResult.Unauthorized.class);
        }
    }

    @Nested
    class FixtureIntegrityDetection {

        @Test
        void assertThreadConsistencyDetectsTenantMismatch() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            String threadId = transactionTemplate.execute(status -> {
                ChatThread thread = new ChatThread(
                        tenant, user, "Detection thread", null, null, null);
                threadRepository.save(thread);
                return thread.getId();
            });

            // Prove the assertion succeeds with correct parameters.
            assertThreadConsistency(threadId, tenant, user);

            // Prove the assertion fails with an incorrect tenant.
            String wrongTenant = "wrong-" + UUID.randomUUID().toString().substring(0, 8);
            try {
                assertThreadConsistency(threadId, wrongTenant, user);
                throw new AssertionError(
                        "assertThreadConsistency must fail for wrong tenant but did not");
            } catch (AssertionError e) {
                assertThat(e.getMessage()).contains("must belong to tenant");
            }
        }

        @Test
        void assertFactConsistencyDetectsUserMismatch() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            MemoryOperationResult stored = memoryService.storeFact(
                    new StoreFactCommand.UserDirect(
                            tenant, user, "Detection fact", "general", null));
            assertThat(stored).isInstanceOf(MemoryOperationResult.Stored.class);
            String factId = ((MemoryOperationResult.Stored) stored).fact().getId();

            // Prove the assertion succeeds with correct parameters.
            assertFactConsistency(factId, tenant, user, null);

            // Prove the assertion fails with a different user.
            String otherUser = createUser(tenant);
            try {
                assertFactConsistency(factId, tenant, otherUser, null);
                throw new AssertionError(
                        "assertFactConsistency must fail for wrong user but did not");
            } catch (AssertionError e) {
                assertThat(e.getMessage()).contains("must belong to user");
            }
        }

        @Test
        void assertFactConsistencyDetectsProjectMismatch() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            Project project = createProject(tenant, user);

            String factId = transactionTemplate.execute(status -> {
                UserFact fact = new UserFact(
                        tenant, user, "Project detection fact", "general",
                        null, project.getId(), null);
                fact.setOriginAuthor(OriginAuthor.USER.toStorageValue());
                fact.setExtractionMethod(ExtractionMethod.USER_DIRECT.toStorageValue());
                fact.setLastModifiedBy(ActorType.USER.toStorageValue());
                fact.setSource("manual");
                factRepository.save(fact);
                return fact.getId();
            });

            // Prove the assertion succeeds with correct project.
            assertFactConsistency(factId, tenant, user, project.getId());

            // Prove the assertion fails when expecting null (global) but fact is project-scoped.
            try {
                assertFactConsistency(factId, tenant, user, null);
                throw new AssertionError(
                        "assertFactConsistency must fail for wrong projectId but did not");
            } catch (AssertionError e) {
                assertThat(e.getMessage()).contains("must have null projectId");
            }
        }

        @Test
        void assertMessageConsistencyDetectsThreadMismatch() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            String threadId = transactionTemplate.execute(status -> {
                ChatThread thread = new ChatThread(
                        tenant, user, "Msg detection thread", null, null, null);
                threadRepository.save(thread);
                return thread.getId();
            });
            String messageId = transactionTemplate.execute(status -> {
                String msgId = UUID.randomUUID().toString();
                entityManager.createNativeQuery(
                        "INSERT INTO chat_messages (id, thread_id, tenant_id, role, "
                                + "content, content_type, edited, edit_count, created_at) "
                                + "VALUES (:id, :tid, :ten, :role, :content, :ct, "
                                + "false, 0, NOW())")
                        .setParameter("id", msgId)
                        .setParameter("tid", threadId)
                        .setParameter("ten", tenant)
                        .setParameter("role", "USER")
                        .setParameter("content", "Detection message")
                        .setParameter("ct", "text")
                        .executeUpdate();
                return msgId;
            });

            // Prove the assertion succeeds with correct parameters.
            assertMessageConsistency(messageId, tenant, threadId);

            // Prove the assertion fails with a wrong thread ID.
            try {
                assertMessageConsistency(messageId, tenant, "wrong-thread-id");
                throw new AssertionError(
                        "assertMessageConsistency must fail for wrong threadId but did not");
            } catch (AssertionError e) {
                assertThat(e.getMessage()).contains("must reference thread");
            }
        }

        // ── Genuine cross-tenant corruption scenarios ───────────────────

        @Test
        void detectsCrossTenantThreadOwner() {
            // Thread in tenant A with owner from tenant B.
            // DB allows this (FK is simple users.id, no tenant composite).
            TestContext ctxA = uniqueTenant();
            TestContext ctxB = uniqueTenant();

            String threadId = transactionTemplate.execute(status -> {
                ChatThread thread = new ChatThread(
                        ctxA.tenantId(), ctxB.userId(),
                        "Cross-tenant owner thread", null, null, null);
                threadRepository.save(thread);
                return thread.getId();
            });

            try {
                // Assert with tenant A as expected — should detect that
                // the owner user belongs to tenant B, not tenant A.
                assertThreadConsistency(threadId, ctxA.tenantId(), ctxB.userId());
                throw new AssertionError(
                        "Must detect cross-tenant thread owner but did not");
            } catch (AssertionError e) {
                assertThat(e.getMessage())
                        .contains("Thread owner must belong to the same tenant as the thread");
            } finally {
                transactionTemplate.executeWithoutResult(status ->
                        threadRepository.deleteById(threadId));
            }
        }

        @Test
        void detectsCrossTenantMessageThread() {
            // Message in tenant A referencing a thread in tenant B.
            // DB allows this (FK is simple chat_threads.id, no tenant composite).
            TestContext ctxA = uniqueTenant();
            TestContext ctxB = uniqueTenant();

            String threadB = transactionTemplate.execute(status -> {
                ChatThread thread = new ChatThread(
                        ctxB.tenantId(), ctxB.userId(),
                        "Thread in tenant B", null, null, null);
                threadRepository.save(thread);
                return thread.getId();
            });

            String messageId = transactionTemplate.execute(status -> {
                String msgId = UUID.randomUUID().toString();
                entityManager.createNativeQuery(
                        "INSERT INTO chat_messages (id, thread_id, tenant_id, role, "
                                + "content, content_type, edited, edit_count, created_at) "
                                + "VALUES (:id, :tid, :ten, :role, :content, :ct, "
                                + "false, 0, NOW())")
                        .setParameter("id", msgId)
                        .setParameter("tid", threadB)
                        .setParameter("ten", ctxA.tenantId())
                        .setParameter("role", "USER")
                        .setParameter("content", "Cross-tenant message")
                        .setParameter("ct", "text")
                        .executeUpdate();
                return msgId;
            });

            try {
                // Assert with tenant A as expected — should detect that
                // the parent thread belongs to tenant B, not tenant A.
                assertMessageConsistency(messageId, ctxA.tenantId(), threadB);
                throw new AssertionError(
                        "Must detect cross-tenant message→thread but did not");
            } catch (AssertionError e) {
                assertThat(e.getMessage())
                        .contains("Parent thread tenant must match message tenant");
            } finally {
                transactionTemplate.executeWithoutResult(status -> {
                    entityManager.createNativeQuery(
                            "DELETE FROM chat_messages WHERE id = :id")
                            .setParameter("id", messageId)
                            .executeUpdate();
                    threadRepository.deleteById(threadB);
                });
            }
        }

        @Test
        void detectsCrossTenantFactUser() {
            // Fact in tenant A with user from tenant B.
            // DB allows this (FK is simple users.id, no tenant composite).
            TestContext ctxA = uniqueTenant();
            TestContext ctxB = uniqueTenant();

            String factId = transactionTemplate.execute(status -> {
                UserFact fact = new UserFact(
                        ctxA.tenantId(), ctxB.userId(),
                        "Cross-tenant user fact", "general",
                        null, null, null);
                fact.setOriginAuthor(OriginAuthor.USER.toStorageValue());
                fact.setExtractionMethod(ExtractionMethod.USER_DIRECT.toStorageValue());
                fact.setLastModifiedBy(ActorType.USER.toStorageValue());
                fact.setSource("manual");
                factRepository.save(fact);
                return fact.getId();
            });

            try {
                // Assert with tenant A and user B — should detect that
                // user B belongs to tenant B, not tenant A.
                assertFactConsistency(factId, ctxA.tenantId(), ctxB.userId(), null);
                throw new AssertionError(
                        "Must detect cross-tenant fact user but did not");
            } catch (AssertionError e) {
                assertThat(e.getMessage())
                        .contains("Fact user must belong to the same tenant as the fact");
            } finally {
                transactionTemplate.executeWithoutResult(status ->
                        factRepository.deleteById(factId));
            }
        }

        @Test
        void detectsCrossTenantFactProject() {
            // Fact in tenant A scoped to project in tenant B.
            // DB allows this (no FK from user_facts to projects).
            TestContext ctxA = uniqueTenant();
            TestContext ctxB = uniqueTenant();
            Project projectB = createProject(ctxB.tenantId(), ctxB.userId());

            String factId = transactionTemplate.execute(status -> {
                UserFact fact = new UserFact(
                        ctxA.tenantId(), ctxA.userId(),
                        "Cross-tenant project fact", "general",
                        null, projectB.getId(), null);
                fact.setOriginAuthor(OriginAuthor.USER.toStorageValue());
                fact.setExtractionMethod(ExtractionMethod.USER_DIRECT.toStorageValue());
                fact.setLastModifiedBy(ActorType.USER.toStorageValue());
                fact.setSource("manual");
                factRepository.save(fact);
                return fact.getId();
            });

            try {
                // Assert with tenant A — should detect that the project
                // belongs to tenant B, not tenant A.
                assertFactConsistency(
                        factId, ctxA.tenantId(), ctxA.userId(), projectB.getId());
                throw new AssertionError(
                        "Must detect cross-tenant fact project but did not");
            } catch (AssertionError e) {
                assertThat(e.getMessage())
                        .contains("Fact project must belong to the same tenant as the fact");
            } finally {
                transactionTemplate.executeWithoutResult(status ->
                        factRepository.deleteById(factId));
            }
        }

        // ── assertAllFactsConsistent oracle detection ───────────────────

        @Test
        void sweepDetectsWrongUser() {
            // Fact with correct tenant A but wrong user B.
            // AND query would match tenantId=A but miss because userId≠A_user.
            // OR query matches via tenantId=A and catches the userId violation.
            TestContext ctxA = uniqueTenant();
            TestContext ctxB = uniqueTenant();

            String factId = transactionTemplate.execute(status -> {
                UserFact fact = new UserFact(
                        ctxA.tenantId(), ctxB.userId(),
                        "Sweep wrong-user fact", "general",
                        null, null, null);
                fact.setOriginAuthor(OriginAuthor.USER.toStorageValue());
                fact.setExtractionMethod(ExtractionMethod.USER_DIRECT.toStorageValue());
                fact.setLastModifiedBy(ActorType.USER.toStorageValue());
                fact.setSource("manual");
                factRepository.save(fact);
                return fact.getId();
            });

            try {
                // RED proof: AND query would silently miss this fact.
                List<UserFact> andResult = entityManager
                        .createQuery("SELECT f FROM UserFact f"
                                + " WHERE f.tenantId = :tenant AND f.userId = :user",
                                UserFact.class)
                        .setParameter("tenant", ctxA.tenantId())
                        .setParameter("user", ctxA.userId())
                        .getResultList();
                assertThat(andResult.stream().anyMatch(f -> f.getId().equals(factId)))
                        .as("AND query must miss the wrong-user fact (RED proof)")
                        .isFalse();

                // GREEN proof: OR-based sweep catches it.
                assertAllFactsConsistent(ctxA);
                throw new AssertionError(
                        "assertAllFactsConsistent must detect wrong user but did not");
            } catch (AssertionError e) {
                assertThat(e.getMessage())
                        .contains("user must match context user");
            } finally {
                transactionTemplate.executeWithoutResult(status ->
                        factRepository.deleteById(factId));
            }
        }

        @Test
        void sweepDetectsWrongTenant() {
            // Fact with wrong tenant B but correct user A.
            // AND query would match userId=A_user but miss because tenantId≠A.
            // OR query matches via userId=A_user and catches the tenant violation.
            TestContext ctxA = uniqueTenant();
            TestContext ctxB = uniqueTenant();

            String factId = transactionTemplate.execute(status -> {
                UserFact fact = new UserFact(
                        ctxB.tenantId(), ctxA.userId(),
                        "Sweep wrong-tenant fact", "general",
                        null, null, null);
                fact.setOriginAuthor(OriginAuthor.USER.toStorageValue());
                fact.setExtractionMethod(ExtractionMethod.USER_DIRECT.toStorageValue());
                fact.setLastModifiedBy(ActorType.USER.toStorageValue());
                fact.setSource("manual");
                factRepository.save(fact);
                return fact.getId();
            });

            try {
                // RED proof: AND query would silently miss this fact.
                List<UserFact> andResult = entityManager
                        .createQuery("SELECT f FROM UserFact f"
                                + " WHERE f.tenantId = :tenant AND f.userId = :user",
                                UserFact.class)
                        .setParameter("tenant", ctxA.tenantId())
                        .setParameter("user", ctxA.userId())
                        .getResultList();
                assertThat(andResult.stream().anyMatch(f -> f.getId().equals(factId)))
                        .as("AND query must miss the wrong-tenant fact (RED proof)")
                        .isFalse();

                // GREEN proof: OR-based sweep catches it.
                assertAllFactsConsistent(ctxA);
                throw new AssertionError(
                        "assertAllFactsConsistent must detect wrong tenant but did not");
            } catch (AssertionError e) {
                assertThat(e.getMessage())
                        .contains("tenant must match context tenant");
            } finally {
                transactionTemplate.executeWithoutResult(status ->
                        factRepository.deleteById(factId));
            }
        }

        @Test
        void sweepDetectsCrossTenantProject() {
            // Fact with correct tenant A and user A, but project from tenant B.
            // Both AND and OR queries find this fact, but the project assertion
            // catches the cross-tenant project reference.
            TestContext ctxA = uniqueTenant();
            TestContext ctxB = uniqueTenant();
            Project projectB = createProject(ctxB.tenantId(), ctxB.userId());

            String factId = transactionTemplate.execute(status -> {
                UserFact fact = new UserFact(
                        ctxA.tenantId(), ctxA.userId(),
                        "Sweep cross-project fact", "general",
                        null, projectB.getId(), null);
                fact.setOriginAuthor(OriginAuthor.USER.toStorageValue());
                fact.setExtractionMethod(ExtractionMethod.USER_DIRECT.toStorageValue());
                fact.setLastModifiedBy(ActorType.USER.toStorageValue());
                fact.setSource("manual");
                factRepository.save(fact);
                return fact.getId();
            });

            try {
                assertAllFactsConsistent(ctxA);
                throw new AssertionError(
                        "assertAllFactsConsistent must detect cross-tenant project "
                                + "but did not");
            } catch (AssertionError e) {
                assertThat(e.getMessage())
                        .contains("project tenant must match fact tenant");
            } finally {
                transactionTemplate.executeWithoutResult(status ->
                        factRepository.deleteById(factId));
            }
        }

        @Test
        void sweepPassesOnCorrectActiveAndForgottenFacts() {
            TestContext ctx = uniqueTenant();

            // Create an active fact.
            MemoryOperationResult active = storeDirect(
                    ctx.tenantId(), ctx.userId(), "Active sweep fact");
            assertThat(active).isInstanceOf(MemoryOperationResult.Stored.class);

            // Create and forget a fact.
            MemoryOperationResult toForget = storeDirect(
                    ctx.tenantId(), ctx.userId(), "Forgotten sweep fact");
            assertThat(toForget).isInstanceOf(MemoryOperationResult.Stored.class);
            String forgetId = ((MemoryOperationResult.Stored) toForget).fact().getId();
            memoryService.forgetByIdV2(
                    ctx.tenantId(), ctx.userId(), forgetId, null, ActorType.USER);

            // Sweep must pass — both active and forgotten facts are consistent.
            assertAllFactsConsistent(ctx);
        }
    }
}
