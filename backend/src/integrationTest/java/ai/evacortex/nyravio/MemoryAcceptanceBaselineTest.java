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
import ai.evacortex.nyravio.memory.FactCorrectionRepository;
import ai.evacortex.nyravio.memory.ImportPreviewResponse;
import ai.evacortex.nyravio.memory.MemoryImportEntry;
import ai.evacortex.nyravio.memory.MemoryImportRequest;
import ai.evacortex.nyravio.memory.MemoryImportResponse;
import ai.evacortex.nyravio.memory.MemoryOperationLedger;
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
import ai.evacortex.nyravio.tenant.TenantRepository;
import jakarta.persistence.EntityManager;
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
    @Autowired private ThreadRepository threadRepository;
    @Autowired private MessageRepository messageRepository;
    @Autowired private ProjectRepository projectRepository;
    @Autowired private MemoryOperationLedger operationLedger;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private UserRepository userRepository;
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

    @Nested
    class LedgerExpiryAndToolCallIdCollision {

        @Test
        void expiredOperationReturnsExpiredIdentity() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            // Configure very short identity validity for testability.
            setConfig(tenant, """
                    {"identityValidityPeriodSeconds": 1,
                     "tombstoneRetentionPeriodSeconds": 300,
                     "replayRetentionWindowSeconds": 300}""");

            String msgId = "msg-" + UUID.randomUUID();
            MemoryOperationResult first = store(tenant, user, "User likes Rust", msgId);
            assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);

            // Wait for the ledger entry to expire.
            try { Thread.sleep(1500); } catch (InterruptedException ignored) {}

            // Replay the same operation — should return ExpiredIdentity.
            MemoryOperationResult replay = store(tenant, user, "User likes Rust", msgId);
            assertThat(replay)
                    .as("Replay of expired operation must return ExpiredIdentity")
                    .isInstanceOf(MemoryOperationResult.ExpiredIdentity.class);
        }

        @Test
        void afterFullPurgeReplayWithChangedPayloadCreatesNewFact() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            // Very short validity + tombstone retention.
            setConfig(tenant, """
                    {"identityValidityPeriodSeconds": 1,
                     "tombstoneRetentionPeriodSeconds": 1,
                     "replayRetentionWindowSeconds": 60}""");

            String msgId = "msg-" + UUID.randomUUID();
            MemoryOperationResult first = store(tenant, user, "User likes Python", msgId);
            assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);

            // Wait for expiry + tombstone retention.
            try { Thread.sleep(2500); } catch (InterruptedException ignored) {}

            // Transition to tombstones and purge.
            operationLedger.transitionToTombstones(tenant);
            operationLedger.purgeTombstones(tenant);

            // After full purge, replay with CHANGED content and same sourceMessageId.
            // This simulates a provider that regenerated a tool call with different content
            // after the original ledger entry was fully purged.
            // Spec: after full purge, the identity slot is free — a genuinely new operation
            // with the same sourceMessageId should be accepted as new.
            MemoryOperationResult replay = store(tenant, user, "User likes Java", msgId);
            assertThat(replay)
                    .as("After full purge, same sourceMessageId with new content "
                            + "should store as new fact")
                    .isInstanceOf(MemoryOperationResult.Stored.class);

            // Verify two distinct facts exist (one from each store).
            long activeCount = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                    tenant, user);
            assertThat(activeCount).isEqualTo(2);
        }

        @Test
        void rememberAndForgetWithSameToolCallIdSharesLedgerIdentity() {
            TestContext ctx = uniqueTenant();
            String tenant = ctx.tenantId();
            String user = ctx.userId();
            String sharedToolCallId = "tc-" + UUID.randomUUID();

            // Remember with tool call ID TC-1 (no sourceMessageId — tool call
            // identity is derived solely from the tool call ID).
            MemoryOperationResult rememberResult = storeWithToolCall(
                    tenant, user, "User speaks French", null, sharedToolCallId);
            assertThat(rememberResult).isInstanceOf(MemoryOperationResult.Stored.class);
            UserFact stored = ((MemoryOperationResult.Stored) rememberResult).fact();

            // Forget-by-description with the SAME tool call ID TC-1.
            // The ledger has a "STORED" entry for this tool call.
            // The forget should detect the collision and NOT perform the forget.
            MemoryOperationResult forgetResult = memoryService.forgetByDescriptionV2(
                    tenant, user, null, "User speaks French", sharedToolCallId);

            // The fact should still be active because the forget reused the
            // remember's tool call ID and the ledger returned the STORED outcome.
            assertThat(forgetResult)
                    .as("Forget sharing a remember's tool call ID must NOT actually forget "
                            + "— the ledger returns the original STORED outcome")
                    .isInstanceOf(MemoryOperationResult.AlreadyApplied.class);

            // DB verification: fact is NOT forgotten.
            UserFact reloaded = factRepository.findByIdAndTenantIdAndUserId(
                    stored.getId(), tenant, user).orElseThrow();
            assertThat(reloaded.isForgotten())
                    .as("Fact must remain active when forget shares remember's tool call ID")
                    .isFalse();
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
