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
import ai.evacortex.nyravio.memory.ActorType;
import ai.evacortex.nyravio.memory.ExtractionMethod;
import ai.evacortex.nyravio.memory.MemoryExportResponse;
import ai.evacortex.nyravio.memory.MemoryImportEntry;
import ai.evacortex.nyravio.memory.MemoryImportRequest;
import ai.evacortex.nyravio.memory.MemoryImportResponse;
import ai.evacortex.nyravio.memory.MemoryOperationResult;
import ai.evacortex.nyravio.memory.OriginAuthor;
import ai.evacortex.nyravio.memory.PersonalMemoryService;
import ai.evacortex.nyravio.memory.StoreFactCommand;
import ai.evacortex.nyravio.memory.UserFact;
import ai.evacortex.nyravio.memory.UserFactRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Integration tests for memory operation idempotency and concurrency against
 * real PostgreSQL. No {@code @Transactional} on test methods — each service
 * call runs in its own transaction from the service layer.
 */
class MemoryOperationPostgresTest extends PostgresIntegrationTestBase {

    @Autowired private PersonalMemoryService memoryService;
    @Autowired private UserFactRepository factRepository;
    @Autowired private AdminConfigRepository adminConfigRepository;
    @Autowired private TransactionTemplate transactionTemplate;

    private String uniqueTenant() {
        return "mem-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static final String USER = "test-user";

    private MemoryOperationResult store(String tenant, String content,
                                         String sourceMessageId) {
        Instant reservedAt = Instant.now();
        String toolCallId = "tc-" + UUID.randomUUID();
        return memoryService.storeFact(new StoreFactCommand.ToolRemember(
                tenant, USER, content, "general", null, null, null,
                OriginAuthor.USER, null, null, List.of(),
                sourceMessageId != null ? "msg:" + sourceMessageId : null,
                sourceMessageId, null, toolCallId, null, reservedAt,
                "res-" + toolCallId, reservedAt.plusSeconds(300)));
    }

    // ── Concurrent store tests ──────────────────────────────────────────

    @Test
    void concurrentStoreSameContent_oneStoredOneAlreadyApplied() throws Exception {
        String tenant = uniqueTenant();
        String msgId = "msg-" + UUID.randomUUID();
        String content = "User likes PostgreSQL";

        int threadCount = 2;
        CyclicBarrier barrier = new CyclicBarrier(threadCount);
        AtomicInteger stored = new AtomicInteger();
        AtomicInteger alreadyApplied = new AtomicInteger();
        AtomicInteger other = new AtomicInteger();

        try (ExecutorService exec = Executors.newFixedThreadPool(threadCount)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threadCount; i++) {
                futures.add(exec.submit(() -> {
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                        MemoryOperationResult result = store(tenant, content, msgId);
                        switch (result) {
                            case MemoryOperationResult.Stored s -> stored.incrementAndGet();
                            case MemoryOperationResult.AlreadyApplied a ->
                                    alreadyApplied.incrementAndGet();
                            default -> other.incrementAndGet();
                        }
                    } catch (Exception e) {
                        other.incrementAndGet();
                    }
                }));
            }
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        }

        assertThat(stored.get()).as("Exactly one thread stores").isEqualTo(1);
        assertThat(alreadyApplied.get()).as("Other thread sees already applied").isEqualTo(1);
        assertThat(other.get()).as("No unexpected outcomes").isZero();

