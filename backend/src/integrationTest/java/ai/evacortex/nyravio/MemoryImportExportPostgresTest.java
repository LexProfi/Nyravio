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

import ai.evacortex.nyravio.memory.ExtractionMethod;
import ai.evacortex.nyravio.memory.MemoryExportEntry;
import ai.evacortex.nyravio.memory.MemoryExportResponse;
import ai.evacortex.nyravio.memory.MemoryImportEntry;
import ai.evacortex.nyravio.memory.MemoryImportRequest;
import ai.evacortex.nyravio.memory.MemoryImportResponse;
import ai.evacortex.nyravio.memory.MemoryOperationResult;
import ai.evacortex.nyravio.memory.OriginAuthor;
import ai.evacortex.nyravio.memory.PersonalMemoryService;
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
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Integration tests for memory import/export against real PostgreSQL.
 * Validates trust boundary enforcement, scope-aware deduplication,
 * resurrection prevention, version validation, and export pagination.
 */
class MemoryImportExportPostgresTest extends PostgresIntegrationTestBase {

    @Autowired private PersonalMemoryService memoryService;
    @Autowired private UserFactRepository factRepository;

    private static final String USER = "test-user";

    private String uniqueTenant() {
        return "ie-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private MemoryImportResponse doImport(String tenant, String user,
                                           MemoryImportRequest req) {
        return memoryService.importFacts(tenant, user, req).summary();
    }

    // ── Export tests ────────────────────────────────────────────────────

    @Test
    void exportProducesV2FormatWithoutServerInternalFields() {
        String tenant = uniqueTenant();

        memoryService.storeFactV2(
                tenant, USER, "Export test fact", "general",
                null, null, null,
                OriginAuthor.USER, ExtractionMethod.USER_DIRECT,
                null, null, null);

        MemoryExportResponse export = memoryService.exportFacts(tenant, USER);

        assertThat(export.version()).isEqualTo(2);
        assertThat(export.totalFacts()).isEqualTo(1);
        assertThat(export.facts()).hasSize(1);

        MemoryExportEntry entry = export.facts().getFirst();
        assertThat(entry.content()).isEqualTo("Export test fact");
        assertThat(entry.originAuthor()).isEqualTo("user");
        assertThat(entry.lastModifiedBy()).isNull();
        assertThat(entry.accessCount()).isNotNull();
    }

