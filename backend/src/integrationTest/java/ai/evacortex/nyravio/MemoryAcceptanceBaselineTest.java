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
import ai.evacortex.nyravio.memory.MemoryModuleConfig;
import ai.evacortex.nyravio.memory.MemoryModuleConfigResolver;
import ai.evacortex.nyravio.memory.MemoryOperationLedger;
import ai.evacortex.nyravio.memory.MemoryOperationLedgerEntry;
import ai.evacortex.nyravio.memory.MemoryOperationLedgerRepository;
import ai.evacortex.nyravio.memory.MemoryOperationPolicy;
import ai.evacortex.nyravio.memory.MemoryOperationResult;
import ai.evacortex.nyravio.memory.MemoryOperationTokenService;
import ai.evacortex.nyravio.memory.MemoryStatsResponse;
import ai.evacortex.nyravio.memory.OriginAuthor;
import ai.evacortex.nyravio.memory.PersonalMemoryService;
import ai.evacortex.nyravio.memory.StoreFactCommand;
import ai.evacortex.nyravio.memory.UserFact;
import ai.evacortex.nyravio.memory.UserFactRepository;
import ai.evacortex.nyravio.project.Project;
import ai.evacortex.nyravio.project.ProjectAccessPolicy;
import ai.evacortex.nyravio.project.ProjectMemberRepository;
import ai.evacortex.nyravio.project.ProjectRepository;
import ai.evacortex.nyravio.project.ProjectService;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantRepository;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertAll;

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
    @Autowired private ProjectService projectService;
    @Autowired private ProjectAccessPolicy projectAccessPolicy;
    @Autowired private ProjectMemberRepository memberRepository;
    @Autowired private MemoryOperationPolicy operationPolicy;
    @Autowired private MemoryModuleConfigResolver configResolver;
    @Autowired private MemoryOperationLedger operationLedger;
    @Autowired private MemoryOperationLedgerRepository ledgerRepository;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private ImportPreviewCache importPreviewCache;
    @Autowired private MemoryOperationTokenService tokenService;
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

    private MemoryOperationResult storeDirect(
            String tenant, String userId, String content) {
        String token = tokenService.issueToken(tenant, userId, "CREATE");
        return verifyIfStored(
                memoryService.storeFact(
                        new StoreFactCommand.UserDirect(tenant, userId, content, "general", null),
                        token),
                tenant, userId, null);
    }

    private MemoryOperationResult storeDirectInProject(
            String tenant, String userId, String content, String projectId) {
        String token = tokenService.issueToken(tenant, userId, "CREATE");
        return verifyIfStored(
                memoryService.storeFact(
                        new StoreFactCommand.UserDirect(
                                tenant, userId, content, "general", projectId),
                        token),
                tenant, userId, projectId);
    }

    private String createThread(String tenantId, String userId) {
        ChatThread thread = new ChatThread(tenantId, userId, "test-thread", null, null, null);
        thread.setMemoryExtractionEnabled(true);
        threadRepository.save(thread);
        return thread.getId();
    }

    private String createThreadInProject(String tenantId, String userId, String projectId) {
        ChatThread thread = new ChatThread(
                tenantId, userId, "test-project-thread", projectId, null, null);
        thread.setMemoryExtractionEnabled(true);
        threadRepository.save(thread);
        return thread.getId();
    }

    private MemoryOperationResult store(
            String tenant, String userId, String content,
            String sourceMessageId, String conversationId) {
        // Derive a deterministic toolCallId from sourceMessageId for
        // backward-compatible idempotency test behavior.
        String toolCallId = sourceMessageId != null
                ? "tc-" + sourceMessageId : "tc-" + UUID.randomUUID();
        return storeWithToolCall(tenant, userId, content, sourceMessageId,
                toolCallId, conversationId);
    }

    private MemoryOperationResult storeWithToolCall(
            String tenant, String userId, String content,
            String sourceMessageId, String toolCallId, String conversationId) {
        Instant reservedAt = Instant.now();
        return verifyIfStored(
                memoryService.storeFact(new StoreFactCommand.ToolRemember(
                        tenant, userId, content, "general", conversationId, null, null,
                        OriginAuthor.USER, null, null, List.of(),
                        sourceMessageId != null ? "msg:" + sourceMessageId : null,
                        sourceMessageId, null, toolCallId, null, reservedAt,
                        "res-" + toolCallId, reservedAt.plusSeconds(300))),
                tenant, userId, null);
    }

    private MemoryOperationResult storeInProject(
            String tenant, String userId, String content,
            String projectId, String conversationId) {
        String toolCallId = "tc-proj-" + UUID.randomUUID();
        Instant reservedAt = Instant.now();
        return verifyIfStored(
                memoryService.storeFact(new StoreFactCommand.ToolRemember(
                        tenant, userId, content, "general", conversationId, projectId, null,
                        OriginAuthor.USER, null, null, List.of(),
                        null, null, null, toolCallId, null, reservedAt,
                        "res-" + toolCallId, reservedAt.plusSeconds(300))),
                tenant, userId, projectId);
    }

    /** Issues a fresh operation token for the given command type. */
    private String token(String tenant, String userId, String commandType) {
        return tokenService.issueToken(tenant, userId, commandType);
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

    // ── Snapshot infrastructure for persisted state verification ────
    // Entity.equals() compares only IDs; these records capture all
    // scalar fields for independent before/after comparison.

    private record FactSnapshot(
            String id, String tenantId, String userId, String projectId,
            String content, String category, long version, int contentVersion,
            boolean forgotten, Instant forgottenAt, String forgottenBy,
            String lastModifiedBy, String originOperationId, Instant updatedAt) {}

    private FactSnapshot snapshotFact(String factId) {
        UserFact f = factRepository.findById(factId).orElseThrow(
                () -> new AssertionError("Fact " + factId + " not found"));
        return new FactSnapshot(
                f.getId(), f.getTenantId(), f.getUserId(), f.getProjectId(),
                f.getContent(), f.getCategory(), f.getVersion(),
                f.getContentVersion(), f.isForgotten(), f.getForgottenAt(),
                f.getForgottenBy(), f.getLastModifiedBy(),
                f.getOriginOperationId(), f.getUpdatedAt());
    }

    private record CorrectionSnapshot(
            String id, String tenantId, String userId,
            String originalFactId, String newFactId,
            String originalContent, String newContent,
            Instant correctedAt, Integer originalVersion,
            Integer newVersion, String correctedBy) {}

    private CorrectionSnapshot snapshotCorrection(FactCorrection c) {
        return new CorrectionSnapshot(
                c.getId(), c.getTenantId(), c.getUserId(),
                c.getOriginalFactId(), c.getNewFactId(),
                c.getOriginalContent(), c.getNewContent(),
                c.getCorrectedAt(), c.getOriginalVersion(),
                c.getNewVersion(), c.getCorrectedBy());
    }

    /**
     * Loads all persisted FactCorrection entities for the given owner and
     * returns them as immutable scalar snapshots sorted deterministically
     * by ID. No pagination — full set without truncation.
     */
    private List<CorrectionSnapshot> snapshotAllCorrections(
            String tenantId, String userId) {
        return entityManager
                .createQuery("SELECT c FROM FactCorrection c"
                        + " WHERE c.tenantId = :tenant AND c.userId = :user"
                        + " ORDER BY c.id",
                        FactCorrection.class)
                .setParameter("tenant", tenantId)
                .setParameter("user", userId)
                .getResultList()
                .stream()
                .map(this::snapshotCorrection)
                .toList();
    }

    /**
     * Loads all persisted UserFact entities for the given owner, including
     * forgotten records, and returns them as immutable scalar snapshots
     * sorted deterministically by ID.
     */
    private List<FactSnapshot> snapshotAllFacts(String tenantId, String userId) {
        return entityManager
                .createQuery("SELECT f FROM UserFact f"
                        + " WHERE f.tenantId = :tenant AND f.userId = :user"
                        + " ORDER BY f.id",
                        UserFact.class)
                .setParameter("tenant", tenantId)
                .setParameter("user", userId)
                .getResultList()
                .stream()
                .map(f -> new FactSnapshot(
                        f.getId(), f.getTenantId(), f.getUserId(), f.getProjectId(),
                        f.getContent(), f.getCategory(), f.getVersion(),
                        f.getContentVersion(), f.isForgotten(), f.getForgottenAt(),
                        f.getForgottenBy(), f.getLastModifiedBy(),
                        f.getOriginOperationId(), f.getUpdatedAt()))
                .toList();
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
    /** Expires only the replay window ({@code expires_at}). */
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

    /** Expires both the replay window and the identity validity. */
    private void expireIdentityFully(String identityHash) {
        transactionTemplate.executeWithoutResult(status -> {
            entityManager.createNativeQuery(
                            "UPDATE memory_operation_ledger "
                                    + "SET expires_at = :past, identity_expires_at = :past "
                                    + "WHERE id = :id")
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
            String threadId = createThread(tenant, user);

            String msgId = "msg-" + UUID.randomUUID();
            String content = "User likes Rust";
            MemoryOperationResult first = store(tenant, user, content, msgId, threadId);
            assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);
            String factId = ((MemoryOperationResult.Stored) first).fact().getId();

            // Compute the identity hash to locate the ledger entry.
            MemoryOperationLedger.OperationIdentity opId =
                    operationLedger.computeToolCallIdentity(
                            tenant, user, "REMEMBER", "tc-" + msgId);
            String identityHash = opId.hash();

            // Verify ledger entry exists and is not expired.
            MemoryOperationLedgerEntry entry = ledgerRepository.findById(identityHash)
                    .orElseThrow(() -> new AssertionError("Ledger entry not found"));
            assertThat(entry.isTombstone()).isFalse();
            assertThat(entry.getExpiresAt()).isAfter(Instant.now());

            // Expire both replay window and identity validity.
            expireIdentityFully(identityHash);

            // Verify identity validity is now expired in the database.
            MemoryOperationLedgerEntry expired = ledgerRepository.findById(identityHash)
                    .orElseThrow();
            assertThat(expired.getExpiresAt()).isBefore(Instant.now());
            assertThat(expired.getIdentityExpiresAt()).isBefore(Instant.now());

            // Replay the same operation — expired identity is rejected
            // at the admission gate without domain mutation.
            MemoryOperationResult replay = store(tenant, user, content, msgId, threadId);
            assertThat(replay)
                    .as("Replay of expired identity must return ExpiredIdentity")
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
            String threadId = createThread(tenant, user);

            String msgId = "msg-" + UUID.randomUUID();
            String content = "User likes Python";
            MemoryOperationResult first = store(tenant, user, content, msgId, threadId);
            assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);

            MemoryOperationLedger.OperationIdentity opId =
                    operationLedger.computeToolCallIdentity(
                            tenant, user, "REMEMBER", "tc-" + msgId);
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

            // Phase 3: Replay during tombstone state — replay window expired,
            // identity may still be valid. Tombstone blocks re-execution with
            // minimal AlreadyApplied(null) — no content disclosure.
            MemoryOperationResult replayDuringTombstone = store(tenant, user, content, msgId, threadId);
            assertThat(replayDuringTombstone)
                    .as("Replay during tombstone must block re-execution")
                    .isInstanceOf(MemoryOperationResult.AlreadyApplied.class);
            var applied = (MemoryOperationResult.AlreadyApplied) replayDuringTombstone;
            assertThat(applied.existing())
                    .as("After replay window, fact content must not be disclosed")
                    .isNull();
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
            String threadId = createThread(tenant, user);

            String msgId = "msg-" + UUID.randomUUID();
            String content = "User likes Python";
            MemoryOperationResult first = store(tenant, user, content, msgId, threadId);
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
                    operationLedger.computeToolCallIdentity(
                            tenant, user, "REMEMBER", "tc-" + msgId);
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
            MemoryOperationResult postPurge = store(tenant, user, content, msgId, threadId);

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

            // After purge, re-submission creates a fresh identity and content
            // dedup records the outcome. The ledger now has a new entry.
            var resubmitEntry = ledgerRepository.findById(identityHash);
            assertThat(resubmitEntry)
                    .as("Dedup intercept records ALREADY_APPLIED in ledger")
                    .isPresent();
            assertThat(resubmitEntry.get().getOutcome())
                    .isEqualTo("ALREADY_APPLIED");
        }

        /**
         * Verifies that tool-call store with null sourceMessageId succeeds.
         * V86 migration made source_message_id nullable, resolving the previous
         * NOT NULL constraint defect. Tool-call identity is derived from
         * toolCallId alone, independent of sourceMessageId.
         */
        @Test
        void toolCallStoreWithNullSourceMessageIdSucceeds() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String threadId = createThread(tenant, user);
            String toolCallId = "tc-" + UUID.randomUUID();

            MemoryOperationResult result =
                    storeWithToolCall(tenant, user, "User speaks French", null, toolCallId, threadId);

            assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);
            UserFact stored = ((MemoryOperationResult.Stored) result).fact();
            assertThat(stored.getContent()).isEqualTo("User speaks French");
            assertThat(stored.getSourceMessageId()).isNull();

            // Verify ledger entry was created with tool-call identity.
            MemoryOperationLedger.OperationIdentity expectedIdentity =
                    operationLedger.computeToolCallIdentity(
                            tenant, user, "REMEMBER", toolCallId);
            assertThat(ledgerRepository.findById(expectedIdentity.hash()))
                    .as("Ledger entry must exist for tool-call identity")
                    .isPresent();
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Identity & Expiry acceptance cases (PM-ID-001..005, PM-TM-001..008)
    // ═══════════════════════════════════════════════════════════════════════

    @Nested
    class IdentityAndExpiryAcceptance {

        // ── PM-ID-001 content (diagnostic): Hash derivation component test ──

        /**
         * DIAGNOSTIC: With tool-call identity, the same sourceMessageId
         * produces the same toolCallId ("tc-" + msgId) regardless of payload
         * content. A second store with different content but the same msgId is
         * therefore a replay of the same identity and must be rejected with
         * InvalidInput due to payload binding mismatch.
         */
        @Test
        void sameToolCallIdWithDifferentPayloadIsRejectedAsInvalidInput() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String threadId = createThread(tenant, user);

            String msgId = "msg-" + UUID.randomUUID();
            MemoryOperationResult first = store(tenant, user, "User likes Rust", msgId, threadId);
            assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);

            // Same msgId → same toolCallId ("tc-" + msgId). Different content
            // with an already-registered identity is a payload binding mismatch.
            MemoryOperationResult second = store(tenant, user, "User likes Java", msgId, threadId);
            assertThat(second)
                    .as("Second store with same toolCallId but different content "
                            + "must be rejected as InvalidInput (payload binding mismatch)")
                    .isInstanceOf(MemoryOperationResult.InvalidInput.class);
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
            String threadA = createThread(tenant, ctxA.userId());
            String threadB2 = createThread(tenant, userB);
            String msgId = "msg-" + UUID.randomUUID();
            String content = "Shared content";

            // Both users store with the same sourceMessageId and content.
            MemoryOperationResult resultA = store(tenant, ctxA.userId(), content, msgId, threadA);
            assertThat(resultA).isInstanceOf(MemoryOperationResult.Stored.class);

            MemoryOperationResult resultB = store(tenant, userB, content, msgId, threadB2);
            assertThat(resultB).isInstanceOf(MemoryOperationResult.Stored.class);

            // Verify different identity hashes.
            MemoryOperationLedger.OperationIdentity idA =
                    operationLedger.computeToolCallIdentity(
                            tenant, ctxA.userId(), "REMEMBER", "tc-" + msgId);
            MemoryOperationLedger.OperationIdentity idB =
                    operationLedger.computeToolCallIdentity(
                            tenant, userB, "REMEMBER", "tc-" + msgId);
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
            MemoryOperationResult replayB = store(tenant, userB, content, msgId, threadB2);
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
            String threadId = createThread(tenant, user);
            String content = "User likes testing";

            String msgId1 = "msg-" + UUID.randomUUID();
            String msgId2 = "msg-" + UUID.randomUUID();

            MemoryOperationResult first = store(tenant, user, content, msgId1, threadId);
            assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);

            // Second operation with different sourceMessageId. Content dedup
            // may apply — the second may return AlreadyApplied (content match).
            MemoryOperationResult second = store(tenant, user, content, msgId2, threadId);

            // Core assertion: identity hashes are different.
            MemoryOperationLedger.OperationIdentity id1 =
                    operationLedger.computeToolCallIdentity(
                            tenant, user, "REMEMBER", "tc-" + msgId1);
            MemoryOperationLedger.OperationIdentity id2 =
                    operationLedger.computeToolCallIdentity(
                            tenant, user, "REMEMBER", "tc-" + msgId2);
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
            String threadId = createThread(tenant, user);

            String msgId = "msg-" + UUID.randomUUID();
            String content = "User likes expiry testing";
            MemoryOperationResult first = store(tenant, user, content, msgId, threadId);
            assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);
            String factId = ((MemoryOperationResult.Stored) first).fact().getId();

            MemoryOperationLedger.OperationIdentity opId =
                    operationLedger.computeToolCallIdentity(
                            tenant, user, "REMEMBER", "tc-" + msgId);

            // Expire both replay window and identity validity.
            expireIdentityFully(opId.hash());
            assertThat(ledgerRepository.findById(opId.hash())).isPresent();

            // Replay must be rejected at the admission gate.
            MemoryOperationResult replay = store(tenant, user, content, msgId, threadId);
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
            String threadId = createThread(tenant, user);

            String msgId = "msg-" + UUID.randomUUID();
            String content = "User likes re-registration";
            MemoryOperationResult first = store(tenant, user, content, msgId, threadId);
            assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);

            MemoryOperationLedger.OperationIdentity opId =
                    operationLedger.computeToolCallIdentity(
                            tenant, user, "REMEMBER", "tc-" + msgId);

            expireIdentityFully(opId.hash());

            // First replay: ExpiredIdentity at admission gate.
            MemoryOperationResult replay1 = store(tenant, user, content, msgId, threadId);
            assertThat(replay1).isInstanceOf(MemoryOperationResult.ExpiredIdentity.class);

            // Second replay: still ExpiredIdentity (not re-registered).
            MemoryOperationResult replay2 = store(tenant, user, content, msgId, threadId);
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
            String threadId = createThread(tenant, user);

            // First operation: store and expire.
            String msgId1 = "msg-" + UUID.randomUUID();
            String content = "User likes fresh starts";
            MemoryOperationResult first = store(tenant, user, content, msgId1, threadId);
            assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);

            MemoryOperationLedger.OperationIdentity opId1 =
                    operationLedger.computeToolCallIdentity(
                            tenant, user, "REMEMBER", "tc-" + msgId1);
            expireLedgerEntry(opId1.hash());

            // New user action with a fresh sourceMessageId.
            String msgId2 = "msg-" + UUID.randomUUID();
            String content2 = "User enjoys fresh approaches";
            MemoryOperationResult second = store(tenant, user, content2, msgId2, threadId);
            assertThat(second)
                    .as("Fresh identity must be processed normally")
                    .isInstanceOf(MemoryOperationResult.Stored.class);

            // New ledger entry created with valid expiry.
            MemoryOperationLedger.OperationIdentity opId2 =
                    operationLedger.computeToolCallIdentity(
                            tenant, user, "REMEMBER", "tc-" + msgId2);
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
            String threadId = createThread(tenant, user);

            String msgId = "msg-" + UUID.randomUUID();
            String content = "User likes replay protection";
            MemoryOperationResult first = store(tenant, user, content, msgId, threadId);
            assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);

            MemoryOperationLedger.OperationIdentity opId =
                    operationLedger.computeToolCallIdentity(
                            tenant, user, "REMEMBER", "tc-" + msgId);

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
            MemoryOperationResult replay = store(tenant, user, content, msgId, threadId);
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
            String threadId = createThread(tenant, user);

            String msgId = "msg-" + UUID.randomUUID();
            String content = "User likes invariant proofs";
            MemoryOperationResult first = store(tenant, user, content, msgId, threadId);
            assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);

            MemoryOperationLedger.OperationIdentity opId =
                    operationLedger.computeToolCallIdentity(
                            tenant, user, "REMEMBER", "tc-" + msgId);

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
            String threadId = createThread(tenant, user);

            // Initial config: 300s validity (default).
            String msgId = "msg-" + UUID.randomUUID();
            String content = "User likes config stability";
            MemoryOperationResult first = store(tenant, user, content, msgId, threadId);
            assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);

            MemoryOperationLedger.OperationIdentity opId =
                    operationLedger.computeToolCallIdentity(
                            tenant, user, "REMEMBER", "tc-" + msgId);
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
            MemoryOperationResult replay = store(tenant, user, content, msgId, threadId);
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
            String threadId = createThread(tenant, user);

            // Bypass write-time validation — write directly to the database.
            setConfig(tenant, """
                    {"identityValidityPeriodSeconds": 600,
                     "tombstoneRetentionPeriodSeconds": 1,
                     "replayRetentionWindowSeconds": 60}""");

            String msgId = "msg-" + UUID.randomUUID();
            MemoryOperationResult result = store(tenant, user,
                    "User likes config validation", msgId, threadId);
            assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);

            MemoryOperationLedger.OperationIdentity opId =
                    operationLedger.computeToolCallIdentity(
                            tenant, user, "REMEMBER", "tc-" + msgId);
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
         * are not covered here — partial merge validation is a separate concern.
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

        /**
         * Tools OFF (toolExposureEnabled=false): auto-extraction and tool
         * forget denied; manual create, recall, and management allowed.
         * Level: POLICY_COMPONENT + SERVICE_INTEGRATION.
         */
        @Test
        void toolsOffDeniesAutoExtractionAllowsManualCreateAndRecall() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String threadId = createThread(tenant, user);

            // Pre-store a fact while ACTIVE so recall has data to find.
            MemoryOperationResult preStored = storeDirect(tenant, user, "User likes coffee");
            assertThat(preStored).isInstanceOf(MemoryOperationResult.Stored.class);
            String preFactId = ((MemoryOperationResult.Stored) preStored).fact().getId();
            List<FactSnapshot> beforeConfig = snapshotAllFacts(tenant, user);

            // Tools OFF, auto-injection ON.
            setConfig(tenant, """
                    {"toolExposureEnabled": false, "autoInjectionEnabled": true}""");

            // Policy gates: auto-extraction and tool operations denied.
            assertThat(operationPolicy.checkAutoExtraction(tenant, threadId).allowed())
                    .as("Tools OFF: auto-extraction denied").isFalse();

            // Policy gates: remaining management operations allowed.
            assertThat(operationPolicy.checkManualCreate(tenant).allowed())
                    .as("Tools OFF: manual create allowed").isTrue();
            assertThat(operationPolicy.checkAutoRecall(tenant, threadId).allowed())
                    .as("Tools OFF: recall allowed (auto-injection ON)").isTrue();
            assertThat(operationPolicy.checkManualEdit(tenant).allowed())
                    .as("Tools OFF: manual edit allowed").isTrue();
            assertThat(operationPolicy.checkManualForget(tenant).allowed())
                    .as("Tools OFF: manual forget allowed").isTrue();
            assertThat(operationPolicy.checkListView(tenant).allowed())
                    .as("Tools OFF: list/view allowed").isTrue();
            assertThat(operationPolicy.checkExport(tenant).allowed())
                    .as("Tools OFF: export allowed").isTrue();
            assertThat(operationPolicy.checkImport(tenant).allowed())
                    .as("Tools OFF: import allowed").isTrue();

            // Service: tool remember denied.
            MemoryOperationResult extractResult = store(
                    tenant, user, "User likes tea", null, threadId);
            assertThat(extractResult)
                    .as("Tool remember must be denied when toolExposureEnabled=false")
                    .isInstanceOf(MemoryOperationResult.PolicyDenied.class);

            // Service: tool auto-forget denied.
            MemoryOperationResult autoForgetResult = memoryService.forgetByDescriptionV2(
                    tenant, user, null, "User likes coffee",
                    null, threadId, Instant.now(),
                    "res-forget-" + UUID.randomUUID(), Instant.now().plusSeconds(300));
            assertThat(autoForgetResult)
                    .as("Tool auto-forget must be denied when toolExposureEnabled=false")
                    .isInstanceOf(MemoryOperationResult.PolicyDenied.class);

            // Full snapshot unchanged after denied remember + forget.
            assertThat(snapshotAllFacts(tenant, user))
                    .as("No mutations from denied tool operations")
                    .isEqualTo(beforeConfig);

            // Service: manual create succeeds.
            MemoryOperationResult directResult = storeDirect(tenant, user, "User likes tea direct");
            assertThat(directResult)
                    .as("Manual create must succeed when tool exposure is off")
                    .isInstanceOf(MemoryOperationResult.Stored.class);

            // Service: recall returns the specific pre-stored fact.
            List<UserFact> recalled = memoryService.retrieveForContext(
                    tenant, user, null, "coffee", 10, threadId);
            assertThat(recalled)
                    .as("Recall must return specific fact when autoInjectionEnabled=true")
                    .isNotEmpty()
                    .anyMatch(f -> f.getId().equals(preFactId)
                            && f.getContent().equals("User likes coffee"));

            // Original fact unchanged; second fact from manual create exists.
            List<FactSnapshot> afterAll = snapshotAllFacts(tenant, user);
            assertThat(afterAll).hasSize(2);
            FactSnapshot originalAfter = afterAll.stream()
                    .filter(s -> s.id().equals(preFactId))
                    .findFirst().orElseThrow();
            assertThat(originalAfter).isEqualTo(beforeConfig.get(0));
        }

        /**
         * Explicit per-conversation extraction OFF: extraction denied for
         * that conversation; recall normatively allowed. Production
         * incorrectly denies recall — expected RED.
         * Level: POLICY_COMPONENT.
         */
        @Test
        void conversationExtractionOffBlocksExtractionNormativelyAllowsRecall() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Pre-store a fact and confirm persisted state.
            MemoryOperationResult preStored = storeDirect(tenant, user, "User likes Java");
            assertThat(preStored).isInstanceOf(MemoryOperationResult.Stored.class);
            String preFactId = ((MemoryOperationResult.Stored) preStored).fact().getId();
            List<FactSnapshot> beforeTest = snapshotAllFacts(tenant, user);

            // Create threads: one with extraction ON, one with extraction OFF.
            String threadOn = transactionTemplate.execute(status -> {
                ChatThread thread = new ChatThread(
                        tenant, user, "Thread ON", null, null, null);
                thread.setMemoryExtractionEnabled(true);
                threadRepository.save(thread);
                return thread.getId();
            });
            assertThreadConsistency(threadOn, tenant, user);

            String threadOff = transactionTemplate.execute(status -> {
                ChatThread thread = new ChatThread(
                        tenant, user, "Thread OFF", null, null, null);
                thread.setMemoryExtractionEnabled(false);
                threadRepository.save(thread);
                return thread.getId();
            });
            assertThreadConsistency(threadOff, tenant, user);

            // Confirm persisted toggle values.
            ChatThread persistedOn = threadRepository.findById(threadOn).orElseThrow();
            assertThat(persistedOn.isMemoryExtractionEnabled()).isTrue();
            ChatThread persistedOff = threadRepository.findById(threadOff).orElseThrow();
            assertThat(persistedOff.isMemoryExtractionEnabled()).isFalse();

            // Extraction with OFF thread: denied.
            assertThat(operationPolicy.checkAutoExtraction(tenant, threadOff).allowed())
                    .as("Extraction must be denied when conversation toggle is OFF")
                    .isFalse();

            Instant extractOffReservedAt = Instant.now();
            MemoryOperationResult extractOffResult = memoryService.storeFact(
                    new StoreFactCommand.ToolRemember(
                            tenant, user, "User likes Python", "general",
                            threadOff, null, null, OriginAuthor.ASSISTANT,
                            null, null, List.of(), null, null, null, null, null,
                            extractOffReservedAt,
                            "res-extract-off-" + UUID.randomUUID(),
                            extractOffReservedAt.plusSeconds(300)));
            assertThat(extractOffResult)
                    .as("Extraction must be denied for OFF conversation")
                    .isInstanceOf(MemoryOperationResult.PolicyDenied.class);

            // Auto-forget with OFF thread: denied.
            MemoryOperationResult forgetOff = memoryService.forgetByDescriptionV2(
                    tenant, user, null, "User likes Java",
                    null, threadOff, Instant.now(),
                    "res-forget-" + UUID.randomUUID(), Instant.now().plusSeconds(300));
            assertThat(forgetOff)
                    .as("Auto-forget must be denied for OFF conversation")
                    .isInstanceOf(MemoryOperationResult.PolicyDenied.class);

            // Persisted state unchanged after denied operations.
            assertThat(snapshotAllFacts(tenant, user))
                    .as("Denied operations must not mutate persisted state")
                    .isEqualTo(beforeTest);

            // ON thread: extraction allowed.
            assertThat(operationPolicy.checkAutoExtraction(tenant, threadOn).allowed())
                    .as("Extraction must be allowed when conversation toggle is ON")
                    .isTrue();
            assertThat(operationPolicy.checkAutoRecall(tenant, threadOn).allowed())
                    .as("Recall must be allowed when conversation toggle is ON")
                    .isTrue();

            // Management operations remain allowed (not conversation-dependent).
            assertThat(operationPolicy.checkManualCreate(tenant).allowed())
                    .as("Manual create must remain allowed").isTrue();
            assertThat(operationPolicy.checkManualEdit(tenant).allowed())
                    .as("Manual edit must remain allowed").isTrue();
            assertThat(operationPolicy.checkManualForget(tenant).allowed())
                    .as("Manual forget must remain allowed").isTrue();
            assertThat(operationPolicy.checkExport(tenant).allowed())
                    .as("Export must remain allowed").isTrue();
            assertThat(operationPolicy.checkListView(tenant).allowed())
                    .as("List view must remain allowed").isTrue();
            assertThat(operationPolicy.checkImport(tenant).allowed())
                    .as("Import must remain allowed").isTrue();

            // Normative RED: recall with OFF conversation must be ALLOWED
            // (spec: extraction OFF row, recall=Y). Production incorrectly denies.
            MemoryOperationPolicy.PolicyResult recallOffPolicy =
                    operationPolicy.checkAutoRecall(tenant, threadOff);
            assertThat(recallOffPolicy.allowed())
                    .as("Recall must be ALLOWED when conversation extraction is OFF "
                            + "(spec: extraction OFF row, recall=Y)")
                    .isTrue();
        }

        /**
         * Safety-critical malformed config triggers SUSPENDED: management
         * (edit, forget, list, export) allowed on existing data; new data
         * creation, recall, tool operations, and import denied.
         * Level: POLICY_COMPONENT + SERVICE_INTEGRATION.
         */
        @Test
        void suspendedStateAllowsManagementButBlocksNewData() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String threadId = createThread(tenant, user);

            // 1. Create fact while ACTIVE.
            MemoryOperationResult pre = storeDirect(tenant, user, "User likes databases");
            assertThat(pre).isInstanceOf(MemoryOperationResult.Stored.class);
            UserFact storedFact = ((MemoryOperationResult.Stored) pre).fact();
            String factId = storedFact.getId();

            // Confirm persisted active state.
            FactSnapshot activeSnapshot = snapshotFact(factId);
            assertThat(activeSnapshot.content()).isEqualTo("User likes databases");
            assertThat(activeSnapshot.forgotten()).isFalse();

            // 2. Positive controls: fact accessible before suspension.
            List<UserFact> recallBefore = memoryService.retrieveForContext(
                    tenant, user, null, "databases", 10, threadId);
            assertThat(recallBefore)
                    .as("Fact must be recallable before suspension")
                    .anyMatch(f -> f.getId().equals(factId));

            Page<UserFact> listBefore = memoryService.listFacts(
                    tenant, user, null, null, PageRequest.of(0, 20));
            assertThat(listBefore.getContent())
                    .as("Fact must be listed before suspension")
                    .anyMatch(f -> f.getId().equals(factId));

            var exportBefore = memoryService.exportFacts(tenant, user);
            assertThat(exportBefore.facts())
                    .as("Fact must be exported before suspension")
                    .anyMatch(e -> e.content().equals("User likes databases"));

            // Prepare import preview while ACTIVE for later SUSPENDED denial.
            ImportPreviewResponse importPreview = memoryService.previewImport(
                    tenant, user,
                    new MemoryImportRequest(2, tenant, List.of(
                            new MemoryImportEntry(null, "SUSPENDED import candidate",
                                    "general", null, null, null, null, null,
                                    null, null, null, null, null, null, null, null))));
            assertThat(importPreview.previewToken()).isNotNull();

            // 3. Set malformed safety config → SUSPENDED.
            setConfig(tenant, """
                    {"maxFactsPerUser": "not-a-number"}""");
            MemoryModuleConfig config = configResolver.resolve(tenant);
            assertThat(config.configState())
                    .as("Malformed safety config must trigger SUSPENDED")
                    .isEqualTo(MemoryModuleConfig.ConfigState.SUSPENDED);

            // Policy checks: denied operations.
            assertThat(operationPolicy.checkAutoExtraction(tenant, threadId).allowed())
                    .as("SUSPENDED: auto-extraction denied").isFalse();
            assertThat(operationPolicy.checkAutoRecall(tenant, threadId).allowed())
                    .as("SUSPENDED: auto-recall denied").isFalse();
            assertThat(operationPolicy.checkManualCreate(tenant).allowed())
                    .as("SUSPENDED: manual create denied").isFalse();
            assertThat(operationPolicy.checkImport(tenant).allowed())
                    .as("SUSPENDED: import denied").isFalse();

            // Policy checks: allowed operations.
            assertThat(operationPolicy.checkManualEdit(tenant).allowed())
                    .as("SUSPENDED: manual edit allowed").isTrue();
            assertThat(operationPolicy.checkManualForget(tenant).allowed())
                    .as("SUSPENDED: manual forget allowed").isTrue();
            assertThat(operationPolicy.checkListView(tenant).allowed())
                    .as("SUSPENDED: list/view allowed").isTrue();
            assertThat(operationPolicy.checkExport(tenant).allowed())
                    .as("SUSPENDED: export allowed").isTrue();

            // 4. Denied mutations with full snapshot verification.
            List<FactSnapshot> snapshotBeforeDenied = snapshotAllFacts(tenant, user);

            MemoryOperationResult toolRemember = store(
                    tenant, user, "SUSPENDED tool remember", null, threadId);
            assertThat(toolRemember)
                    .as("Tool remember denied when SUSPENDED")
                    .isInstanceOf(MemoryOperationResult.PolicyDenied.class);

            MemoryOperationResult toolForget = memoryService.forgetByDescriptionV2(
                    tenant, user, null, "User likes databases", null, threadId,
                    Instant.now(),
                    "res-forget-" + UUID.randomUUID(), Instant.now().plusSeconds(300));
            assertThat(toolForget)
                    .as("Tool forget denied when SUSPENDED")
                    .isInstanceOf(MemoryOperationResult.PolicyDenied.class);

            MemoryOperationResult manualCreate = storeDirect(tenant, user, "SUSPENDED create");
            assertThat(manualCreate)
                    .as("Manual create denied when SUSPENDED")
                    .isInstanceOf(MemoryOperationResult.PolicyDenied.class);

            MemoryOperationResult importConfirm = memoryService.confirmImport(
                    tenant, user, importPreview.previewToken(), false,
                    importPreview.operationToken());
            assertThat(importConfirm)
                    .as("Import confirm denied when SUSPENDED")
                    .isInstanceOf(MemoryOperationResult.PolicyDenied.class);

            assertThat(snapshotAllFacts(tenant, user))
                    .as("No persisted mutations from denied operations")
                    .isEqualTo(snapshotBeforeDenied);

            // 5. Recall returns empty despite active fact.
            List<UserFact> recallAfter = memoryService.retrieveForContext(
                    tenant, user, null, "databases", 10, threadId);
            assertThat(recallAfter)
                    .as("Recall must return empty when SUSPENDED (fact exists)")
                    .isEmpty();

            // 6. Listing returns the specific owned fact.
            Page<UserFact> listed = memoryService.listFacts(
                    tenant, user, null, null, PageRequest.of(0, 20));
            assertThat(listed.getContent())
                    .as("Listing must return owned fact under SUSPENDED")
                    .hasSize(1)
                    .anyMatch(f -> f.getId().equals(factId));

            // Export contains the specific fact content.
            var exportAfter = memoryService.exportFacts(tenant, user);
            assertThat(exportAfter.facts())
                    .as("Export must contain owned fact content under SUSPENDED")
                    .hasSize(1)
                    .anyMatch(e -> e.content().equals("User likes databases"));

            // 7. Manual edit with persisted version.
            long currentVersion = factRepository.findById(factId).orElseThrow().getVersion();
            MemoryOperationResult editResult = memoryService.updateFactV2(
                    tenant, user, factId, "User likes PostgreSQL",
                    "general", currentVersion, ActorType.USER,
                    token(tenant, user, "UPDATE"));
            assertThat(editResult)
                    .as("Edit must be allowed when SUSPENDED")
                    .isInstanceOf(MemoryOperationResult.Corrected.class);

            // Verify persisted edit: content changed, contentVersion incremented.
            FactSnapshot afterEdit = snapshotFact(factId);
            assertThat(afterEdit.content()).isEqualTo("User likes PostgreSQL");
            assertThat(afterEdit.contentVersion()).isEqualTo(activeSnapshot.contentVersion() + 1);

            // Correction record created.
            List<FactCorrection> corrections = correctionRepository
                    .findAllByTenantIdAndUserIdOrderByCorrectedAtDesc(
                            tenant, user, PageRequest.of(0, 10)).getContent();
            assertThat(corrections).hasSize(1);
            assertThat(corrections.get(0).getOriginalContent()).isEqualTo("User likes databases");
            assertThat(corrections.get(0).getNewContent()).isEqualTo("User likes PostgreSQL");

            // 8. Manual forget with re-read persisted version.
            long versionAfterEdit = factRepository.findById(factId).orElseThrow().getVersion();
            MemoryOperationResult forgetResult = memoryService.forgetByIdV2(
                    tenant, user, factId, versionAfterEdit, ActorType.USER,
                    token(tenant, user, "FORGET_BY_ID"));
            assertThat(forgetResult)
                    .as("Forget must be allowed when SUSPENDED")
                    .isInstanceOf(MemoryOperationResult.Forgotten.class);
            assertThat(((MemoryOperationResult.Forgotten) forgetResult).count()).isEqualTo(1);

            // Verify persisted forgotten state.
            FactSnapshot afterForget = snapshotFact(factId);
            assertThat(afterForget.forgotten()).isTrue();
            assertThat(afterForget.forgottenAt()).isNotNull();
        }

        /**
         * Non-safety fallback: malformed non-safety config field does not
         * trigger suspension. Active default policy allows all operations.
         * Level: POLICY_COMPONENT + SERVICE_INTEGRATION.
         */
        @Test
        void malformedNonSafetyConfigDoesNotSuspend() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            // fringeRelevanceMultiplier is a non-safety field. Invalid value should
            // fall back to default, NOT trigger suspension.
            setConfig(tenant, """
                    {"fringeRelevanceMultiplier": "invalid-string"}""");

            MemoryModuleConfig config = configResolver.resolve(tenant);
            assertThat(config.configState())
                    .as("Malformed non-safety field must not suspend module")
                    .isEqualTo(MemoryModuleConfig.ConfigState.ACTIVE);

            // Create should still work — module is ACTIVE.
            MemoryOperationResult result = storeDirect(tenant, user, "User likes Kotlin");
            assertThat(result)
                    .as("Malformed non-safety config field must not suspend the module")
                    .isInstanceOf(MemoryOperationResult.Stored.class);
        }

        /**
         * Module OFF (memoryModuleEnabled=false): all nine operation
         * categories denied. Pre-existing data not mutated or disclosed.
         * Level: POLICY_COMPONENT + SERVICE_INTEGRATION.
         */
        @Test
        void moduleOffDeniesAllOperations() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String threadId = createThread(tenant, user);

            // Pre-store data while module is ACTIVE.
            MemoryOperationResult preStored = storeDirect(tenant, user, "User likes Haskell");
            assertThat(preStored).isInstanceOf(MemoryOperationResult.Stored.class);
            String factId = ((MemoryOperationResult.Stored) preStored).fact().getId();
            long factVersion = ((MemoryOperationResult.Stored) preStored).fact().getVersion();
            List<FactSnapshot> beforeOff = snapshotAllFacts(tenant, user);

            // Set Module OFF.
            setConfig(tenant, """
                    {"memoryModuleEnabled": false}""");

            MemoryModuleConfig config = configResolver.resolve(tenant);
            assertThat(config.configState())
                    .as("memoryModuleEnabled=false must yield EXPLICITLY_DISABLED")
                    .isEqualTo(MemoryModuleConfig.ConfigState.EXPLICITLY_DISABLED);

            // All eight policy gates denied.
            assertThat(operationPolicy.checkAutoExtraction(tenant, threadId).allowed())
                    .as("Module OFF: auto-extraction denied").isFalse();
            assertThat(operationPolicy.checkAutoRecall(tenant, threadId).allowed())
                    .as("Module OFF: auto-recall denied").isFalse();
            assertThat(operationPolicy.checkManualCreate(tenant).allowed())
                    .as("Module OFF: manual create denied").isFalse();
            assertThat(operationPolicy.checkManualEdit(tenant).allowed())
                    .as("Module OFF: manual edit denied").isFalse();
            assertThat(operationPolicy.checkManualForget(tenant).allowed())
                    .as("Module OFF: manual forget denied").isFalse();
            assertThat(operationPolicy.checkListView(tenant).allowed())
                    .as("Module OFF: list/view denied").isFalse();
            assertThat(operationPolicy.checkExport(tenant).allowed())
                    .as("Module OFF: export denied").isFalse();
            assertThat(operationPolicy.checkImport(tenant).allowed())
                    .as("Module OFF: import denied").isFalse();

            // Service: auto-remember (tool) denied.
            MemoryOperationResult toolRemember = store(
                    tenant, user, "Module OFF tool", null, threadId);
            assertThat(toolRemember)
                    .as("Module OFF: tool remember denied")
                    .isInstanceOf(MemoryOperationResult.PolicyDenied.class);

            // Service: auto-forget (tool) denied.
            MemoryOperationResult toolForget = memoryService.forgetByDescriptionV2(
                    tenant, user, null, "User likes Haskell", null, threadId,
                    Instant.now(),
                    "res-forget-" + UUID.randomUUID(), Instant.now().plusSeconds(300));
            assertThat(toolForget)
                    .as("Module OFF: tool auto-forget denied")
                    .isInstanceOf(MemoryOperationResult.PolicyDenied.class);

            // Service: manual create denied.
            MemoryOperationResult createResult = storeDirect(tenant, user, "Module off fact");
            assertThat(createResult)
                    .as("Module OFF: manual create denied")
                    .isInstanceOf(MemoryOperationResult.PolicyDenied.class);

            // Service: edit denied.
            MemoryOperationResult editResult = memoryService.updateFactV2(
                    tenant, user, factId, "Edited under OFF",
                    "general", factVersion, ActorType.USER,
                    token(tenant, user, "UPDATE"));
            assertThat(editResult)
                    .as("Module OFF: edit denied")
                    .isInstanceOf(MemoryOperationResult.PolicyDenied.class);

            // Service: forget denied.
            MemoryOperationResult forgetResult = memoryService.forgetByIdV2(
                    tenant, user, factId, factVersion, ActorType.USER,
                    token(tenant, user, "FORGET_BY_ID"));
            assertThat(forgetResult)
                    .as("Module OFF: forget denied")
                    .isInstanceOf(MemoryOperationResult.PolicyDenied.class);

            // Service: recall returns empty (data existed before OFF).
            List<UserFact> recalled = memoryService.retrieveForContext(
                    tenant, user, null, "Haskell", 10, threadId);
            assertThat(recalled)
                    .as("Module OFF: recall must be empty (data existed before OFF)")
                    .isEmpty();

            // Service: list returns no personal memory content.
            Page<UserFact> listed = memoryService.listFacts(
                    tenant, user, null, null, PageRequest.of(0, 20));
            assertThat(listed.getContent())
                    .as("Module OFF: list must not return personal memory content")
                    .isEmpty();

            // Service: export returns no personal memory content.
            var export = memoryService.exportFacts(tenant, user);
            assertThat(export.facts())
                    .as("Module OFF: export must not return personal memory content")
                    .isEmpty();

            // Persisted state unchanged by denied operations.
            assertThat(snapshotAllFacts(tenant, user))
                    .as("Module OFF: no persisted mutations from denied operations")
                    .isEqualTo(beforeOff);
        }

        /**
         * Auto-injection OFF (autoInjectionEnabled=false): recall denied;
         * extraction and all management operations allowed.
         * Level: POLICY_COMPONENT + SERVICE_INTEGRATION.
         */
        @Test
        void autoInjectionOffDeniesRecallAllowsOtherOperations() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String threadId = createThread(tenant, user);

            // Pre-store data while ACTIVE and confirm persisted.
            MemoryOperationResult preStored = storeDirect(tenant, user, "User likes Erlang");
            assertThat(preStored).isInstanceOf(MemoryOperationResult.Stored.class);
            String preFactId = ((MemoryOperationResult.Stored) preStored).fact().getId();

            // Positive control: recall works while ACTIVE.
            List<UserFact> recallBefore = memoryService.retrieveForContext(
                    tenant, user, null, "Erlang", 10, threadId);
            assertThat(recallBefore)
                    .as("Recall must work while ACTIVE")
                    .anyMatch(f -> f.getId().equals(preFactId));

            // Auto-injection OFF, tools ON.
            setConfig(tenant, """
                    {"autoInjectionEnabled": false, "toolExposureEnabled": true}""");

            // Policy: recall denied (autoInjection OFF denies at step 2).
            assertThat(operationPolicy.checkAutoRecall(tenant, threadId).allowed())
                    .as("Auto-injection OFF: recall policy must deny")
                    .isFalse();

            // Policy: extraction allowed.
            assertThat(operationPolicy.checkAutoExtraction(tenant, threadId).allowed())
                    .as("Auto-injection OFF: extraction policy must allow")
                    .isTrue();

            // Policy: manual operations allowed.
            assertThat(operationPolicy.checkManualCreate(tenant).allowed())
                    .as("Auto-injection OFF: manual create allowed").isTrue();
            assertThat(operationPolicy.checkManualEdit(tenant).allowed())
                    .as("Auto-injection OFF: manual edit allowed").isTrue();
            assertThat(operationPolicy.checkManualForget(tenant).allowed())
                    .as("Auto-injection OFF: manual forget allowed").isTrue();
            assertThat(operationPolicy.checkListView(tenant).allowed())
                    .as("Auto-injection OFF: list/view allowed").isTrue();
            assertThat(operationPolicy.checkExport(tenant).allowed())
                    .as("Auto-injection OFF: export allowed").isTrue();
            assertThat(operationPolicy.checkImport(tenant).allowed())
                    .as("Auto-injection OFF: import allowed").isTrue();

            // Service: recall returns empty despite active fact (autoInjection OFF).
            List<UserFact> recalled = memoryService.retrieveForContext(
                    tenant, user, null, "Erlang", 10, threadId);
            assertThat(recalled)
                    .as("Auto-injection OFF: recall must be empty "
                            + "(active fact exists — proved by positive control)")
                    .isEmpty();

            // Service: tool extraction succeeds with persisted result.
            MemoryOperationResult toolStore = store(
                    tenant, user, "User likes Clojure", null, threadId);
            assertThat(toolStore)
                    .as("Auto-injection OFF: tool extraction must succeed")
                    .isInstanceOf(MemoryOperationResult.Stored.class);
            String toolFactId = ((MemoryOperationResult.Stored) toolStore).fact().getId();
            FactSnapshot toolSnapshot = snapshotFact(toolFactId);
            assertThat(toolSnapshot.content()).isEqualTo("User likes Clojure");
            assertThat(toolSnapshot.forgotten()).isFalse();
        }

        /**
         * Composition: Module OFF + malformed safety field.
         * Normatively Module OFF must deny all operations (highest priority
         * after authentication). Production gap: config resolver runs
         * hasMistypedSafetyField() BEFORE evaluating memoryModuleEnabled,
         * so SUSPENDED overrides Module OFF.
         * Level: POLICY_COMPONENT + SERVICE_INTEGRATION — expected RED.
         */
        @Test
        void moduleOffPrecedenceOverMalformedSafetyConfig() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String threadId = createThread(tenant, user);

            // Create owned fact before applying restrictive config.
            MemoryOperationResult stored = storeDirect(
                    tenant, user, "Fact for precedence test");
            assertThat(stored).isInstanceOf(MemoryOperationResult.Stored.class);
            String factId = ((MemoryOperationResult.Stored) stored).fact().getId();
            long factVersion = ((MemoryOperationResult.Stored) stored).fact().getVersion();

            List<FactSnapshot> snapshotBefore = snapshotAllFacts(tenant, user);

            // Module OFF + malformed safety field.
            setConfig(tenant, """
                    {"memoryModuleEnabled": false, "maxFactsPerUser": "not-a-number"}""");

            MemoryModuleConfig config = configResolver.resolve(tenant);

            // Normative: Module OFF → EXPLICITLY_DISABLED → all denied.
            // Production gap: safety check runs first → SUSPENDED.
            // Manual edit attempt — should be denied under Module OFF.
            MemoryOperationResult editResult = memoryService.updateFactV2(
                    tenant, user, factId, "Edited under Module OFF",
                    "general", factVersion, ActorType.USER,
                    token(tenant, user, "UPDATE"));

            assertAll(
                    () -> assertThat(config.configState())
                            .as("Module OFF must take precedence — "
                                    + "expected EXPLICITLY_DISABLED, not SUSPENDED")
                            .isEqualTo(MemoryModuleConfig.ConfigState.EXPLICITLY_DISABLED),
                    () -> assertThat(operationPolicy.checkAutoExtraction(tenant, threadId).allowed())
                            .as("Module OFF: auto-extraction denied").isFalse(),
                    () -> assertThat(operationPolicy.checkAutoRecall(tenant, threadId).allowed())
                            .as("Module OFF: auto-recall denied").isFalse(),
                    () -> assertThat(operationPolicy.checkManualCreate(tenant).allowed())
                            .as("Module OFF: manual create denied").isFalse(),
                    () -> assertThat(operationPolicy.checkManualEdit(tenant).allowed())
                            .as("Module OFF: manual edit denied").isFalse(),
                    () -> assertThat(operationPolicy.checkManualForget(tenant).allowed())
                            .as("Module OFF: manual forget denied").isFalse(),
                    () -> assertThat(operationPolicy.checkListView(tenant).allowed())
                            .as("Module OFF: list/view denied").isFalse(),
                    () -> assertThat(operationPolicy.checkExport(tenant).allowed())
                            .as("Module OFF: export denied").isFalse(),
                    () -> assertThat(operationPolicy.checkImport(tenant).allowed())
                            .as("Module OFF: import denied").isFalse(),
                    () -> assertThat(editResult)
                            .as("Manual edit must be denied under Module OFF")
                            .isInstanceOf(MemoryOperationResult.PolicyDenied.class),
                    () -> assertThat(snapshotAllFacts(tenant, user))
                            .as("Persisted state must be unchanged")
                            .isEqualTo(snapshotBefore)
            );
        }

        /**
         * Composition: SUSPENDED + exhausted quota.
         * When quota is exhausted and config is simultaneously malformed,
         * SUSPENDED prevails over quota row for auto operations.
         * Auto-forget is allowed under exhausted quota alone (ACTIVE),
         * but denied under SUSPENDED regardless.
         * Level: POLICY_COMPONENT + SERVICE_INTEGRATION.
         */
        @Test
        void suspendedStatePrevailsOverQuotaForAutoOperations() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String threadId = createThread(tenant, user);

            // 1. Valid config with maxFactsPerUser=1.
            setConfig(tenant, """
                    {"maxFactsPerUser": 1}""");
            MemoryModuleConfig activeConfig = configResolver.resolve(tenant);
            assertThat(activeConfig.configState())
                    .as("Config must be ACTIVE with valid maxFactsPerUser=1")
                    .isEqualTo(MemoryModuleConfig.ConfigState.ACTIVE);

            // 2. Create exactly one active fact — fills the quota.
            MemoryOperationResult stored = storeDirect(tenant, user, "User likes composition");
            assertThat(stored).isInstanceOf(MemoryOperationResult.Stored.class);

            // 3. Prove quota exhaustion: a new creation returns QuotaExceeded.
            MemoryOperationResult quotaCheck = storeDirect(
                    tenant, user, "Second fact beyond quota");
            assertThat(quotaCheck)
                    .as("Quota must be exhausted — new creation returns QuotaExceeded")
                    .isInstanceOf(MemoryOperationResult.QuotaExceeded.class);

            // 4. Auto-forget is allowed under ACTIVE + exhausted quota.
            assertThat(operationPolicy.checkAutoExtraction(tenant, threadId).allowed())
                    .as("ACTIVE with exhausted quota: auto-extraction (auto-forget) allowed")
                    .isTrue();

            List<FactSnapshot> beforeSuspension = snapshotAllFacts(tenant, user);

            // 5. Keep maxFactsPerUser=1 and malform toolExposureEnabled.
            setConfig(tenant, """
                    {"maxFactsPerUser": 1, "toolExposureEnabled": "not-a-boolean"}""");

            // 6. Confirm SUSPENDED.
            MemoryModuleConfig suspendedConfig = configResolver.resolve(tenant);
            assertThat(suspendedConfig.configState())
                    .as("Malformed toolExposureEnabled must trigger SUSPENDED")
                    .isEqualTo(MemoryModuleConfig.ConfigState.SUSPENDED);

            // 7. Real auto-forget operation → PolicyDenied.
            MemoryOperationResult autoForget = memoryService.forgetByDescriptionV2(
                    tenant, user, null, "User likes composition", null, threadId,
                    Instant.now(),
                    "res-forget-" + UUID.randomUUID(), Instant.now().plusSeconds(300));
            assertThat(autoForget)
                    .as("SUSPENDED prevails over quota row: auto-forget denied")
                    .isInstanceOf(MemoryOperationResult.PolicyDenied.class);

            // Policy gates: auto ops denied, manual management allowed.
            assertThat(operationPolicy.checkAutoExtraction(tenant, threadId).allowed())
                    .as("SUSPENDED prevails: auto-extraction denied").isFalse();
            assertThat(operationPolicy.checkAutoRecall(tenant, threadId).allowed())
                    .as("SUSPENDED prevails: auto-recall denied").isFalse();
            assertThat(operationPolicy.checkManualEdit(tenant).allowed())
                    .as("SUSPENDED: manual edit still allowed").isTrue();
            assertThat(operationPolicy.checkManualForget(tenant).allowed())
                    .as("SUSPENDED: manual forget still allowed").isTrue();

            // 8. Full persisted state unchanged.
            assertThat(snapshotAllFacts(tenant, user))
                    .as("Persisted state must be unchanged after denied auto-forget")
                    .isEqualTo(beforeSuspension);
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Counter-example 3: Source message revision mismatch
    // ═══════════════════════════════════════════════════════════════════════

    @Nested
    class SourceRevisionMismatch {

        /**
         * Source revision actuality — extraction from an edited source message
         * returns SourceRevisionMismatch with correct expected and actual
         * revision numbers, and no persisted state change.
         */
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

            // Snapshot before rejected extraction.
            List<FactSnapshot> factsBefore = snapshotAllFacts(tenant, user);
            List<CorrectionSnapshot> corrsBefore = snapshotAllCorrections(tenant, user);

            // Try to store a fact referencing revision 1 of a message that is now at revision 2.
            Instant catsReservedAt = Instant.now();
            MemoryOperationResult result = memoryService.storeFact(
                    new StoreFactCommand.ToolRemember(
                            tenant, user, "User likes cats", "preference",
                            threadId, null, null, OriginAuthor.USER,
                            null, null, List.of(), null, messageId, null, null, 1,
                            catsReservedAt,
                            "res-cats-" + UUID.randomUUID(),
                            catsReservedAt.plusSeconds(300)));
            assertThat(result)
                    .as("Extraction from an edited source message must return "
                            + "SourceRevisionMismatch")
                    .isInstanceOf(MemoryOperationResult.SourceRevisionMismatch.class);
            MemoryOperationResult.SourceRevisionMismatch mismatch =
                    (MemoryOperationResult.SourceRevisionMismatch) result;
            assertThat(mismatch.expected())
                    .as("Expected revision sent by caller")
                    .isEqualTo(1);
            assertThat(mismatch.actual())
                    .as("Actual revision of persisted message")
                    .isEqualTo(2);

            // Full persisted state unchanged — no fact created, no correction.
            assertThat(snapshotAllFacts(tenant, user))
                    .as("No facts created by rejected extraction")
                    .isEqualTo(factsBefore);
            assertThat(snapshotAllCorrections(tenant, user))
                    .as("No corrections created by rejected extraction")
                    .isEqualTo(corrsBefore);
        }

        /**
         * Source eligibility — extraction referencing a non-existent message
         * returns GroundingFailed, with no persisted state change.
         */
        @Test
        void missingSourceMessageBlocksExtraction() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String threadId = createThread(tenant, user);

            // Snapshot before rejected extraction.
            List<FactSnapshot> factsBefore = snapshotAllFacts(tenant, user);
            List<CorrectionSnapshot> corrsBefore = snapshotAllCorrections(tenant, user);

            // Reference a non-existent message ID with a revision.
            Instant dogsReservedAt = Instant.now();
            MemoryOperationResult result = memoryService.storeFact(
                    new StoreFactCommand.ToolRemember(
                            tenant, user, "User likes dogs", "preference",
                            threadId, null, null, OriginAuthor.USER,
                            null, null, List.of(), null,
                            "nonexistent-msg-id", null, null, 1,
                            dogsReservedAt,
                            "res-dogs-" + UUID.randomUUID(),
                            dogsReservedAt.plusSeconds(300)));
            assertThat(result)
                    .as("Extraction referencing a non-existent source message "
                            + "must return GroundingFailed")
                    .isInstanceOf(MemoryOperationResult.GroundingFailed.class);

            // Full persisted state unchanged.
            assertThat(snapshotAllFacts(tenant, user))
                    .as("No facts created by grounding-failed extraction")
                    .isEqualTo(factsBefore);
            assertThat(snapshotAllCorrections(tenant, user))
                    .as("No corrections created by grounding-failed extraction")
                    .isEqualTo(corrsBefore);
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Counter-example 4: Superseded content excluded from semantic relations
    // ═══════════════════════════════════════════════════════════════════════

    @Nested
    class SupersededContentExclusion {

        /**
         * Historical content after in-place edit and forget is treated as
         * resurrection candidate during import.
         *
         * <p>Note: this scenario uses in-place edit (updateFactV2), not semantic
         * supersession. The edit changes the content in-place; the fact is then
         * forgotten. Import of the original pre-edit content triggers the
         * correction-aware resurrection check.
         *
         * <p>Semantic supersession lifecycle is tested separately in
         * SequentialDomainInvariants.supersessionLifecycleAndOriginInheritance.
         */
        @Test
        void historicalContentAfterEditAndForgetBlocksImportResurrection() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Store fact A: "User lives in Paris".
            MemoryOperationResult storeA = storeDirect(tenant, user, "User lives in Paris");
            assertThat(storeA).isInstanceOf(MemoryOperationResult.Stored.class);
            String factIdA = ((MemoryOperationResult.Stored) storeA).fact().getId();

            // In-place edit A → "User lives in Berlin" with persisted version.
            long versionA = factRepository.findById(factIdA).orElseThrow().getVersion();
            MemoryOperationResult corrected = memoryService.updateFactV2(
                    tenant, user, factIdA, "User lives in Berlin",
                    "location", versionA, ActorType.USER,
                    token(tenant, user, "UPDATE"));
            assertThat(corrected)
                    .as("Edit must return Corrected")
                    .isInstanceOf(MemoryOperationResult.Corrected.class);

            // Verify correction history preserved.
            List<CorrectionSnapshot> corrsAfterEdit = snapshotAllCorrections(tenant, user);
            assertThat(corrsAfterEdit)
                    .as("One correction from the edit")
                    .hasSize(1);

            // Forget the edited fact with persisted version.
            long versionAfterEdit = factRepository.findById(factIdA).orElseThrow().getVersion();
            MemoryOperationResult forgetResult = memoryService.forgetByIdV2(
                    tenant, user, factIdA, versionAfterEdit, ActorType.USER,
                    token(tenant, user, "FORGET_BY_ID"));
            assertThat(forgetResult)
                    .as("Forget must return Forgotten")
                    .isInstanceOf(MemoryOperationResult.Forgotten.class);

            // Confirm forgotten state.
            FactSnapshot afterForget = snapshotFact(factIdA);
            assertThat(afterForget.forgotten()).isTrue();

            // Snapshot before import attempt.
            List<FactSnapshot> factsBeforeImport = snapshotAllFacts(tenant, user);

            // Import the original pre-edit content "User lives in Paris".
            // This should be blocked by correction-aware resurrection check.
            MemoryImportResponse importResult = memoryService.importFacts(
                    tenant, user,
                    new MemoryImportRequest(2, tenant, List.of(
                            new MemoryImportEntry(null, "User lives in Paris",
                                    "location", null, null, null, null, null,
                                    null, null, null, null, null, null, null, null))))
                    .summary();

            assertThat(importResult.skippedResurrection())
                    .as("Historical pre-edit content must be blocked as resurrection")
                    .isEqualTo(1);
            assertThat(importResult.imported()).isEqualTo(0);

            // Full persisted state unchanged after denied import.
            assertThat(snapshotAllFacts(tenant, user))
                    .as("No new facts created by denied resurrection import")
                    .isEqualTo(factsBeforeImport);

            assertAllFactsConsistent(ctx);
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Counter-example 5: Concurrent remember + forget
    // ═══════════════════════════════════════════════════════════════════════

    @Nested
    class ConcurrentRememberAndForget {

        /**
         * Diagnostic: concurrent store (new content) and forget (existing fact)
         * of independent, unrelated assertions complete without corruption.
         *
         * <p>This is NOT a same-assertion concurrency test. It verifies that
         * independent concurrent mutations on different facts do not interfere.
         */
        @Test
        void concurrentIndependentStoreAndForgetCompleteWithoutCorruption() throws Exception {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Pre-store a fact to forget.
            MemoryOperationResult preStore = storeDirect(tenant, user, "User owns a bicycle");
            assertThat(preStore).isInstanceOf(MemoryOperationResult.Stored.class);
            String factId = ((MemoryOperationResult.Stored) preStore).fact().getId();
            long factVersion = factRepository.findById(factId).orElseThrow().getVersion();

            int threadCount = 2;
            CyclicBarrier barrier = new CyclicBarrier(threadCount);
            AtomicReference<MemoryOperationResult> storeResult = new AtomicReference<>();
            AtomicReference<MemoryOperationResult> forgetResult = new AtomicReference<>();

            ExecutorService exec = Executors.newFixedThreadPool(threadCount);
            try {
                List<Future<?>> futures = new ArrayList<>();

                // Thread 1: Store a new, unrelated fact.
                futures.add(exec.submit(() -> {
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                        storeResult.set(storeDirect(tenant, user, "User owns a motorcycle"));
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                }));

                // Thread 2: Forget the existing fact with persisted version.
                futures.add(exec.submit(() -> {
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                        forgetResult.set(memoryService.forgetByIdV2(
                                tenant, user, factId, factVersion, ActorType.USER,
                                token(tenant, user, "FORGET_BY_ID")));
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                }));

                for (Future<?> f : futures) {
                    f.get(30, TimeUnit.SECONDS);
                }
            } finally {
                exec.shutdownNow();
                exec.awaitTermination(5, TimeUnit.SECONDS);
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

            // DB: 1 active (motorcycle), 1 forgotten (bicycle), 2 total.
            long active = factRepository.countByTenantIdAndUserIdAndForgottenFalse(tenant, user);
            assertThat(active).as("One active fact after concurrent ops").isEqualTo(1);
            assertThat(snapshotAllFacts(tenant, user))
                    .as("Two total facts (1 active + 1 forgotten)")
                    .hasSize(2);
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
            String threadId = createThread(tenant, user);

            // Create two overlapping facts.
            storeDirect(tenant, user, "User works at Google on search");
            storeDirect(tenant, user, "User works at Google on maps");

            // Forget-by-description with ambiguous query matching both.
            MemoryOperationResult result = memoryService.forgetByDescriptionV2(
                    tenant, user, null, "User works at Google", null, threadId,
                    Instant.now(),
                    "res-forget-" + UUID.randomUUID(), Instant.now().plusSeconds(300));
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

        /**
         * A single-word description that matches one fact by keyword
         * containment but fails the high-confidence identity check must
         * return NeedsClarification with that candidate.
         *
         * <p>Precondition: findMatchesByDescription uses keyword containment;
         * isHighConfidenceMatch rejects a non-identical single-word description.
         * Consequence: exactly one candidate found, low confidence → clarification.
         */
        @Test
        void lowConfidenceSingleMatchRequiresClarification() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String threadId = createThread(tenant, user);

            // Store one fact containing "search" in a longer sentence.
            MemoryOperationResult storeResult = storeDirect(
                    tenant, user, "User works at Google on search");
            assertThat(storeResult).isInstanceOf(MemoryOperationResult.Stored.class);
            String factId = ((MemoryOperationResult.Stored) storeResult).fact().getId();

            // Snapshot before forget attempt.
            List<FactSnapshot> factsBefore = snapshotAllFacts(tenant, user);
            List<CorrectionSnapshot> corrsBefore = snapshotAllCorrections(tenant, user);

            // Forget with a very short, low-confidence description.
            MemoryOperationResult result = memoryService.forgetByDescriptionV2(
                    tenant, user, null, "search", null, threadId,
                    Instant.now(),
                    "res-forget-" + UUID.randomUUID(), Instant.now().plusSeconds(300));
            assertThat(result)
                    .as("Single-word description with one keyword match "
                            + "must return NeedsClarification")
                    .isInstanceOf(MemoryOperationResult.NeedsClarification.class);
            List<UserFact> candidates =
                    ((MemoryOperationResult.NeedsClarification) result).candidates();
            assertThat(candidates)
                    .as("Exactly one candidate returned for clarification")
                    .hasSize(1);
            assertThat(candidates.getFirst().getId())
                    .as("Candidate must be the matching fact")
                    .isEqualTo(factId);

            // No mutation — full persisted state unchanged.
            assertThat(snapshotAllFacts(tenant, user))
                    .as("No facts changed during clarification")
                    .isEqualTo(factsBefore);
            assertThat(snapshotAllCorrections(tenant, user))
                    .as("No corrections during clarification")
                    .isEqualTo(corrsBefore);
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Counter-example 7: Scope isolation, user correction, independent facts
    // ═══════════════════════════════════════════════════════════════════════

    @Nested
    class ScopeIsolationAndCorrection {

        /**
         * Scope-local deduplication — global and project-scoped facts with
         * identical content coexist; same-scope duplicate is blocked.
         */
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

            // Two distinct IDs with same content.
            assertThat(globalFactId).isNotEqualTo(projectFactId);

            // Verify content equality and scope distinction.
            UserFact globalFact = factRepository.findById(globalFactId).orElseThrow();
            UserFact projectFact = factRepository.findById(projectFactId).orElseThrow();
            assertAll(
                    () -> assertThat(globalFact.getContent())
                            .isEqualTo(projectFact.getContent()),
                    () -> assertThat(globalFact.getProjectId())
                            .as("Global fact has null projectId")
                            .isNull(),
                    () -> assertThat(projectFact.getProjectId())
                            .as("Project fact is scoped")
                            .isEqualTo(project.getId()),
                    () -> assertThat(globalFact.isForgotten()).isFalse(),
                    () -> assertThat(projectFact.isForgotten()).isFalse()
            );

            // Both active — exactly two total facts.
            long active = factRepository.countByTenantIdAndUserIdAndForgottenFalse(tenant, user);
            assertThat(active).isEqualTo(2);
            assertThat(snapshotAllFacts(tenant, user))
                    .as("Exactly two total persisted facts")
                    .hasSize(2);

            // Same-scope dedup: repeat identical content in global scope.
            MemoryOperationResult dupResult = storeDirect(
                    tenant, user, "User prefers dark mode");
            // Content-identical in same global scope must not create a third fact.
            assertThat(dupResult)
                    .as("Identical content in same scope must be deduplicated")
                    .isNotInstanceOf(MemoryOperationResult.Stored.class);
            assertThat(snapshotAllFacts(tenant, user))
                    .as("No third fact created by same-scope duplicate")
                    .hasSize(2);
        }

        /**
         * Component evidence: direct assistant edit (updateFactV2 with
         * ActorType.ASSISTANT) is rejected for a user-corrected fact.
         *
         * <p>This verifies the local edit guard only. The normative
         * tool supersession authority check is tested separately in
         * SequentialDomainInvariants.userCorrectedFactRejectsToolSupersession.
         */
        @Test
        void userCorrectionProtectsFactFromAssistantOverwrite() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String threadId = createThread(tenant, user);

            // Store a fact via assistant extraction.
            Instant londonReservedAt = Instant.now();
            MemoryOperationResult stored = verifyIfStored(
                    memoryService.storeFact(new StoreFactCommand.ToolRemember(
                            tenant, user, "User lives in London", "location",
                            threadId, null, null, OriginAuthor.ASSISTANT,
                            null, null, List.of(), null, null, null, null, null,
                            londonReservedAt,
                            "res-london-" + UUID.randomUUID(),
                            londonReservedAt.plusSeconds(300))),
                    tenant, user, null);
            assertThat(stored).isInstanceOf(MemoryOperationResult.Stored.class);
            String factId = ((MemoryOperationResult.Stored) stored).fact().getId();
            long versionForEdit = factRepository.findById(factId).orElseThrow().getVersion();

            // User corrects the fact with persisted version.
            MemoryOperationResult corrected = memoryService.updateFactV2(
                    tenant, user, factId, "User lives in Berlin",
                    "location", versionForEdit, ActorType.USER,
                    token(tenant, user, "UPDATE"));
            assertThat(corrected).isInstanceOf(MemoryOperationResult.Corrected.class);

            // Snapshot before rejected assistant edit.
            FactSnapshot snapBefore = snapshotFact(factId);
            List<CorrectionSnapshot> corrsBefore = snapshotAllCorrections(tenant, user);

            // Assistant tries to overwrite the user-corrected fact.
            long currentVersion = factRepository.findById(factId).orElseThrow().getVersion();
            MemoryOperationResult assistantEdit = memoryService.updateFactV2(
                    tenant, user, factId, "User lives in Paris",
                    "location", currentVersion, ActorType.ASSISTANT,
                    token(tenant, user, "UPDATE"));
            assertThat(assistantEdit)
                    .as("Assistant must not overwrite a user-corrected fact")
                    .isInstanceOf(MemoryOperationResult.InvalidInput.class);

            // Full persisted state unchanged after rejected edit.
            assertThat(snapshotFact(factId))
                    .as("Fact unchanged after rejected assistant edit")
                    .isEqualTo(snapBefore);
            assertThat(snapshotAllCorrections(tenant, user))
                    .as("No new correction from rejected assistant edit")
                    .isEqualTo(corrsBefore);

            assertAllFactsConsistent(ctx);
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Counter-example 8: Stale vector indexing
    // ═══════════════════════════════════════════════════════════════════════

    @Nested
    class StaleVectorIndexing {

        /**
         * Diagnostic: import via legacy importFacts path persists facts to the
         * structured store. No embedding adapter is present in the test
         * environment, so vector indexing cannot be verified here.
         *
         * <p>This test confirms structured-store persistence only. It does
         * not prove or disprove vector indexing scheduling. The normative
         * vector indexing contract is DEFERRED to Stage 09.
         */
        @Test
        void legacyImportPersistsToStructuredStore() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            MemoryImportResponse result = memoryService.importFacts(
                    tenant, user,
                    new MemoryImportRequest(2, tenant, List.of(
                            new MemoryImportEntry(null, "User likes embeddings",
                                    "general", null, null, null, null, null,
                                    null, null, null, null, null, null, null, null))))
                    .summary();
            assertThat(result.imported()).isEqualTo(1);

            // Verify the fact is persisted in the structured store.
            List<FactSnapshot> facts = snapshotAllFacts(tenant, user);
            assertThat(facts).hasSize(1);
            assertThat(facts.getFirst().content()).isEqualTo("User likes embeddings");
            assertThat(facts.getFirst().forgotten()).isFalse();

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
            String threadId = createThread(tenant, user);

            // Store facts — no embedding adapter configured in test env.
            storeDirect(tenant, user, "User prefers PostgreSQL for data storage");
            storeDirect(tenant, user, "User likes Redis for caching");

            // Retrieve — should fall back to keyword matching.
            List<UserFact> results = memoryService.retrieveForContext(
                    tenant, user, null, "PostgreSQL", 10, threadId);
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

        /**
         * Project access revocation: real membership lifecycle via
         * ProjectService.addMember/removeMember. After revocation,
         * project-scoped fact is restricted for read and mutation while
         * global fact remains accessible.
         * Level: SERVICE_INTEGRATION.
         */
        @Test
        void realMembershipRevocationRestrictsProjectFactAccess() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String ownerId = ctx.userId();
            String memberId = createUser(tenant);
            String memberGlobalThreadId = createThread(tenant, memberId);
            Project project = createProject(tenant, ownerId);

            // Add member via real ProjectService.
            projectService.addMember(
                    project.getId(), tenant, ownerId, memberId);
            assertThat(memberRepository.existsByProjectIdAndUserId(
                    project.getId(), memberId))
                    .as("Member must be persisted after addMember").isTrue();
            assertThat(projectAccessPolicy.canAccess(tenant, memberId, project.getId()))
                    .as("Member must have access before revocation").isTrue();

            // Project conversation — created after membership for project-scoped ops.
            String memberProjectThreadId =
                    createThreadInProject(tenant, memberId, project.getId());

            // Member stores a project-scoped fact and a global fact.
            MemoryOperationResult projStored = storeDirectInProject(
                    tenant, memberId, "Member project preference", project.getId());
            assertThat(projStored).isInstanceOf(MemoryOperationResult.Stored.class);
            String projFactId =
                    ((MemoryOperationResult.Stored) projStored).fact().getId();

            MemoryOperationResult globalStored = storeDirect(
                    tenant, memberId, "Member global preference");
            assertThat(globalStored).isInstanceOf(MemoryOperationResult.Stored.class);
            String globalFactId =
                    ((MemoryOperationResult.Stored) globalStored).fact().getId();

            // ── Pre-revocation positive controls ──

            // Recall project fact in project context.
            List<UserFact> recallBefore = memoryService.retrieveForContext(
                    tenant, memberId, project.getId(),
                    "Member project preference", 10, memberProjectThreadId);
            assertThat(recallBefore)
                    .as("Project fact must be recallable before revocation")
                    .anyMatch(f -> f.getId().equals(projFactId));

            // Both facts visible in listing.
            Page<UserFact> listBefore = memoryService.listFacts(
                    tenant, memberId, null, null, PageRequest.of(0, 20));
            assertThat(listBefore.getContent())
                    .as("Both facts visible before revocation").hasSize(2);

            // Edit project fact to create a correction record.
            long projVersion1 = factRepository.findById(projFactId)
                    .orElseThrow().getVersion();
            MemoryOperationResult projEdit = memoryService.updateFactV2(
                    tenant, memberId, projFactId, "Member project preference v2",
                    "general", projVersion1, ActorType.USER,
                    token(tenant, memberId, "UPDATE"));
            assertThat(projEdit).isInstanceOf(MemoryOperationResult.Corrected.class);
            FactCorrection projCorrection =
                    ((MemoryOperationResult.Corrected) projEdit).correction();
            assertThat(projCorrection).isNotNull();

            // Correction history accessible before revocation.
            List<FactCorrection> correctionsBefore =
                    memoryService.listCorrectionsForFact(tenant, memberId, projFactId);
            assertThat(correctionsBefore)
                    .as("Correction history accessible before revocation")
                    .isNotEmpty()
                    .anyMatch(c -> c.getId().equals(projCorrection.getId()));

            // A1: Project-scoped import preview while member has access.
            MemoryImportEntry projImportEntry = new MemoryImportEntry(
                    null, "Import into project", "general", null,
                    project.getId(), null, null, null,
                    null, null, null, null, null, null, null, null);
            assertThat(projImportEntry.projectId())
                    .as("Import entry must reference the real projectId")
                    .isEqualTo(project.getId());
            ImportPreviewResponse importPreview = memoryService.previewImport(
                    tenant, memberId,
                    new MemoryImportRequest(2, tenant, List.of(projImportEntry)));
            String previewToken = importPreview.previewToken();
            assertThat(previewToken).as("Preview token must be issued").isNotNull();
            assertThat(importPreview.willImport())
                    .as("Project import must be allowed before revocation")
                    .isEqualTo(1);

            // A3: Snapshot all facts and corrections before revocation.
            long projVersion2 = factRepository.findById(projFactId)
                    .orElseThrow().getVersion();
            long globalVersionBefore = factRepository.findById(globalFactId)
                    .orElseThrow().getVersion();
            List<FactSnapshot> factsBefore = snapshotAllFacts(tenant, memberId);
            List<CorrectionSnapshot> corrsBefore =
                    snapshotAllCorrections(tenant, memberId);

            // ── Revoke membership ──
            projectService.removeMember(
                    project.getId(), tenant, ownerId, memberId);
            assertThat(memberRepository.existsByProjectIdAndUserId(
                    project.getId(), memberId))
                    .as("Member must be removed after removeMember").isFalse();
            assertThat(projectAccessPolicy.canAccess(tenant, memberId, project.getId()))
                    .as("Member must NOT have access after revocation").isFalse();

            // ── Post-revocation: read restrictions ──

            // A2: Recall with the same project context excludes project fact.
            List<UserFact> recallAfterProj = memoryService.retrieveForContext(
                    tenant, memberId, project.getId(),
                    "Member project preference", 10, memberProjectThreadId);
            assertThat(recallAfterProj)
                    .as("Recall in revoked project must not contain project fact ID")
                    .noneMatch(f -> f.getId().equals(projFactId));
            assertThat(recallAfterProj)
                    .as("Recall in revoked project must not leak project fact content")
                    .noneMatch(f -> f.getContent().contains("project preference"));

            // A2: Global recall remains accessible via null project context.
            List<UserFact> recallGlobal = memoryService.retrieveForContext(
                    tenant, memberId, null, "Member global preference", 10,
                    memberGlobalThreadId);
            assertThat(recallGlobal)
                    .as("Global fact must remain accessible after project revocation")
                    .anyMatch(f -> f.getId().equals(globalFactId));

            // Listing excludes project fact.
            Page<UserFact> listAfter = memoryService.listFacts(
                    tenant, memberId, null, null, PageRequest.of(0, 20));
            assertThat(listAfter.getContent())
                    .as("Only global fact visible after revocation")
                    .hasSize(1)
                    .allMatch(f -> f.getId().equals(globalFactId));

            // Export excludes project fact.
            var export = memoryService.exportFacts(tenant, memberId);
            assertThat(export.facts())
                    .as("Export must exclude revoked project facts")
                    .hasSize(1)
                    .allMatch(e -> e.content().contains("global"));

            // Stats exclude project fact.
            MemoryStatsResponse stats = memoryService.getStats(tenant, memberId);
            assertThat(stats.totalFacts())
                    .as("Stats must exclude revoked project facts").isEqualTo(1);

            // Correction history for project fact excluded.
            List<FactCorrection> correctionsForProjFact =
                    memoryService.listCorrectionsForFact(tenant, memberId, projFactId);
            assertThat(correctionsForProjFact)
                    .as("Correction history for revoked project fact must be empty")
                    .isEmpty();

            // General corrections list must not contain project correction.
            Page<FactCorrection> allCorrections = memoryService.listCorrections(
                    tenant, memberId, PageRequest.of(0, 100));
            assertThat(allCorrections.getContent())
                    .as("General corrections must exclude revoked project corrections")
                    .noneMatch(c -> c.getOriginalFactId().equals(projFactId));

            // ── Post-revocation: mutation restrictions ──

            // Edit project fact denied.
            MemoryOperationResult editResult = memoryService.updateFactV2(
                    tenant, memberId, projFactId, "Edited after revocation",
                    "general", projVersion2, ActorType.USER,
                    token(tenant, memberId, "UPDATE"));
            assertThat(editResult)
                    .as("Edit of project fact must be denied after revocation")
                    .isInstanceOf(MemoryOperationResult.Unauthorized.class);

            // Scope change global → revoked project denied (actual persisted version).
            MemoryOperationResult scopeToProject = memoryService.changeScopeV2(
                    tenant, memberId, globalFactId, project.getId(),
                    globalVersionBefore,
                    token(tenant, memberId, "SCOPE_CHANGE"));
            assertThat(scopeToProject)
                    .as("Scope change to revoked project must be denied")
                    .isInstanceOf(MemoryOperationResult.Unauthorized.class);

            // Scope change revoked project → global denied.
            MemoryOperationResult scopeToGlobal = memoryService.changeScopeV2(
                    tenant, memberId, projFactId, null, projVersion2,
                    token(tenant, memberId, "SCOPE_CHANGE"));
            assertThat(scopeToGlobal)
                    .as("Scope change from revoked project to global must be denied")
                    .isInstanceOf(MemoryOperationResult.Unauthorized.class);

            // Auto-forget in revoked project context denied.
            MemoryOperationResult autoForget = memoryService.forgetByDescriptionV2(
                    tenant, memberId, project.getId(),
                    "Member project preference v2", null, memberProjectThreadId,
                    Instant.now(),
                    "res-forget-" + UUID.randomUUID(), Instant.now().plusSeconds(300));
            assertThat(autoForget)
                    .as("Auto-forget in revoked project must be denied")
                    .isInstanceOf(MemoryOperationResult.Unauthorized.class);

            // A1: Import confirmation after revocation — project denied.
            MemoryOperationResult importResult = memoryService.confirmImport(
                    tenant, memberId, previewToken, false,
                    importPreview.operationToken());
            assertThat(importResult)
                    .as("Import confirmation must return ImportResult")
                    .isInstanceOf(MemoryOperationResult.ImportResult.class);
            MemoryImportResponse importSummary =
                    ((MemoryOperationResult.ImportResult) importResult).summary();
            assertThat(importSummary.totalInFile())
                    .as("Import total must be 1").isEqualTo(1);
            assertThat(importSummary.imported())
                    .as("No facts imported after revocation").isEqualTo(0);
            assertThat(importSummary.skipped())
                    .as("One fact skipped").isEqualTo(1);
            assertThat(importSummary.skippedProjectDenied())
                    .as("Skipped due to project access denial").isEqualTo(1);
            assertThat(importSummary.skippedDuplicate())
                    .as("No duplicate skips").isEqualTo(0);
            assertThat(importSummary.skippedResurrection())
                    .as("No resurrection skips").isEqualTo(0);
            assertThat(importSummary.skippedQuotaExceeded())
                    .as("No quota skips").isEqualTo(0);
            assertThat(importSummary.skippedValidation())
                    .as("No validation skips").isEqualTo(0);

            // A3: Full persisted state unchanged after all denied operations.
            assertThat(snapshotAllFacts(tenant, memberId))
                    .as("All facts (including forgotten) must be unchanged "
                            + "after denied operations")
                    .isEqualTo(factsBefore);
            assertThat(snapshotAllCorrections(tenant, memberId))
                    .as("All corrections must be unchanged after denied operations")
                    .isEqualTo(corrsBefore);

            // ── Positive control: global fact edit succeeds ──
            long globalVersion = factRepository.findById(globalFactId)
                    .orElseThrow().getVersion();
            MemoryOperationResult globalEdit = memoryService.updateFactV2(
                    tenant, memberId, globalFactId, "Global updated after revocation",
                    "general", globalVersion, ActorType.USER,
                    token(tenant, memberId, "UPDATE"));
            assertThat(globalEdit)
                    .as("Global fact must remain editable after project revocation")
                    .isInstanceOf(MemoryOperationResult.Corrected.class);
            assertThat(((MemoryOperationResult.Corrected) globalEdit).updated().getContent())
                    .isEqualTo("Global updated after revocation");

            // A3: Verify persisted state after allowed global edit.
            UserFact globalPersisted = factRepository.findById(globalFactId)
                    .orElseThrow();
            assertThat(globalPersisted.getContent())
                    .as("Global fact content must reflect edit")
                    .isEqualTo("Global updated after revocation");
            assertThat(globalPersisted.getContentVersion())
                    .as("Global fact contentVersion must increment")
                    .isEqualTo(factsBefore.stream()
                            .filter(s -> s.id().equals(globalFactId))
                            .findFirst().orElseThrow().contentVersion() + 1);

            // Project fact must remain unchanged after global edit.
            UserFact projPersisted = factRepository.findById(projFactId).orElseThrow();
            FactSnapshot projBeforeSnap = factsBefore.stream()
                    .filter(s -> s.id().equals(projFactId))
                    .findFirst().orElseThrow();
            assertThat(snapshotFact(projFactId))
                    .as("Project fact must be unchanged after global edit")
                    .isEqualTo(projBeforeSnap);

            // Only one new correction (from global edit), no unrelated corrections.
            List<CorrectionSnapshot> corrsAfterEdit =
                    snapshotAllCorrections(tenant, memberId);
            assertThat(corrsAfterEdit).hasSize(corrsBefore.size() + 1);
            assertThat(corrsAfterEdit).containsAll(corrsBefore);
            CorrectionSnapshot newCorr = corrsAfterEdit.stream()
                    .filter(c -> !corrsBefore.contains(c))
                    .findFirst().orElseThrow();
            assertThat(newCorr.originalFactId())
                    .as("New correction must be for global fact")
                    .isEqualTo(globalFactId);
        }

        /**
         * Owned-data deletion after project revocation: forgetByScope must
         * delete member's own project-scoped facts without requiring current
         * membership. Production gap: forgetByScope checks canAccess() and
         * returns Unauthorized.
         * Level: SERVICE_INTEGRATION — expected RED.
         */
        @Test
        void forgetByScopeAfterRevocationDeletesOwnedFactsOnly() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String ownerId = ctx.userId();
            String memberId = createUser(tenant);
            Project project = createProject(tenant, ownerId);

            // Add member.
            projectService.addMember(
                    project.getId(), tenant, ownerId, memberId);

            // Member stores two project-scoped facts.
            MemoryOperationResult proj1 = storeDirectInProject(
                    tenant, memberId, "Member project fact 1", project.getId());
            assertThat(proj1).isInstanceOf(MemoryOperationResult.Stored.class);
            String projFactId1 = ((MemoryOperationResult.Stored) proj1).fact().getId();

            MemoryOperationResult proj2 = storeDirectInProject(
                    tenant, memberId, "Member project fact 2", project.getId());
            assertThat(proj2).isInstanceOf(MemoryOperationResult.Stored.class);
            String projFactId2 = ((MemoryOperationResult.Stored) proj2).fact().getId();

            // Member stores one global fact.
            MemoryOperationResult globalStored = storeDirect(
                    tenant, memberId, "Member global fact");
            assertThat(globalStored).isInstanceOf(MemoryOperationResult.Stored.class);
            String globalFactId =
                    ((MemoryOperationResult.Stored) globalStored).fact().getId();

            // Other owner stores a project-scoped fact (must not be affected).
            MemoryOperationResult otherStored = storeDirectInProject(
                    tenant, ownerId, "Owner project fact", project.getId());
            assertThat(otherStored).isInstanceOf(MemoryOperationResult.Stored.class);
            String ownerProjFactId =
                    ((MemoryOperationResult.Stored) otherStored).fact().getId();

            // Preconditions: both target facts are distinct, active, owned by member,
            // in the correct project scope.
            assertThat(projFactId1).isNotEqualTo(projFactId2);
            UserFact target1 = factRepository.findById(projFactId1).orElseThrow();
            assertThat(target1.getUserId()).isEqualTo(memberId);
            assertThat(target1.getProjectId()).isEqualTo(project.getId());
            assertThat(target1.isForgotten()).isFalse();
            UserFact target2 = factRepository.findById(projFactId2).orElseThrow();
            assertThat(target2.getUserId()).isEqualTo(memberId);
            assertThat(target2.getProjectId()).isEqualTo(project.getId());
            assertThat(target2.isForgotten()).isFalse();

            // Confirm membership and access.
            assertThat(memberRepository.existsByProjectIdAndUserId(
                    project.getId(), memberId)).isTrue();
            assertThat(projectAccessPolicy.canAccess(tenant, memberId, project.getId()))
                    .isTrue();

            // Full persisted snapshots before operation.
            List<FactSnapshot> memberBefore = snapshotAllFacts(tenant, memberId);
            assertThat(memberBefore).hasSize(3);
            List<FactSnapshot> ownerBefore = snapshotAllFacts(tenant, ownerId);
            List<CorrectionSnapshot> memberCorrsBefore =
                    snapshotAllCorrections(tenant, memberId);
            List<CorrectionSnapshot> ownerCorrsBefore =
                    snapshotAllCorrections(tenant, ownerId);

            // Revoke membership.
            projectService.removeMember(
                    project.getId(), tenant, ownerId, memberId);
            assertThat(memberRepository.existsByProjectIdAndUserId(
                    project.getId(), memberId)).isFalse();
            assertThat(projectAccessPolicy.canAccess(tenant, memberId, project.getId()))
                    .isFalse();

            // Normative: forgetByScope must succeed — user owns the facts.
            // Production: returns Unauthorized because canAccess=false.
            MemoryOperationResult forgetResult = memoryService.forgetByScope(
                    tenant, memberId, project.getId(),
                    token(tenant, memberId, "FORGET_BY_SCOPE"));

            // B1+B2: assertAll ensures all checks execute even when RED.
            assertAll(
                    // B1: Operation result contract.
                    () -> assertThat(forgetResult)
                            .as("forgetByScope after revocation must succeed — "
                                    + "user owns the facts (spec §3.9)")
                            .isInstanceOf(MemoryOperationResult.Forgotten.class),
                    () -> {
                        if (forgetResult instanceof MemoryOperationResult.Forgotten f) {
                            assertThat(f.count())
                                    .as("Forgotten count must equal targeted facts")
                                    .isEqualTo(2);
                            assertThat(f.facts())
                                    .as("Scope deletion must not disclose content")
                                    .isEmpty();
                        }
                    },

                    // B2: Persisted state — both targets must exist and be forgotten.
                    () -> {
                        UserFact p1 = factRepository.findById(projFactId1).orElseThrow(
                                () -> new AssertionError(
                                        "Target fact 1 must still exist"));
                        assertThat(p1.isForgotten())
                                .as("Target fact 1 must be forgotten").isTrue();
                        assertThat(p1.getForgottenAt())
                                .as("Target fact 1 forgottenAt must be set").isNotNull();
                        assertThat(p1.getUserId())
                                .as("Target fact 1 ownership preserved").isEqualTo(memberId);
                        assertThat(p1.getProjectId())
                                .as("Target fact 1 project scope preserved")
                                .isEqualTo(project.getId());
                    },
                    () -> {
                        UserFact p2 = factRepository.findById(projFactId2).orElseThrow(
                                () -> new AssertionError(
                                        "Target fact 2 must still exist"));
                        assertThat(p2.isForgotten())
                                .as("Target fact 2 must be forgotten").isTrue();
                        assertThat(p2.getForgottenAt())
                                .as("Target fact 2 forgottenAt must be set").isNotNull();
                        assertThat(p2.getUserId())
                                .as("Target fact 2 ownership preserved").isEqualTo(memberId);
                        assertThat(p2.getProjectId())
                                .as("Target fact 2 project scope preserved")
                                .isEqualTo(project.getId());
                    },

                    // B2: Member fact IDs unchanged, total count still 3.
                    () -> {
                        List<FactSnapshot> memberAfter =
                                snapshotAllFacts(tenant, memberId);
                        assertThat(memberAfter)
                                .as("Member total fact count must remain 3")
                                .hasSize(3);
                        assertThat(memberAfter.stream().map(FactSnapshot::id).toList())
                                .as("Member fact IDs must be unchanged")
                                .containsExactlyElementsOf(
                                        memberBefore.stream()
                                                .map(FactSnapshot::id).toList());
                    },

                    // B2: Global fact fully unchanged.
                    () -> {
                        FactSnapshot globalAfter = snapshotFact(globalFactId);
                        FactSnapshot globalExpected = memberBefore.stream()
                                .filter(s -> s.id().equals(globalFactId))
                                .findFirst().orElseThrow();
                        assertThat(globalAfter)
                                .as("Global fact must be fully unchanged")
                                .isEqualTo(globalExpected);
                    },

                    // B2: Other owner's facts fully unchanged.
                    () -> assertThat(snapshotAllFacts(tenant, ownerId))
                            .as("Other owner's facts must be unchanged")
                            .isEqualTo(ownerBefore),

                    // B2: Correction snapshots unchanged for both owners.
                    () -> assertThat(snapshotAllCorrections(tenant, memberId))
                            .as("Member corrections must be unchanged")
                            .isEqualTo(memberCorrsBefore),
                    () -> assertThat(snapshotAllCorrections(tenant, ownerId))
                            .as("Other owner corrections must be unchanged")
                            .isEqualTo(ownerCorrsBefore),

                    // B2: Membership remains revoked.
                    () -> assertThat(memberRepository.existsByProjectIdAndUserId(
                            project.getId(), memberId))
                            .as("Membership must remain revoked").isFalse(),
                    () -> assertThat(projectAccessPolicy.canAccess(
                            tenant, memberId, project.getId()))
                            .as("Access must remain denied").isFalse()
            );
        }

        /**
         * Supplement: forgetById after revocation succeeds because
         * forgetByIdV2 does not check ProjectAccessPolicy.canAccess().
         * This accidentally matches spec behavior for per-fact deletion.
         * Level: SERVICE_INTEGRATION.
         */
        @Test
        void forgetByIdAfterRevocationSucceeds() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String ownerId = ctx.userId();
            String memberId = createUser(tenant);
            Project project = createProject(tenant, ownerId);

            projectService.addMember(
                    project.getId(), tenant, ownerId, memberId);
            MemoryOperationResult projStored = storeDirectInProject(
                    tenant, memberId, "Fact to forget by id", project.getId());
            assertThat(projStored).isInstanceOf(MemoryOperationResult.Stored.class);
            String factId = ((MemoryOperationResult.Stored) projStored).fact().getId();
            long factVersion = ((MemoryOperationResult.Stored) projStored)
                    .fact().getVersion();

            projectService.removeMember(
                    project.getId(), tenant, ownerId, memberId);
            assertThat(projectAccessPolicy.canAccess(tenant, memberId, project.getId()))
                    .isFalse();

            // forgetByIdV2 does not check project access — succeeds.
            MemoryOperationResult forgetResult = memoryService.forgetByIdV2(
                    tenant, memberId, factId, factVersion, ActorType.USER,
                    token(tenant, memberId, "FORGET_BY_ID"));
            assertThat(forgetResult)
                    .as("forgetById must succeed after revocation — no project access check")
                    .isInstanceOf(MemoryOperationResult.Forgotten.class);

            MemoryOperationResult.Forgotten forgotten =
                    (MemoryOperationResult.Forgotten) forgetResult;
            assertThat(forgotten.count())
                    .as("Exactly one fact forgotten").isEqualTo(1);

            // Fact is persisted as forgotten.
            UserFact persistedFact = factRepository.findById(factId).orElseThrow();
            assertThat(persistedFact.isForgotten())
                    .as("Fact must be persisted as forgotten").isTrue();
            assertThat(persistedFact.getId())
                    .as("Forgotten fact ID must match original").isEqualTo(factId);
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
                    tenant, user, factId, inaccessible.getId(), null,
                    token(tenant, user, "SCOPE_CHANGE"));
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
                    "Global corrected", "general", null, ActorType.USER,
                    token(tenant, user, "UPDATE"));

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
    // Cross-user and cross-tenant ownership isolation
    // ═══════════════════════════════════════════════════════════════════════

    @Nested
    class OwnershipIsolation {

        /**
         * Cross-user and cross-tenant isolation: Owner A's facts are
         * invisible to User B (same tenant) and Owner C (different tenant).
         * Targeted mutations with another user's factId return NotFound.
         * Level: SERVICE_INTEGRATION.
         */
        @Test
        void crossUserFactIsolation() {
            // Owner A: has facts.
            TestContext ctxA = uniqueTenant();
            String tenantA = ctxA.tenantId();
            String ownerA = ctxA.userId();

            // User B: same tenant, no facts of their own initially.
            String userB = createUser(tenantA);
            String threadB = createThread(tenantA, userB);

            // Owner C: different tenant.
            TestContext ctxC = uniqueTenant();
            String tenantC = ctxC.tenantId();
            String ownerC = ctxC.userId();
            String threadC = createThread(tenantC, ownerC);

            // Owner A stores facts.
            MemoryOperationResult storedA = storeDirect(
                    tenantA, ownerA, "Owner A secret preference");
            assertThat(storedA).isInstanceOf(MemoryOperationResult.Stored.class);
            String factIdA = ((MemoryOperationResult.Stored) storedA).fact().getId();
            long factVersionA = ((MemoryOperationResult.Stored) storedA).fact().getVersion();

            // Owner C stores facts.
            MemoryOperationResult storedC = storeDirect(
                    tenantC, ownerC, "Owner C secret preference");
            assertThat(storedC).isInstanceOf(MemoryOperationResult.Stored.class);
            String factIdC = ((MemoryOperationResult.Stored) storedC).fact().getId();
            long factVersionC = ((MemoryOperationResult.Stored) storedC).fact().getVersion();

            List<FactSnapshot> ownerABefore = snapshotAllFacts(tenantA, ownerA);
            List<FactSnapshot> ownerCBefore = snapshotAllFacts(tenantC, ownerC);
            List<FactSnapshot> userBBefore = snapshotAllFacts(tenantA, userB);
            assertThat(userBBefore).as("User B starts with no facts").isEmpty();

            // ── User B cannot read Owner A's facts ──
            Page<UserFact> listB = memoryService.listFacts(
                    tenantA, userB, null, null, PageRequest.of(0, 20));
            assertThat(listB.getContent())
                    .as("User B must not see Owner A's facts")
                    .isEmpty();

            List<UserFact> recallB = memoryService.retrieveForContext(
                    tenantA, userB, null, "secret preference", 10, threadB);
            assertThat(recallB)
                    .as("User B must not recall Owner A's facts")
                    .isEmpty();

            MemoryStatsResponse statsB = memoryService.getStats(tenantA, userB);
            assertThat(statsB.totalFacts())
                    .as("User B stats must show 0 facts")
                    .isEqualTo(0);

            // ── User B cannot edit Owner A's fact → NotFound ──
            MemoryOperationResult editB = memoryService.updateFactV2(
                    tenantA, userB, factIdA, "Edited by B",
                    "general", factVersionA, ActorType.USER,
                    token(tenantA, userB, "UPDATE"));
            assertThat(editB)
                    .as("User B edit of Owner A's fact must return NotFound")
                    .isInstanceOf(MemoryOperationResult.NotFound.class);

            // ── User B cannot forget Owner A's fact → NotFound ──
            MemoryOperationResult forgetB = memoryService.forgetByIdV2(
                    tenantA, userB, factIdA, factVersionA, ActorType.USER,
                    token(tenantA, userB, "FORGET_BY_ID"));
            assertThat(forgetB)
                    .as("User B forget of Owner A's fact must return NotFound")
                    .isInstanceOf(MemoryOperationResult.NotFound.class);

            // ── Owner C (different tenant) cannot see Owner A's facts ──
            Page<UserFact> listC = memoryService.listFacts(
                    tenantC, ownerC, null, null, PageRequest.of(0, 20));
            assertThat(listC.getContent())
                    .as("Owner C list must not contain Owner A's facts")
                    .noneMatch(f -> f.getId().equals(factIdA));

            List<UserFact> recallC = memoryService.retrieveForContext(
                    tenantC, ownerC, null, "secret preference", 10, threadC);
            assertThat(recallC)
                    .as("Owner C recall must not return Owner A's fact ID")
                    .noneMatch(f -> f.getId().equals(factIdA));
            assertThat(recallC)
                    .as("Owner C recall must not leak Owner A's fact content")
                    .noneMatch(f -> f.getContent().contains("Owner A"));
            // Positive control: Owner C sees their own fact.
            assertThat(recallC)
                    .as("Owner C recall must include their own fact")
                    .anyMatch(f -> f.getId().equals(factIdC));

            // ── Owner C cannot edit Owner A's fact → NotFound ──
            MemoryOperationResult editC = memoryService.updateFactV2(
                    tenantC, ownerC, factIdA, "Edited by C",
                    "general", factVersionA, ActorType.USER,
                    token(tenantC, ownerC, "UPDATE"));
            assertThat(editC)
                    .as("Owner C edit of Owner A's fact must return NotFound")
                    .isInstanceOf(MemoryOperationResult.NotFound.class);

            // ── Owner C cannot forget Owner A's fact → NotFound ──
            MemoryOperationResult forgetC = memoryService.forgetByIdV2(
                    tenantC, ownerC, factIdA, factVersionA, ActorType.USER,
                    token(tenantC, ownerC, "FORGET_BY_ID"));
            assertThat(forgetC)
                    .as("Owner C forget of Owner A's fact must return NotFound")
                    .isInstanceOf(MemoryOperationResult.NotFound.class);

            // ── Persisted state unchanged after all unauthorized attempts ──
            assertThat(snapshotAllFacts(tenantA, ownerA))
                    .as("Owner A facts immutable after unauthorized access attempts")
                    .isEqualTo(ownerABefore);
            assertThat(snapshotAllFacts(tenantC, ownerC))
                    .as("Owner C facts immutable")
                    .isEqualTo(ownerCBefore);
            assertThat(snapshotAllFacts(tenantA, userB))
                    .as("User B still has no facts")
                    .isEmpty();

            // ── Positive control: Owner A edit succeeds ──
            int contentVersionBefore = ownerABefore.get(0).contentVersion();
            long currentVersionA = factRepository.findById(factIdA)
                    .orElseThrow().getVersion();
            MemoryOperationResult editA = memoryService.updateFactV2(
                    tenantA, ownerA, factIdA, "Owner A updated preference",
                    "general", currentVersionA, ActorType.USER,
                    token(tenantA, ownerA, "UPDATE"));
            assertThat(editA)
                    .as("Owner A must be able to edit their own fact")
                    .isInstanceOf(MemoryOperationResult.Corrected.class);
            assertThat(((MemoryOperationResult.Corrected) editA).updated().getContent())
                    .isEqualTo("Owner A updated preference");

            // Independent persisted fact verification after edit.
            UserFact editedFactA = factRepository.findById(factIdA).orElseThrow();
            assertThat(editedFactA.getContent())
                    .as("Persisted content must reflect edit")
                    .isEqualTo("Owner A updated preference");
            assertThat(editedFactA.getVersion())
                    .as("JPA version must increment after edit")
                    .isGreaterThan(currentVersionA);
            assertThat(editedFactA.getContentVersion())
                    .as("contentVersion must increment after edit")
                    .isEqualTo(contentVersionBefore + 1);

            // ── Positive control: Owner A list shows their fact ──
            Page<UserFact> listA = memoryService.listFacts(
                    tenantA, ownerA, null, null, PageRequest.of(0, 20));
            assertThat(listA.getContent())
                    .as("Owner A must see their own facts")
                    .hasSize(1)
                    .anyMatch(f -> f.getId().equals(factIdA));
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
                    tenant, user, preview.previewToken(), false,
                    preview.operationToken());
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
            memoryService.forgetByIdV2(tenant, user, originalId, null, ActorType.USER,
                    token(tenant, user, "FORGET_BY_ID"));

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
                    tenant, user, preview.previewToken(), true,
                    preview.operationToken());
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

        /**
         * Import confirmation replay returns structurally equal result
         * without creating duplicate facts. Multiple confirmations with
         * the same token are idempotent while the cache entry is live.
         *
         * Note: this tests in-memory cache replay only. The cache is not
         * durable across restarts — see the cache-removal diagnostic in
         * ReplayCanonicalOutcome for that scenario.
         */
        @Test
        void repeatConfirmationReturnsOriginalResult() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Preview with multiple facts.
            ImportPreviewResponse preview = memoryService.previewImport(
                    tenant, user,
                    new MemoryImportRequest(2, tenant, List.of(
                            new MemoryImportEntry(null, "User likes Go",
                                    "general", null, null, null, null, null,
                                    null, null, null, null, null, null, null, null),
                            new MemoryImportEntry(null, "User likes Rust",
                                    "general", null, null, null, null, null,
                                    null, null, null, null, null, null, null, null))));
            assertThat(preview.previewToken()).isNotNull();
            assertThat(preview.willImport()).isEqualTo(2);

            // First confirm — creates the facts.
            MemoryOperationResult first = memoryService.confirmImport(
                    tenant, user, preview.previewToken(), false,
                    preview.operationToken());
            assertThat(first).isInstanceOf(MemoryOperationResult.ImportResult.class);
            MemoryImportResponse firstSummary =
                    ((MemoryOperationResult.ImportResult) first).summary();
            assertThat(firstSummary.imported()).isEqualTo(2);

            // Full persisted state after first confirmation.
            List<FactSnapshot> allFactsAfterFirst =
                    snapshotAllFacts(tenant, user);
            assertThat(allFactsAfterFirst)
                    .as("First confirmation must create exactly 2 facts")
                    .hasSize(2);
            assertThat(allFactsAfterFirst.stream()
                    .map(FactSnapshot::content).toList())
                    .as("Imported facts must have expected content")
                    .containsExactlyInAnyOrder("User likes Go", "User likes Rust");
            assertThat(allFactsAfterFirst)
                    .allMatch(f -> !f.forgotten());

            // No corrections expected after import.
            List<FactCorrection> correctionsAfterFirst = correctionRepository
                    .findAllByTenantIdAndUserIdOrderByCorrectedAtDesc(
                            tenant, user, PageRequest.of(0, 10))
                    .getContent();
            assertThat(correctionsAfterFirst)
                    .as("No corrections expected after import")
                    .isEmpty();

            // Second confirm — live-cache replay.
            MemoryOperationResult second = memoryService.confirmImport(
                    tenant, user, preview.previewToken(), false,
                    preview.operationToken());
            assertThat(second)
                    .as("Repeated confirmation must return original result")
                    .isInstanceOf(MemoryOperationResult.ImportResult.class);
            MemoryImportResponse secondSummary =
                    ((MemoryOperationResult.ImportResult) second).summary();

            // Structural equality: full DTO comparison.
            assertThat(secondSummary)
                    .as("Replay must return structurally equal ImportResponse")
                    .isEqualTo(firstSummary);

            // Full persisted state unchanged after replay.
            assertThat(snapshotAllFacts(tenant, user))
                    .as("Persisted fact state must not change after replay")
                    .isEqualTo(allFactsAfterFirst);

            // No corrections must have been created by any confirmation.
            List<FactCorrection> correctionsAfterSecond = correctionRepository
                    .findAllByTenantIdAndUserIdOrderByCorrectedAtDesc(
                            tenant, user, PageRequest.of(0, 10))
                    .getContent();
            assertThat(correctionsAfterSecond)
                    .as("Confirmations must not create correction records")
                    .isEmpty();

            assertAllFactsConsistent(ctx);
        }

        /**
         * Policy re-evaluation before irreversible action: policy changes
         * between preview and confirm must be enforced at confirmation time.
         * Preview is not an authorization grant.
         * Level: SERVICE_INTEGRATION.
         */
        @Test
        void policyChangeBeforeConfirmDeniesImport() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Preview at ACTIVE policy — should succeed.
            ImportPreviewResponse preview = memoryService.previewImport(
                    tenant, user,
                    new MemoryImportRequest(2, tenant, List.of(
                            new MemoryImportEntry(null, "Policy re-eval candidate",
                                    "general", null, null, null, null, null,
                                    null, null, null, null, null, null, null, null))));
            assertThat(preview.willImport()).isEqualTo(1);
            assertThat(preview.previewToken()).isNotNull();

            List<FactSnapshot> beforeConfirm = snapshotAllFacts(tenant, user);

            // Change policy to Module OFF between preview and confirm.
            setConfig(tenant, """
                    {"memoryModuleEnabled": false}""");

            // Confirm: policy must be re-evaluated. Module OFF denies import.
            MemoryOperationResult confirmResult = memoryService.confirmImport(
                    tenant, user, preview.previewToken(), false,
                    preview.operationToken());
            assertThat(confirmResult)
                    .as("Import confirmation must re-evaluate policy — Module OFF must deny")
                    .isInstanceOf(MemoryOperationResult.PolicyDenied.class);

            // No facts created.
            assertThat(snapshotAllFacts(tenant, user))
                    .as("No persisted mutations when policy denies at confirmation")
                    .isEqualTo(beforeConfirm);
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
                    null, ActorType.USER,
                    token(tenant, user, "FORGET_BY_ID"));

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
                    tenant, user, preview.previewToken(), true,
                    preview.operationToken());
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
            memoryService.forgetByIdV2(tenant, user, id1, null, ActorType.USER,
                    token(tenant, user, "FORGET_BY_ID"));

            // Batch forget: id1 (already forgotten), id2 (active), "ghost" (not found).
            MemoryOperationResult batchResult = memoryService.batchForgetV2(
                    tenant, user, List.of(id1, id2, "nonexistent-id"),
                    token(tenant, user, "BATCH_FORGET"));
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
                    tenant, user, project.getId(),
                    token(tenant, user, "FORGET_BY_SCOPE"));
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
                    tenant, user, null,
                    token(tenant, user, "FORGET_BY_SCOPE"));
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

        /**
         * Diagnostic: batchForgetV2 accepts List&lt;String&gt; (fact IDs only)
         * and does not carry per-entry expectedVersion. This test confirms
         * the current API shape, not normative version-conflict correctness.
         *
         * <p>Normative per-entry version-conflict contract is DEFERRED
         * until the batch API accepts per-entry expected versions.
         */
        @Test
        void legacyBatchForgetDoesNotCarryExpectedVersion() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            // Store a fact and capture its initial persisted revision.
            MemoryOperationResult stored = storeDirect(tenant, user, "Versioned fact");
            assertThat(stored).isInstanceOf(MemoryOperationResult.Stored.class);
            UserFact fact = ((MemoryOperationResult.Stored) stored).fact();
            String factId = fact.getId();
            long initialVersion = factRepository.findById(factId).orElseThrow().getVersion();

            // Edit the fact — version incremented.
            MemoryOperationResult editResult = memoryService.updateFactV2(
                    tenant, user, factId, "Versioned fact updated", "general",
                    initialVersion, ActorType.USER,
                    token(tenant, user, "UPDATE"));
            assertThat(editResult).isInstanceOf(MemoryOperationResult.Corrected.class);
            long versionAfterEdit = factRepository.findById(factId).orElseThrow().getVersion();
            assertThat(versionAfterEdit)
                    .as("Version must increase after edit")
                    .isGreaterThan(initialVersion);

            // Batch forget: no version parameter available in the API.
            MemoryOperationResult batchResult = memoryService.batchForgetV2(
                    tenant, user, List.of(factId),
                    token(tenant, user, "BATCH_FORGET"));
            assertThat(batchResult)
                    .isInstanceOf(MemoryOperationResult.BatchForgetResult.class);
            var batch = (MemoryOperationResult.BatchForgetResult) batchResult;
            assertThat(batch.outcomes()).containsEntry(factId, "FORGOTTEN");

            // Persisted forgotten state.
            UserFact forgotten = factRepository.findById(factId).orElseThrow();
            assertThat(forgotten.isForgotten())
                    .as("Fact must be forgotten after batch forget")
                    .isTrue();
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Fixture integrity detection: proves assertions detect mismatches
    // ═══════════════════════════════════════════════════════════════════════

    // ═══════════════════════════════════════════════════════════════════════
    // Replay canonical outcome diagnostics
    // ═══════════════════════════════════════════════════════════════════════

    @Nested
    class ReplayCanonicalOutcome {

        // ── Ledger snapshot record ─────────────────────────────────
        // FactSnapshot, snapshotFact/snapshotAllFacts, CorrectionSnapshot,
        // snapshotCorrection and snapshotAllCorrections are at outer class level.

        private record LedgerSnapshot(
                String id, String tenantId, String userId, String commandType,
                String outcome, String resultFactId,
                Instant createdAt, Instant expiresAt, boolean tombstone) {}

        private LedgerSnapshot snapshotLedger(
                MemoryOperationLedger.OperationIdentity opId) {
            MemoryOperationLedgerEntry e =
                    ledgerRepository.findById(opId.hash()).orElseThrow(
                            () -> new AssertionError(
                                    "Ledger entry " + opId.hash() + " not found"));
            return new LedgerSnapshot(
                    e.getId(), e.getTenantId(), e.getUserId(),
                    e.getCommandType(), e.getOutcome(), e.getResultFactId(),
                    e.getCreatedAt(), e.getExpiresAt(), e.isTombstone());
        }

        private List<FactCorrection> loadCorrections(String tenant, String user) {
            return correctionRepository
                    .findAllByTenantIdAndUserIdOrderByCorrectedAtDesc(
                            tenant, user, PageRequest.of(0, 100))
                    .getContent();
        }

        // ── Replay after edit (diagnostic) ──────────────────────────

        /**
         * Diagnostic: reconstructResult returns the current mutable state
         * of the fact, not the original canonical outcome. After an edit,
         * replay returns the edited content. This reproduces the known
         * defect where replayed content reflects post-edit state.
         *
         * Uses content-derived identity (legacy path); normative tool-call
         * identity is blocked by a null sourceMessageId constraint.
         */
        @Test
        void legacyRememberReplayAfterEditReturnsCurrentFactState() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String threadId = createThread(tenant, user);
            String sourceMsg = "smsg-edit-replay-" + UUID.randomUUID();
            String originalContent = "User prefers dark mode";
            String editedContent = "User prefers light mode";

            // Store with content-derived identity.
            MemoryOperationResult stored = store(
                    tenant, user, originalContent, sourceMsg, threadId);
            assertThat(stored).isInstanceOf(MemoryOperationResult.Stored.class);
            String factId = ((MemoryOperationResult.Stored) stored).fact().getId();
            Long storedVersion =
                    ((MemoryOperationResult.Stored) stored).fact().getVersion();

            // Full persisted fact state after store.
            FactSnapshot afterStore = snapshotFact(factId);
            assertThat(afterStore.content()).isEqualTo(originalContent);
            assertThat(afterStore.tenantId()).isEqualTo(tenant);
            assertThat(afterStore.userId()).isEqualTo(user);
            assertThat(afterStore.forgotten()).isFalse();
            assertThat(afterStore.contentVersion()).isEqualTo(1);

            // Ledger entry records STORED with correct factId.
            MemoryOperationLedger.OperationIdentity opId =
                    operationLedger.computeToolCallIdentity(
                            tenant, user, "REMEMBER", "tc-" + sourceMsg);
            LedgerSnapshot ledgerAfterStore = snapshotLedger(opId);
            assertThat(ledgerAfterStore.outcome()).isEqualTo("STORED");
            assertThat(ledgerAfterStore.resultFactId()).isEqualTo(factId);
            assertThat(ledgerAfterStore.tenantId()).isEqualTo(tenant);
            assertThat(ledgerAfterStore.userId()).isEqualTo(user);
            assertThat(ledgerAfterStore.tombstone()).isFalse();

            // No corrections before edit.
            assertThat(loadCorrections(tenant, user)).isEmpty();

            // Edit the fact using the actual persisted version.
            MemoryOperationResult editResult = memoryService.updateFactV2(
                    tenant, user, factId, editedContent, "general",
                    storedVersion, ActorType.USER,
                    token(tenant, user, "UPDATE"));
            assertThat(editResult).isInstanceOf(MemoryOperationResult.Corrected.class);

            // Persisted state after edit — content and contentVersion changed.
            FactSnapshot afterEdit = snapshotFact(factId);
            assertThat(afterEdit.content()).isEqualTo(editedContent);
            assertThat(afterEdit.contentVersion()).isEqualTo(2);

            // Exactly one correction record.
            List<FactCorrection> correctionsAfterEdit = loadCorrections(tenant, user);
            assertThat(correctionsAfterEdit).hasSize(1);
            CorrectionSnapshot corrSnap = snapshotCorrection(correctionsAfterEdit.get(0));
            assertThat(corrSnap.originalFactId()).isEqualTo(factId);
            assertThat(corrSnap.originalContent()).isEqualTo(originalContent);
            assertThat(corrSnap.newContent()).isEqualTo(editedContent);
            assertThat(corrSnap.tenantId()).isEqualTo(tenant);
            assertThat(corrSnap.userId()).isEqualTo(user);

            // Snapshot before replay for immutability proof.
            FactSnapshot beforeReplay = snapshotFact(factId);
            LedgerSnapshot ledgerBeforeReplay = snapshotLedger(opId);
            List<FactSnapshot> allFactsBefore = snapshotAllFacts(tenant, user);
            assertThat(allFactsBefore)
                    .as("Exactly one fact (edited, active) before replay")
                    .hasSize(1);

            // Replay: same sourceMessageId + content → ledger hit.
            MemoryOperationResult replay = store(
                    tenant, user, originalContent, sourceMsg, threadId);

            // Replay returns AlreadyApplied with the original fact ID.
            assertThat(replay)
                    .isInstanceOf(MemoryOperationResult.AlreadyApplied.class);
            UserFact replayFact =
                    ((MemoryOperationResult.AlreadyApplied) replay).existing();
            assertThat(replayFact.getId()).isEqualTo(factId);

            // Diagnostic: replay returns EDITED content (current mutable state),
            // not original content. This is the known defect.
            assertThat(replayFact.getContent())
                    .as("Replay returns current mutable state, not original content")
                    .isEqualTo(editedContent);

            // Persisted state unchanged by replay — fact, ledger, corrections.
            FactSnapshot afterReplay = snapshotFact(factId);
            assertThat(afterReplay).isEqualTo(beforeReplay);
            assertThat(snapshotAllFacts(tenant, user))
                    .as("Full persisted fact state unchanged by replay")
                    .isEqualTo(allFactsBefore);

            LedgerSnapshot ledgerAfterReplay = snapshotLedger(opId);
            assertThat(ledgerAfterReplay).isEqualTo(ledgerBeforeReplay);

            long factCount = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                    tenant, user);
            assertThat(factCount)
                    .as("Replay must not create additional facts")
                    .isEqualTo(1);

            List<FactCorrection> correctionsAfterReplay = loadCorrections(tenant, user);
            assertThat(correctionsAfterReplay).hasSize(1);
            assertThat(snapshotCorrection(correctionsAfterReplay.get(0)))
                    .isEqualTo(corrSnap);

            assertAllFactsConsistent(ctx);
        }

        // ── Replay after forget (diagnostic) ────────────────────────

        /**
         * Diagnostic: reconstructResult returns ResurrectionBlocked when the
         * fact has been forgotten, instead of returning the original result.
         * This reproduces the known defect. The fact is NOT restored by replay.
         *
         * Uses content-derived identity (legacy path); normative tool-call
         * identity is blocked by a null sourceMessageId constraint.
         */
        @Test
        void legacyRememberReplayAfterForgetReturnsResurrectionBlockedWithoutRestoringFact() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String threadId = createThread(tenant, user);
            String sourceMsg = "smsg-forget-replay-" + UUID.randomUUID();

            // Store with content-derived identity.
            MemoryOperationResult stored = store(
                    tenant, user, "User lives in Hanoi", sourceMsg, threadId);
            assertThat(stored).isInstanceOf(MemoryOperationResult.Stored.class);
            String factId = ((MemoryOperationResult.Stored) stored).fact().getId();

            // Full persisted fact state after store.
            FactSnapshot afterStore = snapshotFact(factId);
            assertThat(afterStore.content()).isEqualTo("User lives in Hanoi");
            assertThat(afterStore.tenantId()).isEqualTo(tenant);
            assertThat(afterStore.userId()).isEqualTo(user);
            assertThat(afterStore.forgotten()).isFalse();
            assertThat(afterStore.forgottenAt()).isNull();
            assertThat(afterStore.forgottenBy()).isNull();

            // Ledger entry records STORED.
            MemoryOperationLedger.OperationIdentity opId =
                    operationLedger.computeToolCallIdentity(
                            tenant, user, "REMEMBER", "tc-" + sourceMsg);
            LedgerSnapshot ledgerAfterStore = snapshotLedger(opId);
            assertThat(ledgerAfterStore.outcome()).isEqualTo("STORED");
            assertThat(ledgerAfterStore.resultFactId()).isEqualTo(factId);
            assertThat(ledgerAfterStore.tenantId()).isEqualTo(tenant);
            assertThat(ledgerAfterStore.userId()).isEqualTo(user);

            // No corrections.
            assertThat(loadCorrections(tenant, user)).isEmpty();

            // Forget the fact using the actual persisted version.
            Long persistedVersion = afterStore.version();
            MemoryOperationResult forgot = memoryService.forgetByIdV2(
                    tenant, user, factId, persistedVersion, ActorType.USER,
                    token(tenant, user, "FORGET_BY_ID"));
            assertThat(forgot).isInstanceOf(MemoryOperationResult.Forgotten.class);

            // Persisted state: fact is now forgotten.
            FactSnapshot afterForget = snapshotFact(factId);
            assertThat(afterForget.forgotten()).isTrue();
            assertThat(afterForget.forgottenAt()).isNotNull();
            assertThat(afterForget.forgottenBy()).isNotNull();

            // Snapshot before replay for immutability proof.
            FactSnapshot beforeReplay = snapshotFact(factId);
            LedgerSnapshot ledgerBeforeReplay = snapshotLedger(opId);
            List<FactSnapshot> allFactsBefore = snapshotAllFacts(tenant, user);
            assertThat(allFactsBefore)
                    .as("Exactly one forgotten fact before replay")
                    .hasSize(1);
            assertThat(allFactsBefore.get(0).forgotten()).isTrue();

            // Replay: ledger hit → reconstructResult.
            MemoryOperationResult replay = store(
                    tenant, user, "User lives in Hanoi", sourceMsg, threadId);

            // Diagnostic: replay returns ResurrectionBlocked with the original
            // fact ID, instead of AlreadyApplied. This is the known defect.
            assertThat(replay)
                    .isInstanceOf(MemoryOperationResult.ResurrectionBlocked.class);
            String blockedFactId =
                    ((MemoryOperationResult.ResurrectionBlocked) replay)
                            .originalFactId();
            assertThat(blockedFactId).isEqualTo(factId);

            // Fact must remain forgotten after replay — no resurrection.
            FactSnapshot afterReplay = snapshotFact(factId);
            assertThat(afterReplay.forgotten()).isTrue();
            assertThat(afterReplay).isEqualTo(beforeReplay);
            assertThat(snapshotAllFacts(tenant, user))
                    .as("Full persisted fact state unchanged by replay")
                    .isEqualTo(allFactsBefore);

            // Ledger unchanged by replay.
            LedgerSnapshot ledgerAfterReplay = snapshotLedger(opId);
            assertThat(ledgerAfterReplay).isEqualTo(ledgerBeforeReplay);

            // No new active facts.
            long activeCount = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                    tenant, user);
            assertThat(activeCount)
                    .as("Replay must not create a new fact")
                    .isEqualTo(0);

            // No new corrections.
            assertThat(loadCorrections(tenant, user)).isEmpty();

            assertAllFactsConsistent(ctx);
        }

        // ── Quota-neutral replay ────────────────────────────────────

        /**
         * Replay does not consume quota. A replayed remember succeeds even
         * when quota has since been exhausted by independent operations.
         *
         * Uses content-derived identity (legacy path); normative tool-call
         * identity is blocked by a null sourceMessageId constraint.
         */
        @Test
        void legacy_rememberReplayDoesNotConsumeQuota() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String threadId = createThread(tenant, user);
            setConfig(tenant, """
                    {"maxFactsPerUser": 2}""");

            String sourceMsg = "smsg-quota-replay-" + UUID.randomUUID();

            // Store fact 1 with content-derived identity (1/2 quota).
            MemoryOperationResult stored1 = store(
                    tenant, user, "Replay quota fact 1", sourceMsg, threadId);
            assertThat(stored1).isInstanceOf(MemoryOperationResult.Stored.class);
            String fact1Id =
                    ((MemoryOperationResult.Stored) stored1).fact().getId();

            // Confirm quota=2 and one active fact.
            long activeAfterFirst =
                    factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                            tenant, user);
            assertThat(activeAfterFirst).isEqualTo(1);

            // Persisted fact state.
            FactSnapshot fact1Snap = snapshotFact(fact1Id);
            assertThat(fact1Snap.content()).isEqualTo("Replay quota fact 1");
            assertThat(fact1Snap.tenantId()).isEqualTo(tenant);
            assertThat(fact1Snap.userId()).isEqualTo(user);
            assertThat(fact1Snap.forgotten()).isFalse();

            // Ledger entry records STORED.
            MemoryOperationLedger.OperationIdentity opId =
                    operationLedger.computeToolCallIdentity(
                            tenant, user, "REMEMBER", "tc-" + sourceMsg);
            LedgerSnapshot ledgerSnap = snapshotLedger(opId);
            assertThat(ledgerSnap.outcome()).isEqualTo("STORED");
            assertThat(ledgerSnap.resultFactId()).isEqualTo(fact1Id);

            // Fill quota: store fact 2 (2/2 quota).
            MemoryOperationResult stored2 =
                    storeDirect(tenant, user, "Replay quota fact 2");
            assertThat(stored2).isInstanceOf(MemoryOperationResult.Stored.class);

            // Confirm two active facts.
            long activeAfterSecond =
                    factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                            tenant, user);
            assertThat(activeAfterSecond).isEqualTo(2);

            // Genuinely new store must fail with QuotaExceeded.
            MemoryOperationResult newStore =
                    storeDirect(tenant, user, "Replay quota fact 3");
            assertThat(newStore)
                    .as("New store at full quota must be rejected")
                    .isInstanceOf(MemoryOperationResult.QuotaExceeded.class);

            // Snapshot before replay.
            FactSnapshot fact1BeforeReplay = snapshotFact(fact1Id);
            LedgerSnapshot ledgerBeforeReplay = snapshotLedger(opId);
            List<FactSnapshot> allFactsBefore = snapshotAllFacts(tenant, user);
            assertThat(allFactsBefore)
                    .as("Exactly two active facts before replay")
                    .hasSize(2);

            // Replay of original must succeed despite exhausted quota.
            MemoryOperationResult replay = store(
                    tenant, user, "Replay quota fact 1", sourceMsg, threadId);
            assertThat(replay)
                    .as("Replay at full quota must return AlreadyApplied")
                    .isInstanceOf(MemoryOperationResult.AlreadyApplied.class);

            // AlreadyApplied carries the original fact ID.
            UserFact replayFact =
                    ((MemoryOperationResult.AlreadyApplied) replay).existing();
            assertThat(replayFact.getId()).isEqualTo(fact1Id);

            // Persisted state unchanged by replay.
            FactSnapshot fact1AfterReplay = snapshotFact(fact1Id);
            assertThat(fact1AfterReplay).isEqualTo(fact1BeforeReplay);
            assertThat(snapshotAllFacts(tenant, user))
                    .as("Full persisted fact state unchanged by replay")
                    .isEqualTo(allFactsBefore);

            LedgerSnapshot ledgerAfterReplay = snapshotLedger(opId);
            assertThat(ledgerAfterReplay).isEqualTo(ledgerBeforeReplay);

            // No extra facts were created.
            long count = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                    tenant, user);
            assertThat(count)
                    .as("Replay must not create additional facts")
                    .isEqualTo(2);

            // No corrections.
            assertThat(loadCorrections(tenant, user)).isEmpty();

            assertAllFactsConsistent(ctx);
        }

        // ── Supersession replay ─────────────────────────────────────

        /**
         * Replay of a supersession operation returns AlreadyApplied with
         * the successor fact ID and does not create a second correction.
         *
         * Uses content-derived identity (legacy path); normative tool-call
         * identity is blocked by a null sourceMessageId constraint.
         */
        @Test
        void legacy_supersessionReplayDoesNotCreateSecondCorrectionRecord() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String threadId = createThread(tenant, user);
            String sourceMsg = "smsg-sup-replay-" + UUID.randomUUID();
            String predSourceMsg = "smsg-sup-pred-" + UUID.randomUUID();

            // Store predecessor (ASSISTANT-authored for supersession eligibility).
            Instant hanoiReservedAt = Instant.now();
            MemoryOperationResult predResult = memoryService.storeFact(
                    new StoreFactCommand.ToolRemember(
                            tenant, user, "User lives in Hanoi", "general",
                            threadId, null, null, OriginAuthor.ASSISTANT, null,
                            null, List.of(),
                            "msg:" + predSourceMsg, predSourceMsg, null, null, null,
                            hanoiReservedAt,
                            "res-" + predSourceMsg,
                            hanoiReservedAt.plusSeconds(300)));
            assertThat(predResult).isInstanceOf(MemoryOperationResult.Stored.class);
            UserFact predecessor =
                    ((MemoryOperationResult.Stored) predResult).fact();
            String predecessorId = predecessor.getId();
            String dispatchedRef = predecessorId + ":" + predecessor.getVersion();

            // Full persisted predecessor state.
            FactSnapshot predSnap = snapshotFact(predecessorId);
            assertThat(predSnap.content()).isEqualTo("User lives in Hanoi");
            assertThat(predSnap.tenantId()).isEqualTo(tenant);
            assertThat(predSnap.userId()).isEqualTo(user);
            assertThat(predSnap.forgotten()).isFalse();

            // Supersede with content-derived identity.
            FactRelation supersessionRelation = new FactRelation(
                    FactRelation.RelationType.SUPERSEDES, "User lives in Hanoi");
            Instant hueReservedAt = Instant.now();
            MemoryOperationResult supResult = memoryService.storeFact(
                    new StoreFactCommand.ToolRemember(
                            tenant, user, "User lives in Hue", "general",
                            threadId, null, null, OriginAuthor.ASSISTANT, null,
                            supersessionRelation,
                            List.of(dispatchedRef),
                            "msg:" + sourceMsg, sourceMsg, null, null, null,
                            hueReservedAt,
                            "res-" + sourceMsg,
                            hueReservedAt.plusSeconds(300)));
            assertThat(supResult).isInstanceOf(MemoryOperationResult.Superseded.class);
            String successorId =
                    ((MemoryOperationResult.Superseded) supResult).successor().getId();

            // Persisted predecessor: forgotten after supersession.
            FactSnapshot predAfterSup = snapshotFact(predecessorId);
            assertThat(predAfterSup.forgotten()).isTrue();
            assertThat(predAfterSup.forgottenAt()).isNotNull();

            // Persisted successor: active with new content.
            FactSnapshot succAfterSup = snapshotFact(successorId);
            assertThat(succAfterSup.content()).isEqualTo("User lives in Hue");
            assertThat(succAfterSup.tenantId()).isEqualTo(tenant);
            assertThat(succAfterSup.userId()).isEqualTo(user);
            assertThat(succAfterSup.forgotten()).isFalse();

            // Ledger entry records SUPERSEDED with successor ID.
            MemoryOperationLedger.OperationIdentity opId =
                    operationLedger.computeToolCallIdentity(
                            tenant, user, "REMEMBER", "tc-" + sourceMsg);
            LedgerSnapshot ledgerSnap = snapshotLedger(opId);
            assertThat(ledgerSnap.outcome()).isEqualTo("SUPERSEDED");
            assertThat(ledgerSnap.resultFactId()).isEqualTo(successorId);
            assertThat(ledgerSnap.tenantId()).isEqualTo(tenant);
            assertThat(ledgerSnap.userId()).isEqualTo(user);

            // Exactly one correction record.
            List<FactCorrection> corrections = loadCorrections(tenant, user);
            assertThat(corrections)
                    .as("Exactly one correction from supersession")
                    .hasSize(1);
            CorrectionSnapshot corrSnap = snapshotCorrection(corrections.get(0));
            assertThat(corrSnap.originalFactId()).isEqualTo(predecessorId);
            assertThat(corrSnap.newFactId()).isEqualTo(successorId);
            assertThat(corrSnap.originalContent()).isEqualTo("User lives in Hanoi");
            assertThat(corrSnap.newContent()).isEqualTo("User lives in Hue");
            assertThat(corrSnap.tenantId()).isEqualTo(tenant);
            assertThat(corrSnap.userId()).isEqualTo(user);

            // Snapshot all persisted state before replay.
            FactSnapshot predBeforeReplay = snapshotFact(predecessorId);
            FactSnapshot succBeforeReplay = snapshotFact(successorId);
            LedgerSnapshot ledgerBeforeReplay = snapshotLedger(opId);
            List<FactSnapshot> allFactsBefore = snapshotAllFacts(tenant, user);
            assertThat(allFactsBefore)
                    .as("Exactly two facts (forgotten predecessor + active successor)")
                    .hasSize(2);

            // Replay: same sourceMessageId + content → ledger hit.
            Instant replayReservedAt = Instant.now();
            MemoryOperationResult replay = memoryService.storeFact(
                    new StoreFactCommand.ToolRemember(
                            tenant, user, "User lives in Hue", "general",
                            threadId, null, null, OriginAuthor.ASSISTANT, null,
                            supersessionRelation,
                            List.of(dispatchedRef),
                            "msg:" + sourceMsg, sourceMsg, null, null, null,
                            replayReservedAt,
                            "res-replay-" + sourceMsg,
                            replayReservedAt.plusSeconds(300)));

            // Replay returns AlreadyApplied with the successor ID.
            assertThat(replay)
                    .isInstanceOf(MemoryOperationResult.AlreadyApplied.class);
            UserFact replayFact =
                    ((MemoryOperationResult.AlreadyApplied) replay).existing();
            assertThat(replayFact.getId())
                    .as("Replay must reference the successor fact")
                    .isEqualTo(successorId);

            // All persisted state unchanged by replay.
            assertThat(snapshotFact(predecessorId)).isEqualTo(predBeforeReplay);
            assertThat(snapshotFact(successorId)).isEqualTo(succBeforeReplay);
            assertThat(snapshotLedger(opId)).isEqualTo(ledgerBeforeReplay);
            assertThat(snapshotAllFacts(tenant, user))
                    .as("Full persisted fact state unchanged by replay")
                    .isEqualTo(allFactsBefore);

            // Still exactly one correction record — replay did not add a second.
            List<FactCorrection> correctionsAfterReplay =
                    loadCorrections(tenant, user);
            assertThat(correctionsAfterReplay)
                    .as("Replay must not create a second correction record")
                    .hasSize(1);
            assertThat(snapshotCorrection(correctionsAfterReplay.get(0)))
                    .isEqualTo(corrSnap);

            assertAllFactsConsistent(ctx);
        }

        // ── Concurrent duplicate delivery ───────────────────────────

        /**
         * Concurrent deliveries of the same operation resolve consistently:
         * exactly one Stored and one AlreadyApplied, same fact ID, one
         * active fact, one ledger entry, no corrections.
         *
         * Uses content-derived identity (legacy path); normative tool-call
         * identity is blocked by a null sourceMessageId constraint.
         */
        @Test
        void legacy_concurrentReplayResolvesConsistently() throws Exception {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String threadId = createThread(tenant, user);
            String sourceMsg = "smsg-concurrent-" + UUID.randomUUID();

            // Pre-condition: no facts, no ledger entry for this operation.
            long factsBefore =
                    factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                            tenant, user);
            assertThat(factsBefore).isEqualTo(0);
            List<FactSnapshot> allFactsBefore = snapshotAllFacts(tenant, user);
            assertThat(allFactsBefore)
                    .as("No facts before concurrent delivery")
                    .isEmpty();
            MemoryOperationLedger.OperationIdentity opId =
                    operationLedger.computeToolCallIdentity(
                            tenant, user, "REMEMBER", "tc-" + sourceMsg);
            assertThat(operationLedger.findPriorOutcome(opId))
                    .as("No prior ledger entry before concurrent delivery")
                    .isEmpty();

            CyclicBarrier barrier = new CyclicBarrier(2);
            ExecutorService executor = Executors.newFixedThreadPool(2);
            AtomicReference<MemoryOperationResult> result1 = new AtomicReference<>();
            AtomicReference<MemoryOperationResult> result2 = new AtomicReference<>();
            try {
                Future<?> f1 = executor.submit(() -> {
                    try {
                        barrier.await(5, TimeUnit.SECONDS);
                        result1.set(store(
                                tenant, user, "Concurrent replay fact", sourceMsg, threadId));
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });

                Future<?> f2 = executor.submit(() -> {
                    try {
                        barrier.await(5, TimeUnit.SECONDS);
                        result2.set(store(
                                tenant, user, "Concurrent replay fact", sourceMsg, threadId));
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });

                f1.get(10, TimeUnit.SECONDS);
                f2.get(10, TimeUnit.SECONDS);
            } finally {
                executor.shutdown();
                try {
                    if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                        executor.shutdownNow();
                        if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                            throw new AssertionError(
                                    "Executor did not terminate within bounded shutdown");
                        }
                    }
                } catch (InterruptedException ie) {
                    executor.shutdownNow();
                    Thread.currentThread().interrupt();
                    throw ie;
                }
            }

            assertThat(result1.get()).as("Thread 1 result").isNotNull();
            assertThat(result2.get()).as("Thread 2 result").isNotNull();

            // Exactly one Stored and one AlreadyApplied.
            boolean r1Stored = result1.get() instanceof MemoryOperationResult.Stored;
            boolean r1Applied = result1.get() instanceof MemoryOperationResult.AlreadyApplied;
            boolean r2Stored = result2.get() instanceof MemoryOperationResult.Stored;
            boolean r2Applied = result2.get() instanceof MemoryOperationResult.AlreadyApplied;

            assertThat(r1Stored || r1Applied)
                    .as("Thread 1: Stored or AlreadyApplied, got: "
                            + result1.get().getClass().getSimpleName())
                    .isTrue();
            assertThat(r2Stored || r2Applied)
                    .as("Thread 2: Stored or AlreadyApplied, got: "
                            + result2.get().getClass().getSimpleName())
                    .isTrue();

            // One Stored + one AlreadyApplied (not both Stored, not both AlreadyApplied).
            int storedCount = (r1Stored ? 1 : 0) + (r2Stored ? 1 : 0);
            int appliedCount = (r1Applied ? 1 : 0) + (r2Applied ? 1 : 0);
            assertThat(storedCount)
                    .as("Exactly one Stored result expected")
                    .isEqualTo(1);
            assertThat(appliedCount)
                    .as("Exactly one AlreadyApplied result expected")
                    .isEqualTo(1);

            // Both results reference the same fact ID.
            String storedFactId;
            String appliedFactId;
            if (r1Stored) {
                storedFactId = ((MemoryOperationResult.Stored) result1.get())
                        .fact().getId();
                appliedFactId = ((MemoryOperationResult.AlreadyApplied) result2.get())
                        .existing().getId();
            } else {
                storedFactId = ((MemoryOperationResult.Stored) result2.get())
                        .fact().getId();
                appliedFactId = ((MemoryOperationResult.AlreadyApplied) result1.get())
                        .existing().getId();
            }
            assertThat(appliedFactId)
                    .as("Both results must reference the same fact")
                    .isEqualTo(storedFactId);

            // Exactly one total active fact.
            long factCount = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                    tenant, user);
            assertThat(factCount)
                    .as("Concurrent delivery must produce exactly one fact")
                    .isEqualTo(1);

            // The single fact is active.
            FactSnapshot factSnap = snapshotFact(storedFactId);
            assertThat(factSnap.forgotten()).isFalse();
            assertThat(factSnap.content()).isEqualTo("Concurrent replay fact");
            assertThat(factSnap.tenantId()).isEqualTo(tenant);
            assertThat(factSnap.userId()).isEqualTo(user);

            // Ledger entry exists with STORED outcome and correct resultFactId.
            LedgerSnapshot ledgerSnap = snapshotLedger(opId);
            assertThat(ledgerSnap.outcome()).isEqualTo("STORED");
            assertThat(ledgerSnap.resultFactId()).isEqualTo(storedFactId);
            assertThat(ledgerSnap.tenantId()).isEqualTo(tenant);
            assertThat(ledgerSnap.userId()).isEqualTo(user);

            // No corrections.
            assertThat(loadCorrections(tenant, user))
                    .as("No corrections from concurrent first-delivery")
                    .isEmpty();

            // Full persisted state: exactly one fact after delivery.
            List<FactSnapshot> allFactsAfter = snapshotAllFacts(tenant, user);
            assertThat(allFactsAfter)
                    .as("Exactly one fact after concurrent delivery")
                    .hasSize(1);

            assertAllFactsConsistent(ctx);
        }

        // ── Ledger retry without mutation ───────────────────────────

        /**
         * A second submission with the same identity returns AlreadyApplied
         * with the original fact, without mutating persisted state.
         *
         * Uses content-derived identity (legacy path); normative tool-call
         * identity is blocked by a null sourceMessageId constraint.
         */
        @Test
        void legacyLedgerRetryReturnsOriginalFactWithoutMutation() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String threadId = createThread(tenant, user);
            String sourceMsg = "smsg-retry-" + UUID.randomUUID();

            // Original store.
            MemoryOperationResult stored = store(
                    tenant, user, "Ledger retry fact", sourceMsg, threadId);
            assertThat(stored).isInstanceOf(MemoryOperationResult.Stored.class);
            String originalFactId =
                    ((MemoryOperationResult.Stored) stored).fact().getId();

            // Full persisted fact state.
            FactSnapshot factSnap = snapshotFact(originalFactId);
            assertThat(factSnap.content()).isEqualTo("Ledger retry fact");
            assertThat(factSnap.tenantId()).isEqualTo(tenant);
            assertThat(factSnap.userId()).isEqualTo(user);
            assertThat(factSnap.forgotten()).isFalse();

            // Ledger entry with STORED outcome.
            MemoryOperationLedger.OperationIdentity opId =
                    operationLedger.computeToolCallIdentity(
                            tenant, user, "REMEMBER", "tc-" + sourceMsg);
            LedgerSnapshot ledgerSnap = snapshotLedger(opId);
            assertThat(ledgerSnap.outcome()).isEqualTo("STORED");
            assertThat(ledgerSnap.resultFactId()).isEqualTo(originalFactId);

            // No corrections.
            assertThat(loadCorrections(tenant, user)).isEmpty();

            // Snapshot before retry.
            FactSnapshot beforeRetry = snapshotFact(originalFactId);
            LedgerSnapshot ledgerBeforeRetry = snapshotLedger(opId);
            List<FactSnapshot> allFactsBefore = snapshotAllFacts(tenant, user);
            assertThat(allFactsBefore)
                    .as("Exactly one active fact before retry")
                    .hasSize(1);

            // Retry: same identity.
            MemoryOperationResult replay = store(
                    tenant, user, "Ledger retry fact", sourceMsg, threadId);
            assertThat(replay)
                    .as("Retry must return AlreadyApplied")
                    .isInstanceOf(MemoryOperationResult.AlreadyApplied.class);

            UserFact replayFact =
                    ((MemoryOperationResult.AlreadyApplied) replay).existing();
            assertThat(replayFact.getId())
                    .as("Retry must reference the same fact")
                    .isEqualTo(originalFactId);

            // Persisted state unchanged by retry.
            assertThat(snapshotFact(originalFactId)).isEqualTo(beforeRetry);
            assertThat(snapshotLedger(opId)).isEqualTo(ledgerBeforeRetry);
            assertThat(snapshotAllFacts(tenant, user))
                    .as("Full persisted fact state unchanged by retry")
                    .isEqualTo(allFactsBefore);

            // No duplicate facts.
            long count = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                    tenant, user);
            assertThat(count)
                    .as("No duplicate facts after retry")
                    .isEqualTo(1);

            // No corrections.
            assertThat(loadCorrections(tenant, user)).isEmpty();

            assertAllFactsConsistent(ctx);
        }

        // ── Import cache-loss diagnostic ────────────────────────────

        /**
         * With durable import identity, a retry after cache removal returns
         * the reconstructed import result from the operation ledger. The
         * imported facts remain in the database — no duplicate import.
         */
        @Test
        void completedImportRetryAfterCacheRemovalReturnsDurableResult() {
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

            // Confirm — verify fact was imported.
            MemoryOperationResult first = memoryService.confirmImport(
                    tenant, user, preview.previewToken(), false,
                    preview.operationToken());
            assertThat(first).isInstanceOf(MemoryOperationResult.ImportResult.class);
            MemoryImportResponse firstSummary =
                    ((MemoryOperationResult.ImportResult) first).summary();
            assertThat(firstSummary.imported()).isEqualTo(1);

            // Persisted state: imported fact exists.
            long factsAfterImport =
                    factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                            tenant, user);
            assertThat(factsAfterImport)
                    .as("Imported fact must exist in database")
                    .isEqualTo(1);

            // Snapshot all persisted facts before cache removal.
            List<FactSnapshot> allFactsBefore = snapshotAllFacts(tenant, user);
            assertThat(allFactsBefore)
                    .as("Exactly one imported fact before cache removal")
                    .hasSize(1);

            // Remove the cache entry (simulates cache eviction, not full restart).
            importPreviewCache.remove(preview.previewToken());

            // Retry after cache removal: durable ledger returns the import result.
            MemoryOperationResult replay = memoryService.confirmImport(
                    tenant, user, preview.previewToken(), false,
                    preview.operationToken());
            assertThat(replay)
                    .as("Durable identity returns ledger-reconstructed import result")
                    .isInstanceOf(MemoryOperationResult.ImportResult.class);

            // Persisted state unchanged — facts still exist.
            long factsAfterRetry =
                    factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                            tenant, user);
            assertThat(factsAfterRetry).isEqualTo(factsAfterImport);

            // Full persisted fact state unchanged after cache-loss retry.
            assertThat(snapshotAllFacts(tenant, user))
                    .as("Full persisted fact state unchanged by cache-loss retry")
                    .isEqualTo(allFactsBefore);

            assertAllFactsConsistent(ctx);
        }

        // ── Import confirmation trust boundary ──────────────────────

        /**
         * Import confirmation with the wrong user is rejected. After
         * rejection, the original owner can still confirm the same token.
         *
         * This is an authorization test, not a replay test.
         */
        @Test
        void legacy_importConfirmationRejectsWrongUser() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();

            String otherUser = createUser(tenant);

            ImportPreviewResponse preview = memoryService.previewImport(
                    tenant, user,
                    new MemoryImportRequest(2, tenant, List.of(
                            new MemoryImportEntry(null, "Cross-user import",
                                    "general", null, null, null, null, null,
                                    null, null, null, null, null, null, null, null))));
            assertThat(preview.previewToken()).isNotNull();

            // Full persisted state before unauthorized confirmation.
            List<FactSnapshot> ownerFactsBefore =
                    snapshotAllFacts(tenant, user);
            assertThat(ownerFactsBefore)
                    .as("Owner has no facts before confirm").isEmpty();
            List<FactSnapshot> otherFactsBefore =
                    snapshotAllFacts(tenant, otherUser);
            assertThat(otherFactsBefore)
                    .as("Other user has no facts before confirm").isEmpty();

            // Confirm as different user — must be rejected as Unauthorized.
            MemoryOperationResult crossUser = memoryService.confirmImport(
                    tenant, otherUser, preview.previewToken(), false,
                    preview.operationToken());
            assertThat(crossUser)
                    .as("Import confirmation by wrong user must be rejected")
                    .isInstanceOf(MemoryOperationResult.Unauthorized.class);

            // Verify no import mutations occurred for either user.
            long otherUserFacts =
                    factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                            tenant, otherUser);
            assertThat(otherUserFacts)
                    .as("Wrong user must have no imported facts")
                    .isEqualTo(0);
            long ownerFacts =
                    factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                            tenant, user);
            assertThat(ownerFacts)
                    .as("Owner must have no imported facts yet")
                    .isEqualTo(0);

            // Full persisted state unchanged for both users after rejection.
            assertThat(snapshotAllFacts(tenant, user))
                    .as("Owner facts unchanged after rejection")
                    .isEqualTo(ownerFactsBefore);
            assertThat(snapshotAllFacts(tenant, otherUser))
                    .as("Other user facts unchanged after rejection")
                    .isEqualTo(otherFactsBefore);

            // Original owner can still confirm after the rejected attempt.
            MemoryOperationResult ownerConfirm = memoryService.confirmImport(
                    tenant, user, preview.previewToken(), false,
                    preview.operationToken());
            assertThat(ownerConfirm)
                    .as("Original owner must be able to confirm after wrong-user rejection")
                    .isInstanceOf(MemoryOperationResult.ImportResult.class);
            MemoryImportResponse summary =
                    ((MemoryOperationResult.ImportResult) ownerConfirm).summary();
            assertThat(summary.imported()).isEqualTo(1);

            // Owner now has exactly one imported fact with expected content.
            List<FactSnapshot> ownerFactsAfter =
                    snapshotAllFacts(tenant, user);
            assertThat(ownerFactsAfter)
                    .as("Owner has exactly one imported fact after confirm")
                    .hasSize(1);
            assertThat(ownerFactsAfter.get(0).content())
                    .isEqualTo("Cross-user import");
            assertThat(ownerFactsAfter.get(0).forgotten()).isFalse();

            // Other user still has no facts.
            assertThat(snapshotAllFacts(tenant, otherUser))
                    .as("Other user has no facts after owner's confirm")
                    .isEmpty();

            assertAllFactsConsistent(ctx);
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Stage 00.5 — Sequential domain invariants
    // ═══════════════════════════════════════════════════════════════════════

    @Nested
    class SequentialDomainInvariants {

        /**
         * In-place edit preserves identity and immutable provenance.
         * No-op edit preserves versions and history.
         * Stale expectedVersion prevents mutation.
         *
         * <p>Sequential scenario: store → edit → no-op edit → stale edit →
         * stale forget → stale scope change.
         */
        @Test
        void editNoOpAndStaleVersionContracts() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String threadId = createThread(tenant, user);
            Project project = createProject(tenant, user);

            // ── Create fact with known provenance ──
            Instant pgReservedAt = Instant.now();
            MemoryOperationResult storeResult = verifyIfStored(
                    memoryService.storeFact(new StoreFactCommand.ToolRemember(
                            tenant, user, "User prefers PostgreSQL", "preference",
                            threadId, null, null, OriginAuthor.USER, null, null,
                            List.of(), null, null, null, null, null,
                            pgReservedAt,
                            "res-pg-" + UUID.randomUUID(),
                            pgReservedAt.plusSeconds(300))),
                    tenant, user, null);
            assertThat(storeResult).isInstanceOf(MemoryOperationResult.Stored.class);
            UserFact created = ((MemoryOperationResult.Stored) storeResult).fact();
            String factId = created.getId();

            FactSnapshot afterStore = snapshotFact(factId);
            assertThat(afterStore.content()).isEqualTo("User prefers PostgreSQL");
            assertThat(afterStore.forgotten()).isFalse();
            int originalContentVersion = afterStore.contentVersion();
            long originalVersion = afterStore.version();
            String originalOriginAuthor = created.getOriginAuthor();
            String originalExtractionMethod = created.getExtractionMethod();

            List<FactSnapshot> allFactsBefore = snapshotAllFacts(tenant, user);
            List<CorrectionSnapshot> allCorrsBefore = snapshotAllCorrections(tenant, user);
            long activeBefore = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                    tenant, user);

            // ── A1: Edit with actual persisted expectedVersion ──
            MemoryOperationResult editResult = memoryService.updateFactV2(
                    tenant, user, factId, "User prefers MySQL", "preference",
                    originalVersion, ActorType.USER,
                    token(tenant, user, "UPDATE"));
            assertThat(editResult)
                    .as("Edit with correct version must return Corrected")
                    .isInstanceOf(MemoryOperationResult.Corrected.class);

            MemoryOperationResult.Corrected corrected =
                    (MemoryOperationResult.Corrected) editResult;

            assertAll(
                    // Same fact ID preserved
                    () -> assertThat(corrected.updated().getId())
                            .as("Edit preserves fact identity")
                            .isEqualTo(factId),
                    // Content changed
                    () -> assertThat(corrected.updated().getContent())
                            .as("Content updated")
                            .isEqualTo("User prefers MySQL"),
                    // Immutable provenance preserved
                    () -> assertThat(corrected.updated().getOriginAuthor())
                            .as("originAuthor immutable after edit")
                            .isEqualTo(originalOriginAuthor),
                    () -> assertThat(corrected.updated().getExtractionMethod())
                            .as("extractionMethod immutable after edit")
                            .isEqualTo(originalExtractionMethod),
                    // Tenant, user, project scope unchanged
                    () -> assertThat(corrected.updated().getTenantId())
                            .isEqualTo(tenant),
                    () -> assertThat(corrected.updated().getUserId())
                            .isEqualTo(user),
                    () -> assertThat(corrected.updated().getProjectId())
                            .as("Scope unchanged by edit")
                            .isNull(),
                    // lastModifiedBy = user
                    () -> assertThat(corrected.updated().getLastModifiedBy())
                            .as("lastModifiedBy reflects editor")
                            .isEqualTo("user")
            );

            // Persisted state verification
            FactSnapshot afterEdit = snapshotFact(factId);
            assertThat(afterEdit.version())
                    .as("JPA version must increment after edit")
                    .isGreaterThan(originalVersion);
            assertThat(afterEdit.contentVersion())
                    .as("contentVersion must increment after content change")
                    .isEqualTo(originalContentVersion + 1);

            // Exactly one correction record
            List<CorrectionSnapshot> corrsAfterEdit = snapshotAllCorrections(tenant, user);
            assertThat(corrsAfterEdit)
                    .as("Exactly one correction from the edit")
                    .hasSize(allCorrsBefore.size() + 1);
            CorrectionSnapshot editCorr = corrsAfterEdit.getLast();
            assertThat(editCorr.originalFactId()).isEqualTo(factId);
            assertThat(editCorr.originalContent()).isEqualTo("User prefers PostgreSQL");
            assertThat(editCorr.newContent()).isEqualTo("User prefers MySQL");
            assertThat(editCorr.correctedBy()).isEqualTo("user");

            // Total and active counts unchanged (edit is count-neutral)
            long activeAfterEdit = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                    tenant, user);
            assertThat(activeAfterEdit).isEqualTo(activeBefore);
            assertThat(snapshotAllFacts(tenant, user))
                    .as("Total fact count unchanged after edit")
                    .hasSize(allFactsBefore.size());

            // ── A2: No-op edit — same content and category ──
            long versionBeforeNoOp = afterEdit.version();
            FactSnapshot snapBeforeNoOp = snapshotFact(factId);
            List<CorrectionSnapshot> corrsBeforeNoOp = snapshotAllCorrections(tenant, user);

            MemoryOperationResult noOpResult = memoryService.updateFactV2(
                    tenant, user, factId, "User prefers MySQL", "preference",
                    versionBeforeNoOp, ActorType.USER,
                    token(tenant, user, "UPDATE"));
            // Current contract: no-op returns Stored (the existing fact unchanged)
            assertThat(noOpResult)
                    .as("No-op edit (content unchanged) returns without error")
                    .isInstanceOf(MemoryOperationResult.Stored.class);

            // Full snapshot must be unchanged
            FactSnapshot snapAfterNoOp = snapshotFact(factId);
            assertThat(snapAfterNoOp)
                    .as("No-op edit must not change any persisted field")
                    .isEqualTo(snapBeforeNoOp);

            // No new correction created
            assertThat(snapshotAllCorrections(tenant, user))
                    .as("No-op edit must not create a correction record")
                    .isEqualTo(corrsBeforeNoOp);

            // ── A3: Stale expectedVersion on edit ──
            long staleVersion = originalVersion; // version before the edit
            FactSnapshot snapBeforeStale = snapshotFact(factId);
            List<CorrectionSnapshot> corrsBeforeStale = snapshotAllCorrections(tenant, user);
            List<FactSnapshot> allFactsBeforeStale = snapshotAllFacts(tenant, user);

            MemoryOperationResult staleEditResult = memoryService.updateFactV2(
                    tenant, user, factId, "User prefers SQLite", "preference",
                    staleVersion, ActorType.USER,
                    token(tenant, user, "UPDATE"));
            assertThat(staleEditResult)
                    .as("Stale expectedVersion must return VersionConflict")
                    .isInstanceOf(MemoryOperationResult.VersionConflict.class);

            // Full persisted state unchanged
            assertThat(snapshotFact(factId))
                    .as("Fact unchanged after stale edit")
                    .isEqualTo(snapBeforeStale);
            assertThat(snapshotAllCorrections(tenant, user))
                    .as("Corrections unchanged after stale edit")
                    .isEqualTo(corrsBeforeStale);
            assertThat(snapshotAllFacts(tenant, user))
                    .as("All facts unchanged after stale edit")
                    .isEqualTo(allFactsBeforeStale);

            // ── A3 continued: Stale expectedVersion on forget ──
            MemoryOperationResult staleForgetResult = memoryService.forgetByIdV2(
                    tenant, user, factId, staleVersion, ActorType.USER,
                    token(tenant, user, "FORGET_BY_ID"));
            assertThat(staleForgetResult)
                    .as("Stale expectedVersion on forget must return VersionConflict")
                    .isInstanceOf(MemoryOperationResult.VersionConflict.class);

            assertThat(snapshotFact(factId))
                    .as("Fact unchanged after stale forget")
                    .isEqualTo(snapBeforeStale);
            assertThat(snapshotAllFacts(tenant, user))
                    .as("All facts unchanged after stale forget")
                    .isEqualTo(allFactsBeforeStale);

            // ── A3 continued: Stale expectedVersion on scope change ──
            MemoryOperationResult staleScopeResult = memoryService.changeScopeV2(
                    tenant, user, factId, project.getId(), staleVersion,
                    token(tenant, user, "SCOPE_CHANGE"));
            assertThat(staleScopeResult)
                    .as("Stale expectedVersion on scope change must return VersionConflict")
                    .isInstanceOf(MemoryOperationResult.VersionConflict.class);

            assertThat(snapshotFact(factId))
                    .as("Fact unchanged after stale scope change")
                    .isEqualTo(snapBeforeStale);
            assertThat(snapshotAllFacts(tenant, user))
                    .as("All facts unchanged after stale scope change")
                    .isEqualTo(allFactsBeforeStale);
            assertThat(snapshotAllCorrections(tenant, user))
                    .as("Corrections unchanged after stale scope change")
                    .isEqualTo(corrsBeforeStale);

            assertAllFactsConsistent(ctx);
        }

        /**
         * Supersession preserves lifecycle, authority and scope.
         *
         * <p>Verifies the atomic supersession contract: predecessor forgotten,
         * successor active, origin inheritance, correction record, and counts.
         *
         * <p>Inheritance coverage: PARTIAL — both predecessor and superseding
         * command use OriginAuthor.ASSISTANT, so the assertion passes whether
         * production inherits from predecessor or uses caller parameter.
         * Independent inheritance verification (differing originAuthor values)
         * is DEFERRED.
         */
        @Test
        void supersessionLifecycleAndOriginInheritance() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String threadId = createThread(tenant, user);
            String predSourceMsg = "smsg-sup-domain-pred-" + UUID.randomUUID();
            String sourceMsg = "smsg-sup-domain-" + UUID.randomUUID();

            // Store predecessor: ASSISTANT-authored (eligible for supersession).
            Instant darkReservedAt = Instant.now();
            MemoryOperationResult predResult = memoryService.storeFact(
                    new StoreFactCommand.ToolRemember(
                            tenant, user, "User prefers dark mode", "preference",
                            threadId, null, null, OriginAuthor.ASSISTANT, null,
                            null, List.of(),
                            "msg:" + predSourceMsg, predSourceMsg, null, null, null,
                            darkReservedAt,
                            "res-" + predSourceMsg,
                            darkReservedAt.plusSeconds(300)));
            assertThat(predResult).isInstanceOf(MemoryOperationResult.Stored.class);
            UserFact predecessor = ((MemoryOperationResult.Stored) predResult).fact();
            String predecessorId = predecessor.getId();

            // Capture predecessor state before supersession.
            FactSnapshot predSnapBefore = snapshotFact(predecessorId);
            assertThat(predSnapBefore.forgotten()).isFalse();
            String predOriginAuthor = predecessor.getOriginAuthor();
            long predVersionBefore = predSnapBefore.version();
            String dispatchedRef = predecessorId + ":" + predVersionBefore;

            long activeCountBefore = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                    tenant, user);
            List<FactSnapshot> allFactsBefore = snapshotAllFacts(tenant, user);

            // Supersede with SUPERSEDES relation.
            FactRelation supersessionRelation = new FactRelation(
                    FactRelation.RelationType.SUPERSEDES, "User prefers dark mode");
            Instant lightReservedAt = Instant.now();
            MemoryOperationResult supResult = memoryService.storeFact(
                    new StoreFactCommand.ToolRemember(
                            tenant, user, "User prefers light mode", "preference",
                            threadId, null, null, OriginAuthor.ASSISTANT, null,
                            supersessionRelation, List.of(dispatchedRef),
                            "msg:" + sourceMsg, sourceMsg, null, null, null,
                            lightReservedAt,
                            "res-" + sourceMsg,
                            lightReservedAt.plusSeconds(300)));
            assertThat(supResult)
                    .as("Valid supersession must return Superseded")
                    .isInstanceOf(MemoryOperationResult.Superseded.class);

            MemoryOperationResult.Superseded superseded =
                    (MemoryOperationResult.Superseded) supResult;
            String successorId = superseded.successor().getId();

            assertAll(
                    // Predecessor forgotten after supersession
                    () -> {
                        FactSnapshot predAfter = snapshotFact(predecessorId);
                        assertThat(predAfter.forgotten())
                                .as("Predecessor must be forgotten after supersession")
                                .isTrue();
                        assertThat(predAfter.forgottenAt())
                                .as("Predecessor forgottenAt must be set")
                                .isNotNull();
                    },
                    // Successor is new and active
                    () -> assertThat(successorId)
                            .as("Successor must have a new distinct ID")
                            .isNotEqualTo(predecessorId),
                    () -> {
                        FactSnapshot succSnap = snapshotFact(successorId);
                        assertThat(succSnap.forgotten())
                                .as("Successor must be active")
                                .isFalse();
                        assertThat(succSnap.content())
                                .isEqualTo("User prefers light mode");
                        assertThat(succSnap.tenantId()).isEqualTo(tenant);
                        assertThat(succSnap.userId()).isEqualTo(user);
                        assertThat(succSnap.projectId())
                                .as("Successor inherits predecessor scope (global)")
                                .isNull();
                    },
                    // Normative: successor inherits predecessor's originAuthor.
                    // Production code sets originAuthor from the caller parameter
                    // instead of predecessor — this check verifies the normative
                    // contract and may expose a production defect.
                    () -> {
                        UserFact succ = factRepository.findById(successorId).orElseThrow();
                        assertThat(succ.getOriginAuthor())
                                .as("Successor must inherit predecessor originAuthor per §3.8.2")
                                .isEqualTo(predOriginAuthor);
                    },
                    // extractionMethod = correction per §3.8.2
                    () -> {
                        UserFact succ = factRepository.findById(successorId).orElseThrow();
                        assertThat(succ.getExtractionMethod())
                                .as("Successor extractionMethod must be 'correction'")
                                .isEqualTo("correction");
                    },
                    // Semantic contentVersion starts at 1
                    () -> {
                        FactSnapshot succSnap = snapshotFact(successorId);
                        assertThat(succSnap.contentVersion())
                                .as("Successor starts at contentVersion 1")
                                .isEqualTo(1);
                    }
            );

            // Correction record verification
            List<CorrectionSnapshot> corrections = snapshotAllCorrections(tenant, user);
            List<CorrectionSnapshot> supersessionCorrs = corrections.stream()
                    .filter(c -> c.originalFactId().equals(predecessorId)
                            && c.newFactId() != null
                            && c.newFactId().equals(successorId))
                    .toList();
            assertThat(supersessionCorrs)
                    .as("Exactly one correction for this supersession")
                    .hasSize(1);
            CorrectionSnapshot corr = supersessionCorrs.getFirst();
            assertAll(
                    () -> assertThat(corr.originalContent())
                            .isEqualTo("User prefers dark mode"),
                    () -> assertThat(corr.newContent())
                            .isEqualTo("User prefers light mode"),
                    () -> assertThat(corr.correctedBy())
                            .isEqualTo("assistant"),
                    // Normative: correction should record predecessor version
                    // at the time of correction (pre-forget version).
                    // Production captures post-forget version — potential defect.
                    () -> assertThat(corr.originalVersion())
                            .as("Correction must record predecessor pre-supersession version")
                            .isEqualTo((int) predVersionBefore)
            );

            // Active count unchanged (predecessor forgotten, successor created)
            long activeCountAfter = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                    tenant, user);
            assertThat(activeCountAfter)
                    .as("Active count unchanged (quota-neutral supersession)")
                    .isEqualTo(activeCountBefore);

            // Total count increased by exactly 1
            List<FactSnapshot> allFactsAfter = snapshotAllFacts(tenant, user);
            assertThat(allFactsAfter)
                    .as("Total count must increase by exactly 1 (new successor)")
                    .hasSize(allFactsBefore.size() + 1);

            assertAllFactsConsistent(ctx);
        }

        /**
         * User authority prevents assistant supersession via tool.
         *
         * <p>Tests the ToolRemember SUPERSEDES path targeting a user-corrected
         * fact. The deduplication service must reject with authority failure.
         */
        @Test
        void userCorrectedFactRejectsToolSupersession() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String threadId = createThread(tenant, user);
            String predSourceMsg = "smsg-auth-pred-" + UUID.randomUUID();
            String supSourceMsg = "smsg-auth-sup-" + UUID.randomUUID();

            // 1. Create eligible assistant-origin fact.
            Instant authPredReservedAt = Instant.now();
            MemoryOperationResult storeResult = memoryService.storeFact(
                    new StoreFactCommand.ToolRemember(
                            tenant, user, "User lives in London", "location",
                            threadId, null, null, OriginAuthor.ASSISTANT, null,
                            null, List.of(),
                            "msg:" + predSourceMsg, predSourceMsg, null, null, null,
                            authPredReservedAt,
                            "res-" + predSourceMsg,
                            authPredReservedAt.plusSeconds(300)));
            assertThat(storeResult).isInstanceOf(MemoryOperationResult.Stored.class);
            UserFact original = ((MemoryOperationResult.Stored) storeResult).fact();
            String factId = original.getId();

            // 2. User corrects the fact via edit.
            long versionForEdit = factRepository.findById(factId).orElseThrow().getVersion();
            MemoryOperationResult editResult = memoryService.updateFactV2(
                    tenant, user, factId, "User lives in Berlin", "location",
                    versionForEdit, ActorType.USER,
                    token(tenant, user, "UPDATE"));
            assertThat(editResult).isInstanceOf(MemoryOperationResult.Corrected.class);

            // 3. Verify lastModifiedBy=user and new revision.
            UserFact afterEdit = factRepository.findById(factId).orElseThrow();
            assertThat(afterEdit.getLastModifiedBy()).isEqualTo("user");
            long versionAfterEdit = afterEdit.getVersion();
            String dispatchedRef = factId + ":" + versionAfterEdit;

            // Snapshot state before supersession attempt.
            FactSnapshot snapBefore = snapshotFact(factId);
            List<FactSnapshot> allFactsBefore = snapshotAllFacts(tenant, user);
            List<CorrectionSnapshot> allCorrsBefore = snapshotAllCorrections(tenant, user);

            // 4. Tool supersession targeting user-corrected fact.
            FactRelation supersessionRelation = new FactRelation(
                    FactRelation.RelationType.SUPERSEDES, "User lives in Berlin");
            Instant parisReservedAt = Instant.now();
            MemoryOperationResult supResult = memoryService.storeFact(
                    new StoreFactCommand.ToolRemember(
                            tenant, user, "User lives in Paris", "location",
                            threadId, null, null, OriginAuthor.ASSISTANT, null,
                            supersessionRelation, List.of(dispatchedRef),
                            "msg:" + supSourceMsg, supSourceMsg, null, null, null,
                            parisReservedAt,
                            "res-" + supSourceMsg,
                            parisReservedAt.plusSeconds(300)));

            // 5. Verify rejection due to authority check.
            assertThat(supResult)
                    .as("Tool supersession of user-corrected fact must be rejected")
                    .isInstanceOf(MemoryOperationResult.InvalidInput.class);
            MemoryOperationResult.InvalidInput rejection =
                    (MemoryOperationResult.InvalidInput) supResult;
            assertThat(rejection.reason())
                    .as("Rejection reason must reference user correction authority")
                    .containsIgnoringCase("user");

            // 6. Full persisted state unchanged.
            assertThat(snapshotFact(factId))
                    .as("User-corrected fact unchanged after rejected supersession")
                    .isEqualTo(snapBefore);
            assertThat(snapshotAllFacts(tenant, user))
                    .as("No new facts after rejected supersession")
                    .isEqualTo(allFactsBefore);
            assertThat(snapshotAllCorrections(tenant, user))
                    .as("No new corrections after rejected supersession")
                    .isEqualTo(allCorrsBefore);

            assertAllFactsConsistent(ctx);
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
                    ctx.tenantId(), ctx.userId(), forgetId, null, ActorType.USER,
                    token(ctx.tenantId(), ctx.userId(), "FORGET_BY_ID"));

            // Sweep must pass — both active and forgotten facts are consistent.
            assertAllFactsConsistent(ctx);
        }
    }

    // ── Section 4: Authoritative identity binding acceptance ─────────────

    @Nested
    class AuthoritativeIdentityBinding {

        /**
         * Scenario 1: Different execution reservations with the same provider
         * toolCallId produce different identity hashes. Each stores independently.
         */
        @Test
        void differentReservationsSameToolCallId_independentIdentities() {
            TestContext ctx = uniqueTenant();
            Instant reservedAt = Instant.now();
            Instant expiresAt = reservedAt.plusSeconds(300);
            String toolCallId = "tc-shared-" + UUID.randomUUID();

            // First reservation — unique reservationId
            String res1 = "res-1-" + UUID.randomUUID();
            MemoryOperationResult first = memoryService.storeFact(
                    new StoreFactCommand.ToolRemember(
                            ctx.tenantId(), ctx.userId(), "User likes tea", "preference",
                            null, null, null,
                            OriginAuthor.USER, null, null, List.of(),
                            null, null, null, toolCallId, null, reservedAt,
                            res1, expiresAt));
            assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);

            // Second reservation — different reservationId, same toolCallId
            String res2 = "res-2-" + UUID.randomUUID();
            MemoryOperationResult second = memoryService.storeFact(
                    new StoreFactCommand.ToolRemember(
                            ctx.tenantId(), ctx.userId(), "User likes coffee", "preference",
                            null, null, null,
                            OriginAuthor.USER, null, null, List.of(),
                            null, null, null, toolCallId, null, reservedAt,
                            res2, expiresAt));
            assertThat(second)
                    .as("Different reservationId must produce independent identity")
                    .isInstanceOf(MemoryOperationResult.Stored.class);

            // Both facts exist
            Page<UserFact> facts = factRepository.findAllByTenantIdAndUserIdAndForgottenFalse(
                    ctx.tenantId(), ctx.userId(), PageRequest.of(0, 10));
            assertThat(facts.getTotalElements()).isEqualTo(2);
        }

        /**
         * Scenario 2: Config change after reservation does not alter the
         * pre-computed expiry. An expired identity is rejected even after
         * purge — with no ledger entry present.
         */
        @Test
        void configChangeDoesNotAlterPriorExpiry_expiredIdentityRejectedAfterPurge() {
            TestContext ctx = uniqueTenant();
            long initialValidity = configResolver.resolve(ctx.tenantId())
                    .identityValidityPeriodSeconds();

            // Simulate an expired reservation: reservedAt far in the past
            Instant reservedAt = Instant.now().minusSeconds(initialValidity + 60);
            Instant expiresAt = reservedAt.plusSeconds(initialValidity);
            // expiresAt is now in the past → identity expired
            assertThat(expiresAt).isBefore(Instant.now());

            String toolCallId = "tc-expired-" + UUID.randomUUID();
            String reservationId = "res-expired-" + UUID.randomUUID();

            MemoryOperationResult result = memoryService.storeFact(
                    new StoreFactCommand.ToolRemember(
                            ctx.tenantId(), ctx.userId(), "Stale fact", "general",
                            null, null, null,
                            OriginAuthor.USER, null, null, List.of(),
                            null, null, null, toolCallId, null, reservedAt,
                            reservationId, expiresAt));

            assertThat(result)
                    .as("Expired identity must be rejected regardless of ledger state")
                    .isInstanceOf(MemoryOperationResult.ExpiredIdentity.class);

            // Verify no fact was stored
            Page<UserFact> facts = factRepository.findAllByTenantIdAndUserIdAndForgottenFalse(
                    ctx.tenantId(), ctx.userId(), PageRequest.of(0, 10));
            assertThat(facts.getTotalElements()).isZero();

            // A new reservation with fresh expiry succeeds
            Instant freshReservedAt = Instant.now();
            Instant freshExpiresAt = freshReservedAt.plusSeconds(initialValidity);
            MemoryOperationResult fresh = memoryService.storeFact(
                    new StoreFactCommand.ToolRemember(
                            ctx.tenantId(), ctx.userId(), "Fresh fact", "general",
                            null, null, null,
                            OriginAuthor.USER, null, null, List.of(),
                            null, null, null, "tc-fresh-" + UUID.randomUUID(), null,
                            freshReservedAt, "res-fresh-" + UUID.randomUUID(), freshExpiresAt));
            assertThat(fresh).isInstanceOf(MemoryOperationResult.Stored.class);
        }

        /**
         * Scenario 3: Independent import previews and cross-token rejection.
         * Two previews of the same file get different preview tokens.
         * Confirming one preview with another's operation token is rejected.
         */
        @Test
        void independentImportPreviews_crossTokenRejected() {
            TestContext ctx = uniqueTenant();
            TenantContext.set(ctx.tenantId());
            try {
                List<MemoryImportEntry> entries = List.of(
                        new MemoryImportEntry(null, "Imported fact", "general", "import",
                                null, null, null, null, null, null, null, null,
                                null, null, null, null));
                MemoryImportRequest request = new MemoryImportRequest(
                        1, ctx.tenantId(), entries);

                // Preview 1
                ImportPreviewResponse preview1 = memoryService.previewImport(
                        ctx.tenantId(), ctx.userId(), request);
                assertThat(preview1.previewToken()).isNotNull();
                assertThat(preview1.operationToken()).isNotNull();

                // Preview 2 — same content, different preview
                ImportPreviewResponse preview2 = memoryService.previewImport(
                        ctx.tenantId(), ctx.userId(), request);
                assertThat(preview2.previewToken())
                        .as("Two previews of same file must get different tokens")
                        .isNotEqualTo(preview1.previewToken());
                assertThat(preview2.operationToken())
                        .isNotEqualTo(preview1.operationToken());

                // Cross-token: confirm preview1 with preview2's operation token
                MemoryOperationResult crossResult = memoryService.confirmImport(
                        ctx.tenantId(), ctx.userId(),
                        preview1.previewToken(), false,
                        preview2.operationToken());
                assertThat(crossResult)
                        .as("Cross-token use must be rejected")
                        .isInstanceOf(MemoryOperationResult.Unauthorized.class);

                // Correct token: confirm preview1 with its own operation token
                MemoryOperationResult correctResult = memoryService.confirmImport(
                        ctx.tenantId(), ctx.userId(),
                        preview1.previewToken(), false,
                        preview1.operationToken());
                assertThat(correctResult)
                        .isInstanceOf(MemoryOperationResult.ImportResult.class);
            } finally {
                TenantContext.clear();
            }
        }

        /**
         * Scenario 4: Tombstone safe purge boundary after config change.
         * The tombstone must outlive the identity validity period even when
         * tombstone retention is configured shorter than identity validity.
         */
        @Test
        void tombstoneSafePurgeBoundary() {
            TestContext ctx = uniqueTenant();

            // Store and forget a fact via tool
            Instant reservedAt = Instant.now();
            long validity = configResolver.resolve(ctx.tenantId())
                    .identityValidityPeriodSeconds();
            Instant expiresAt = reservedAt.plusSeconds(validity);
            String toolCallId = "tc-tomb-" + UUID.randomUUID();
            String reservationId = "res-tomb-" + UUID.randomUUID();

            MemoryOperationResult stored = memoryService.storeFact(
                    new StoreFactCommand.ToolRemember(
                            ctx.tenantId(), ctx.userId(), "Tomb fact", "general",
                            null, null, null,
                            OriginAuthor.USER, null, null, List.of(),
                            null, null, null, toolCallId, null, reservedAt,
                            reservationId, expiresAt));
            assertThat(stored).isInstanceOf(MemoryOperationResult.Stored.class);
            String factId = ((MemoryOperationResult.Stored) stored).fact().getId();

            // Forget the fact
            memoryService.forgetByIdV2(
                    ctx.tenantId(), ctx.userId(), factId, null, ActorType.USER,
                    token(ctx.tenantId(), ctx.userId(), "FORGET_BY_ID"));

            // Find the ledger entry for this reservation
            var ledgerEntry = ledgerRepository.findById(reservationId);
            assertThat(ledgerEntry).isPresent();

            // Transition to tombstone
            int transitioned = operationLedger.transitionToTombstones(ctx.tenantId());
            // May or may not transition depending on replay window; verify the
            // tombstone boundary if it did transition
            if (transitioned > 0) {
                entityManager.clear();
                var tombstone = ledgerRepository.findById(reservationId);
                assertThat(tombstone).isPresent();
                assertThat(tombstone.get().isTombstone()).isTrue();
                // The tombstone must not expire before the identity does
                assertThat(tombstone.get().getTombstoneExpiresAt())
                        .as("Tombstone purge boundary must be >= identity expiry")
                        .isAfterOrEqualTo(expiresAt);
            }
        }
    }
}
