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
package ai.evacortex.nyravio.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.List;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.springframework.data.domain.PageRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class AuditServiceTest {

    @Autowired
    private AuditService auditService;

    @Autowired
    private AuditRepository auditRepository;

    @AfterEach
    void tearDown() {
        auditRepository.deleteAll();
    }

    @Test
    void recordPersistsEntryAsynchronously() {
        AuditEntry entry = AuditEntry.builder("test-tenant", AuditAction.CREATED, AuditResourceType.USER)
                .actorId("admin@example.com")
                .resourceId("user-42")
                .details("{\"name\":\"Alice\"}")
                .build();

        auditService.record(entry);

        Awaitility.await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
            List<AuditEntry> entries = auditRepository.findByTenantIdOrderByCreatedAtDesc("test-tenant", PageRequest.of(0, 500));
            assertThat(entries).anyMatch(e ->
                    e.getAction() == AuditAction.CREATED
                            && "user-42".equals(e.getResourceId()));
        });
    }

    @Test
    void recordComputesContentHash() {
        AuditEntry entry = AuditEntry.builder("test-tenant", AuditAction.DELETED, AuditResourceType.MODEL)
                .actorId("operator")
                .resourceId("model-7")
                .build();

        auditService.record(entry);

        Awaitility.await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
            List<AuditEntry> entries = auditRepository.findByTenantIdOrderByCreatedAtDesc("test-tenant", PageRequest.of(0, 500));
            assertThat(entries).anyMatch(e ->
                    "model-7".equals(e.getResourceId())
                            && e.getContentHash() != null
                            && e.getContentHash().length() == 64);
        });
    }

    @Test
    void contentHashIsDeterministic() {
        AuditEntry a = AuditEntry.builder("t1", AuditAction.UPDATED, AuditResourceType.SETTING)
                .actorId("alice")
                .resourceId("key-1")
                .details("some detail")
                .build();
        AuditEntry b = AuditEntry.builder("t1", AuditAction.UPDATED, AuditResourceType.SETTING)
                .actorId("alice")
                .resourceId("key-1")
                .details("some detail")
                .build();

        assertThat(AuditService.computeHash(a)).isEqualTo(AuditService.computeHash(b));
    }

    @Test
    void contentHashDiffersForDifferentInput() {
        AuditEntry a = AuditEntry.builder("t1", AuditAction.CREATED, AuditResourceType.USER)
                .actorId("alice")
                .build();
        AuditEntry b = AuditEntry.builder("t1", AuditAction.CREATED, AuditResourceType.USER)
                .actorId("bob")
                .build();

        assertThat(AuditService.computeHash(a)).isNotEqualTo(AuditService.computeHash(b));
    }

    @Test
    void recordNeverThrowsToCallerOnNullFields() {
        AuditEntry entry = AuditEntry.builder("test-tenant", AuditAction.LOGGED_IN, AuditResourceType.USER)
                .build();

        assertThatCode(() -> auditService.record(entry)).doesNotThrowAnyException();
    }

    @Test
    void droppedCountStartsAtZero() {
        assertThat(auditService.getDroppedCount()).isZero();
    }
}
