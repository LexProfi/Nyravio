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
package ai.evacortex.nyravio.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class MemoryUsageAccountingServiceTest {

    @Mock private UserFactRepository repository;

    private MemoryUsageAccountingService service;

    @BeforeEach
    void setUp() {
        service = new MemoryUsageAccountingService(repository);
    }

    @Test
    void recordUsage_incrementsAccessCount() {
        when(repository.incrementAccessCount(any(), any())).thenReturn(1);

        service.recordUsage("req-1",
                List.of(new MemoryUsageAccountingService.FactRevision("f1", 1)));

        verify(repository).incrementAccessCount(eq("f1"), any());
    }

    @Test
    void recordUsage_nullRequestId_doesNothing() {
        service.recordUsage(null,
                List.of(new MemoryUsageAccountingService.FactRevision("f1", 1)));
        verify(repository, never()).incrementAccessCount(any(), any());
    }

    @Test
    void recordUsage_emptyList_doesNothing() {
        service.recordUsage("req-1", List.of());
        verify(repository, never()).incrementAccessCount(any(), any());
    }

    @Test
    void recordUsage_forgottenFact_atomicUpdateHandlesIt() {
        // The atomic SQL update includes "WHERE forgotten = false",
        // so a forgotten fact will return 0 rows affected
        when(repository.incrementAccessCount(any(), any())).thenReturn(0);

        service.recordUsage("req-1",
                List.of(new MemoryUsageAccountingService.FactRevision("f1", 1)));

        verify(repository).incrementAccessCount(eq("f1"), any());
    }

    @Test
    void recordUsage_deduplicatesSameEvent() {
        MemoryUsageAccountingService freshService =
                new MemoryUsageAccountingService(repository);

        when(repository.incrementAccessCount(any(), any())).thenReturn(1);

        freshService.recordUsage("req-dup",
                List.of(new MemoryUsageAccountingService.FactRevision("f1", 1)));
        freshService.recordUsage("req-dup",
                List.of(new MemoryUsageAccountingService.FactRevision("f1", 1)));

        // incrementAccessCount should be called once (dedup blocks the second call)
        verify(repository).incrementAccessCount(any(), any());
    }

    @Test
    void recordUsage_factNotFound_noException() {
        // Atomic update returns 0 rows for non-existent facts — no exception
        when(repository.incrementAccessCount(any(), any())).thenReturn(0);

        service.recordUsage("req-2",
                List.of(new MemoryUsageAccountingService.FactRevision("f-missing", 1)));

        verify(repository).incrementAccessCount(eq("f-missing"), any());
    }

    @Test
    void recordUsage_boundedEvictionPreservesEntries() {
        when(repository.incrementAccessCount(any(), any())).thenReturn(1);
        MemoryUsageAccountingService bounded =
                new MemoryUsageAccountingService(repository);

        for (int i = 0; i < 100_001; i++) {
            bounded.recordUsage("req-" + i,
                    List.of(new MemoryUsageAccountingService.FactRevision(
                            "f-" + i, 0)));
        }

        verify(repository, org.mockito.Mockito.times(100_001))
                .incrementAccessCount(any(), any());

        bounded.recordUsage("req-after-eviction",
                List.of(new MemoryUsageAccountingService.FactRevision(
                        "f-after", 0)));
        verify(repository).incrementAccessCount(eq("f-after"), any());
    }

    @Test
    void recordUsage_evictionDoesNotClearAll() {
        when(repository.incrementAccessCount(any(), any())).thenReturn(1);
        MemoryUsageAccountingService bounded =
                new MemoryUsageAccountingService(repository);

        for (int i = 0; i < 100_001; i++) {
            bounded.recordUsage("req-" + i,
                    List.of(new MemoryUsageAccountingService.FactRevision(
                            "f-" + i, 0)));
        }

        int dupCount = 0;
        for (int i = 0; i < 100_001; i++) {
            bounded.recordUsage("req-" + i,
                    List.of(new MemoryUsageAccountingService.FactRevision(
                            "f-" + i, 0)));
        }
        int totalInvocations =
                org.mockito.Mockito.mockingDetails(repository)
                        .getInvocations().size();
        assertThat(totalInvocations)
                .as("After eviction, most entries should still be deduped")
                .isLessThan(100_001 + 100_001);
        assertThat(totalInvocations)
                .as("Eviction removed only ~20%, so ~80% should be deduped")
                .isLessThan(100_001 + 25_000);
    }

    // ── parseDispatchedRevisions ─────────────────────────────────────────

    @Test
    void parseDispatchedRevisions_validFormat() {
        List<MemoryUsageAccountingService.FactRevision> revisions =
                MemoryUsageAccountingService.parseDispatchedRevisions(
                        "abc-123:0,def-456:3");

        assertThat(revisions).hasSize(2);
        assertThat(revisions.getFirst().factId()).isEqualTo("abc-123");
        assertThat(revisions.getFirst().version()).isEqualTo(0);
        assertThat(revisions.get(1).factId()).isEqualTo("def-456");
        assertThat(revisions.get(1).version()).isEqualTo(3);
    }

    @Test
    void parseDispatchedRevisions_nullInput_returnsEmpty() {
        assertThat(MemoryUsageAccountingService.parseDispatchedRevisions(null))
                .isEmpty();
    }

    @Test
    void parseDispatchedRevisions_blankInput_returnsEmpty() {
        assertThat(MemoryUsageAccountingService.parseDispatchedRevisions("  "))
                .isEmpty();
    }

    @Test
    void parseDispatchedRevisions_noVersion_setsNegativeOne() {
        List<MemoryUsageAccountingService.FactRevision> revisions =
                MemoryUsageAccountingService.parseDispatchedRevisions("abc-123");

        assertThat(revisions).hasSize(1);
        assertThat(revisions.getFirst().factId()).isEqualTo("abc-123");
        assertThat(revisions.getFirst().version()).isEqualTo(-1);
    }
}