        long activeCount = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                tenant, USER);
        assertThat(activeCount).as("Single fact in DB").isEqualTo(1);

        // Post-concurrent canonical replay: same operation must return
        // AlreadyApplied with the actual stored fact.
        MemoryOperationResult replay = store(tenant, content, msgId);
        assertThat(replay).isInstanceOf(MemoryOperationResult.AlreadyApplied.class);
        UserFact canonical = ((MemoryOperationResult.AlreadyApplied) replay).existing();
        assertThat(canonical).as("Canonical replay must reference the actual fact").isNotNull();
        assertThat(canonical.getContent()).isEqualTo(content);
    }

    @Test
    void concurrentStoreDifferentContent_bothStored() throws Exception {
        String tenant = uniqueTenant();
        String msgId = "msg-" + UUID.randomUUID();

        int threadCount = 2;
        CyclicBarrier barrier = new CyclicBarrier(threadCount);
        AtomicInteger stored = new AtomicInteger();
        AtomicInteger other = new AtomicInteger();

        try (ExecutorService exec = Executors.newFixedThreadPool(threadCount)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threadCount; i++) {
                final String content = i == 0
                        ? "User likes PostgreSQL" : "User prefers Linux";
                futures.add(exec.submit(() -> {
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                        MemoryOperationResult result = store(tenant, content, msgId);
                        if (result instanceof MemoryOperationResult.Stored) {
                            stored.incrementAndGet();
                        } else {
                            other.incrementAndGet();
                        }
                    } catch (Exception e) {
                        other.incrementAndGet();
                    }
                }));
            }
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        }

        assertThat(stored.get()).as("Both threads store successfully").isEqualTo(2);

        long activeCount = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                tenant, USER);
        assertThat(activeCount).as("Two facts in DB").isEqualTo(2);
    }

    @Test
    void ledgerUniqueConstraint_concurrentInsert_consistentOutcome() throws Exception {
        String tenant = uniqueTenant();
        String msgId = "msg-" + UUID.randomUUID();
        String content = "User speaks French";

        int threadCount = 5;
        CyclicBarrier barrier = new CyclicBarrier(threadCount);
        AtomicInteger stored = new AtomicInteger();
        AtomicInteger alreadyApplied = new AtomicInteger();
        AtomicInteger other = new AtomicInteger();

        try (ExecutorService exec = Executors.newFixedThreadPool(threadCount)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threadCount; i++) {
                futures.add(exec.submit(() -> {
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                        MemoryOperationResult result = store(tenant, content, msgId);
                        switch (result) {
                            case MemoryOperationResult.Stored s -> stored.incrementAndGet();
                            case MemoryOperationResult.AlreadyApplied a ->
                                    alreadyApplied.incrementAndGet();
                            default -> other.incrementAndGet();
                        }
                    } catch (Exception e) {
                        other.incrementAndGet();
                    }
                }));
            }
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        }

        assertThat(stored.get()).as("Exactly one stored").isEqualTo(1);
        assertThat(alreadyApplied.get()).as("Others see already applied")
                .isEqualTo(threadCount - 1);
        assertThat(other.get()).as("No unexpected outcomes").isZero();

        long activeCount = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                tenant, USER);
        assertThat(activeCount).as("Single fact in DB").isEqualTo(1);
    }

    // ── Resurrection and forget tests ───────────────────────────────────

    @Test
    void storeThenForgetThenReplay_returnsResurrectionBlocked() {
        String tenant = uniqueTenant();
        String msgId = "msg-" + UUID.randomUUID();
        String content = "User lives in Berlin";

        MemoryOperationResult storeResult = store(tenant, content, msgId);
        assertThat(storeResult).isInstanceOf(MemoryOperationResult.Stored.class);
        String factId = ((MemoryOperationResult.Stored) storeResult).fact().getId();

        MemoryOperationResult forgetResult = memoryService.forgetByIdV2(
                tenant, USER, factId, null, ActorType.USER);
        assertThat(forgetResult).isInstanceOf(MemoryOperationResult.Forgotten.class);

        MemoryOperationResult replayResult = store(tenant, content, msgId);
        assertThat(replayResult).isInstanceOf(MemoryOperationResult.ResurrectionBlocked.class);
    }

    @Test
    void storeThenForgetThenNewIntent_returnsStored() {
        String tenant = uniqueTenant();
        String msgId1 = "msg-" + UUID.randomUUID();
        String msgId2 = "msg-" + UUID.randomUUID();
        String content = "User lives in Berlin";

        MemoryOperationResult first = store(tenant, content, msgId1);
        assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);
        String factId = ((MemoryOperationResult.Stored) first).fact().getId();

        MemoryOperationResult forgetResult = memoryService.forgetByIdV2(
                tenant, USER, factId, null, ActorType.USER);
        assertThat(forgetResult).isInstanceOf(MemoryOperationResult.Forgotten.class);

        // New sourceMessageId = genuinely new intent, should create new fact.
        MemoryOperationResult second = store(tenant, content, msgId2);
        assertThat(second).isInstanceOf(MemoryOperationResult.Stored.class);

        String newFactId = ((MemoryOperationResult.Stored) second).fact().getId();
        assertThat(newFactId).isNotEqualTo(factId);

        // DB should have 2 facts: 1 forgotten, 1 active.
        long activeCount = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                tenant, USER);
        assertThat(activeCount).as("One active fact").isEqualTo(1);
    }

    @Test
    void domainIdempotencyReplayAfterForgotten_returnsResurrectionBlocked() {
        String tenant = uniqueTenant();
        String msgId = "msg-" + UUID.randomUUID();
        String content = "User prefers dark mode";

        // Store → forget → replay the exact same operation (same sourceMessageId).
        MemoryOperationResult stored = store(tenant, content, msgId);
        assertThat(stored).isInstanceOf(MemoryOperationResult.Stored.class);
        String factId = ((MemoryOperationResult.Stored) stored).fact().getId();

        memoryService.forgetByIdV2(tenant, USER, factId, null, ActorType.USER);

        // Replay: same sourceMessageId + content → reconstructResult must detect
        // the fact is forgotten and return ResurrectionBlocked (not AlreadyApplied).
        MemoryOperationResult replay = store(tenant, content, msgId);
        assertThat(replay).isInstanceOf(MemoryOperationResult.ResurrectionBlocked.class);
        MemoryOperationResult.ResurrectionBlocked blocked =
                (MemoryOperationResult.ResurrectionBlocked) replay;
        assertThat(blocked.originalFactId()).isEqualTo(factId);
    }

    @Test
    void contentDedupDoesNotMatchForgottenFacts() {
        String tenant = uniqueTenant();
        String msgId1 = "msg-" + UUID.randomUUID();
        String msgId2 = "msg-" + UUID.randomUUID();
        String content = "User works at Acme Corp";

        MemoryOperationResult first = store(tenant, content, msgId1);
        assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);
        String firstFactId = ((MemoryOperationResult.Stored) first).fact().getId();

        memoryService.forgetByIdV2(tenant, USER, firstFactId, null, ActorType.USER);

        // Same content, different sourceMessageId → new intent, not dedup match.
        // The forgotten fact should not be found by content dedup.
        MemoryOperationResult second = store(tenant, content, msgId2);
        assertThat(second)
                .as("New intent with same content after forget should produce new fact")
                .isInstanceOf(MemoryOperationResult.Stored.class);

        String secondFactId = ((MemoryOperationResult.Stored) second).fact().getId();
        assertThat(secondFactId).isNotEqualTo(firstFactId);
    }

    // ── Authoritative source verification ────────────────────────────────

    @Test
    void alreadyAppliedReturnsActualExistingFact() {
        String tenant = uniqueTenant();
        String msgId = "msg-" + UUID.randomUUID();
        String content = "User is an engineer";

        MemoryOperationResult first = store(tenant, content, msgId);
        assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);
        String originalId = ((MemoryOperationResult.Stored) first).fact().getId();

        MemoryOperationResult second = store(tenant, content, msgId);
        assertThat(second).isInstanceOf(MemoryOperationResult.AlreadyApplied.class);
        UserFact existing = ((MemoryOperationResult.AlreadyApplied) second).existing();
        assertThat(existing).isNotNull();
        assertThat(existing.getId()).isEqualTo(originalId);
        assertThat(existing.getContent()).isEqualTo(content);
    }

    @Test
    void correctionAwareResurrection_importBlocksSupersededContent() {
        String tenant = uniqueTenant();

        // Store fact "A"
        MemoryOperationResult storeA = memoryService.storeFact(
                new StoreFactCommand.UserDirect(tenant, USER, "User lives in Hanoi",
                        "location", null));
        assertThat(storeA).isInstanceOf(MemoryOperationResult.Stored.class);
        String factId = ((MemoryOperationResult.Stored) storeA).fact().getId();

        // Correct "A" → "B" (content changes from "User lives in Hanoi" to "User lives in Hue")
        MemoryOperationResult corrected = memoryService.updateFactV2(
                tenant, USER, factId, "User lives in Hue", "location",
                null, ActorType.USER);
        assertThat(corrected).isInstanceOf(MemoryOperationResult.Corrected.class);

        // Forget the corrected fact
        memoryService.forgetByIdV2(tenant, USER, factId, null, ActorType.USER);

        // Import the superseded original content "User lives in Hanoi"
        MemoryImportResponse importResp = memoryService.importFacts(tenant, USER,
                new MemoryImportRequest(2, tenant, List.of(
                        new MemoryImportEntry(null, "User lives in Hanoi",
                                "location", null, null, null, null, null,
                                null, null, null, null, null, null, null, null))))
                .summary();

        assertThat(importResp.skippedResurrection())
                .as("Superseded content blocked by correction-aware resurrection check")
                .isEqualTo(1);
        assertThat(importResp.imported()).isEqualTo(0);
    }

    @Test
    void exportOrderDeterministic() {
        String tenant = uniqueTenant();

        // Store multiple facts
        for (int i = 0; i < 5; i++) {
            memoryService.storeFact(new StoreFactCommand.UserDirect(
                    tenant, USER, "Fact number " + i, "general", null));
        }

        MemoryExportResponse export1 = memoryService.exportFacts(tenant, USER);
        MemoryExportResponse export2 = memoryService.exportFacts(tenant, USER);

        assertThat(export1.facts()).hasSize(5);
        assertThat(export2.facts()).hasSize(5);
        for (int i = 0; i < 5; i++) {
            assertThat(export1.facts().get(i).content())
                    .isEqualTo(export2.facts().get(i).content());
        }
    }

    // ── Quota enforcement under concurrency ─────────────────────────────

    @Test
    void advisoryLockSerializesQuotaNearLimit() throws Exception {
        String tenant = uniqueTenant();

        // Set max facts to 1 via admin config.
        transactionTemplate.executeWithoutResult(status -> {
            AdminConfigEntry config = new AdminConfigEntry(tenant, "personal-memory");
            config.setConfigValue("{\"maxFactsPerUser\": 1}");
            adminConfigRepository.save(config);
        });

        int threadCount = 3;
        CyclicBarrier barrier = new CyclicBarrier(threadCount);
        AtomicInteger stored = new AtomicInteger();
        AtomicInteger quotaExceeded = new AtomicInteger();
        AtomicInteger other = new AtomicInteger();

        try (ExecutorService exec = Executors.newFixedThreadPool(threadCount)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threadCount; i++) {
                final int idx = i;
                String msgId = "msg-quota-" + idx + "-" + UUID.randomUUID();
                futures.add(exec.submit(() -> {
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                        MemoryOperationResult result = store(
                                tenant, "Fact number " + idx, msgId);
                        switch (result) {
                            case MemoryOperationResult.Stored s ->
                                    stored.incrementAndGet();
                            case MemoryOperationResult.QuotaExceeded q ->
                                    quotaExceeded.incrementAndGet();
                            default -> other.incrementAndGet();
                        }
                    } catch (Exception e) {
                        other.incrementAndGet();
                    }
                }));
            }
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        }

        assertThat(stored.get()).as("Exactly one fact stored within quota").isEqualTo(1);
        assertThat(quotaExceeded.get()).as("Others hit quota limit")
                .isEqualTo(threadCount - 1);
        assertThat(other.get()).as("No unexpected outcomes").isZero();

        long activeCount = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                tenant, USER);
        assertThat(activeCount).as("Single fact in DB within quota").isEqualTo(1);
    }

    @Test
    void ledgerReplayAtFullQuota_returnsAlreadyApplied() {
        String tenant = uniqueTenant();
        String msgId = "msg-" + UUID.randomUUID();

        // Quota = 1.
        transactionTemplate.executeWithoutResult(status -> {
            AdminConfigEntry config = new AdminConfigEntry(tenant, "personal-memory");
            config.setConfigValue("{\"maxFactsPerUser\": 1}");
            adminConfigRepository.save(config);
        });

        // Fill the quota.
        MemoryOperationResult first = store(tenant, "Quota filling fact", msgId);
        assertThat(first).isInstanceOf(MemoryOperationResult.Stored.class);

        // Replay at full quota — ledger must return AlreadyApplied, not QuotaExceeded.
        MemoryOperationResult replay = store(tenant, "Quota filling fact", msgId);
        assertThat(replay)
                .as("Ledger replay at full quota returns AlreadyApplied, not QuotaExceeded")
                .isInstanceOf(MemoryOperationResult.AlreadyApplied.class);
        UserFact replayFact = ((MemoryOperationResult.AlreadyApplied) replay).existing();
        assertThat(replayFact).isNotNull();
    }

    @Test
    void provenanceFieldsPreservedInPostgres() {
        String tenant = uniqueTenant();
        String msgId = "msg-" + UUID.randomUUID();

        MemoryOperationResult result = store(tenant, "User is a software engineer", msgId);
        assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);
        UserFact fact = ((MemoryOperationResult.Stored) result).fact();

        // Verify provenance fields stored and retrievable from PostgreSQL.
        UserFact reloaded = factRepository.findByIdAndTenantIdAndUserId(
                fact.getId(), tenant, USER).orElseThrow();
        assertThat(reloaded.getOriginAuthor()).isEqualTo("user");
        assertThat(reloaded.getExtractionMethod()).isEqualTo("tool_extraction");
        assertThat(reloaded.getSourceMessageId()).isEqualTo(msgId);
        assertThat(reloaded.getOriginOperationId()).isNotNull();
        assertThat(reloaded.getContentVersion()).isEqualTo(1);
        assertThat(reloaded.getVersion()).isGreaterThanOrEqualTo(0);
    }
}