    @Test
    void exportThenImportRoundTrip() {
        String tenant = uniqueTenant();

        memoryService.storeFactV2(tenant, USER, "Fact one", "general",
                null, null, null,
                OriginAuthor.USER, ExtractionMethod.USER_DIRECT, null, null, null);
        memoryService.storeFactV2(tenant, USER, "Fact two", "preference",
                null, null, null,
                OriginAuthor.ASSISTANT, ExtractionMethod.TOOL_EXTRACTION, null, null, null);

        MemoryExportResponse export = memoryService.exportFacts(tenant, USER);
        assertThat(export.facts()).hasSize(2);

        String otherUser = "other-user";
        List<MemoryImportEntry> importEntries = export.facts().stream()
                .map(e -> new MemoryImportEntry(
                        null, e.content(), e.category(), e.source(),
                        e.projectId(), null, null, null,
                        e.originAuthor(), e.extractionMethod(),
                        e.lastModifiedBy(), e.accessCount(),
                        null, null, e.createdAt(), e.lastAccessedAt()))
                .toList();

        MemoryImportResponse resp = doImport(tenant, otherUser,
                new MemoryImportRequest(2, tenant, importEntries));

        assertThat(resp.imported()).isEqualTo(2);
        assertThat(resp.skipped()).isEqualTo(0);
        assertThat(resp.formatVersion()).isEqualTo(2);
        assertThat(resp.totalInFile()).isEqualTo(2);

        long otherUserCount = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                tenant, otherUser);
        assertThat(otherUserCount).isEqualTo(2);
    }

    // ── Import trust boundary ──────────────────────────────────────────

    @Test
    void importTrustBoundary_originAuthorOverwritten() {
        String tenant = uniqueTenant();

        MemoryImportResponse resp = doImport(tenant, USER,
                new MemoryImportRequest(2, tenant, List.of(
                        new MemoryImportEntry(null, "Claimed user fact", "general", null,
                                null, null, null, null, "user", "user_direct",
                                null, null, null, null, null, null))));
        assertThat(resp.imported()).isEqualTo(1);

        List<UserFact> facts = factRepository.findAllByTenantIdAndUserIdAndForgottenFalse(
                tenant, USER,
                org.springframework.data.domain.PageRequest.of(0, 10)).getContent();
        assertThat(facts).hasSize(1);
        UserFact fact = facts.getFirst();
        assertThat(fact.getOriginAuthor()).isEqualTo("unknown");
        assertThat(fact.getLastModifiedBy()).isEqualTo("import");
        assertThat(fact.getMetadata()).contains("claimed_origin_author");
        assertThat(fact.getMetadata()).contains("user");
    }

    // ── Version validation ─────────────────────────────────────────────

    @Test
    void importRejectsUnknownVersion() {
        String tenant = uniqueTenant();

        MemoryImportResponse resp = doImport(tenant, USER,
                new MemoryImportRequest(42, tenant, List.of(
                        new MemoryImportEntry(null, "some fact", "general", null,
                                null, null, null, null, null, null,
                                null, null, null, null, null, null))));

        assertThat(resp.skippedValidation()).isEqualTo(1);
        assertThat(resp.imported()).isEqualTo(0);
        assertThat(resp.message()).contains("Unsupported import version");
    }

    @Test
    void importV1Format_backwardCompatible() {
        String tenant = uniqueTenant();

        MemoryImportResponse resp = doImport(tenant, USER,
                new MemoryImportRequest(1, tenant, List.of(
                        new MemoryImportEntry("old-id-123", "V1 fact", "general", "ai",
                                null, "conv-123", 5L, 2, "assistant", "tool_extraction",
                                null, null, "msg-123", "conv-123", null, null))));

        assertThat(resp.imported()).isEqualTo(1);
        List<UserFact> facts = factRepository.findAllByTenantIdAndUserIdAndForgottenFalse(
                tenant, USER,
                org.springframework.data.domain.PageRequest.of(0, 10)).getContent();
        assertThat(facts).hasSize(1);
        assertThat(facts.getFirst().getId()).isNotEqualTo("old-id-123");
    }

    // ── Scope-aware deduplication ──────────────────────────────────────

    @Test
    void importScopeAwareDedup_globalVsProject() {
        String tenant = uniqueTenant();
        String content = "Shared content across scopes";

        memoryService.storeFactV2(tenant, USER, content, "general",
                null, null, null,
                OriginAuthor.USER, ExtractionMethod.USER_DIRECT, null, null, null);

        MemoryImportResponse resp = doImport(tenant, USER,
                new MemoryImportRequest(2, tenant, List.of(
                        new MemoryImportEntry(null, content, "general", null,
                                "proj-alpha", null, null, null, null, null,
                                null, null, null, null, null, null))));

        assertThat(resp.imported())
                .as("Project-scoped import should not be blocked by global fact")
                .isEqualTo(1);

        MemoryImportResponse resp2 = doImport(tenant, USER,
                new MemoryImportRequest(2, tenant, List.of(
                        new MemoryImportEntry(null, content, "general", null,
                                null, null, null, null, null, null,
                                null, null, null, null, null, null))));

        assertThat(resp2.skippedDuplicate()).isEqualTo(1);
        assertThat(resp2.imported()).isEqualTo(0);
    }

    // ── Resurrection prevention ────────────────────────────────────────

    @Test
    void importResurrectionPrevention_perEntry() {
        String tenant = uniqueTenant();
        String content = "Fact to forget then re-import";

        MemoryOperationResult storeResult = memoryService.storeFactV2(
                tenant, USER, content, "general",
                null, null, null,
                OriginAuthor.USER, ExtractionMethod.USER_DIRECT, null, null, null);
        assertThat(storeResult).isInstanceOf(MemoryOperationResult.Stored.class);
        String factId = ((MemoryOperationResult.Stored) storeResult).fact().getId();

        boolean forgotten = memoryService.forgetById(tenant, USER, factId);
        assertThat(forgotten).isTrue();

        MemoryImportResponse resp = doImport(tenant, USER,
                new MemoryImportRequest(2, tenant, List.of(
                        new MemoryImportEntry(null, content, "general", null,
                                null, null, null, null, null, null,
                                null, null, null, null, null, null))));

        assertThat(resp.skippedResurrection()).isEqualTo(1);
        assertThat(resp.imported()).isEqualTo(0);
    }

    // ── Concurrent import quota enforcement ────────────────────────────

    @Test
    void concurrentImport_quotaRespected() throws Exception {
        String tenant = uniqueTenant();

        int threadCount = 3;
        CyclicBarrier barrier = new CyclicBarrier(threadCount);
        AtomicInteger totalImported = new AtomicInteger();

        try (ExecutorService exec = Executors.newFixedThreadPool(threadCount)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threadCount; i++) {
                final int idx = i;
                futures.add(exec.submit(() -> {
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                        MemoryImportResponse resp = doImport(tenant, USER,
                                new MemoryImportRequest(2, tenant, List.of(
                                        new MemoryImportEntry(null,
                                                "Concurrent fact " + idx,
                                                "general", null,
                                                null, null, null, null, null, null,
                                                null, null, null, null, null, null))));
                        totalImported.addAndGet(resp.imported());
                    } catch (Exception e) {
                        // Count as 0 imported.
                    }
                }));
            }
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        }

        assertThat(totalImported.get()).isEqualTo(threadCount);

        long activeCount = factRepository.countByTenantIdAndUserIdAndForgottenFalse(
                tenant, USER);
        assertThat(activeCount).isEqualTo(threadCount);
    }
}
