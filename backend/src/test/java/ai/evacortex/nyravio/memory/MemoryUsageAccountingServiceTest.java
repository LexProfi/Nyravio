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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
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
    void recordUsage_updatesAccessCountAndTimestamp() {
        UserFact fact = new UserFact("t1", "u1", "content", "general", null, null, null);
        when(repository.findById("f1")).thenReturn(Optional.of(fact));

        service.recordUsage("req-1",
                List.of(new MemoryUsageAccountingService.FactRevision("f1", 1)));

        ArgumentCaptor<UserFact> captor = ArgumentCaptor.forClass(UserFact.class);
        verify(repository).save(captor.capture());
        assertThat(captor.getValue().getAccessCount()).isEqualTo(1);
        assertThat(captor.getValue().getLastAccessedAt()).isNotNull();
    }

    @Test
    void recordUsage_nullRequestId_doesNothing() {
        service.recordUsage(null,
                List.of(new MemoryUsageAccountingService.FactRevision("f1", 1)));
        verify(repository, never()).findById(any());
    }

    @Test
    void recordUsage_emptyList_doesNothing() {
        service.recordUsage("req-1", List.of());
        verify(repository, never()).findById(any());
    }

    @Test
    void recordUsage_forgottenFact_doesNotUpdateCount() {
        UserFact fact = new UserFact("t1", "u1", "content", "general", null, null, null);
        fact.forget(ActorType.USER);
        when(repository.findById("f1")).thenReturn(Optional.of(fact));

        service.recordUsage("req-1",
                List.of(new MemoryUsageAccountingService.FactRevision("f1", 1)));

        verify(repository, never()).save(any());
    }

    @Test
    void recordUsage_deduplicatesSameEvent() {
        // Create a fresh service to avoid cross-test dedup state
        MemoryUsageAccountingService freshService =
                new MemoryUsageAccountingService(repository);

        UserFact fact = new UserFact("t1", "u1", "content", "general", null, null, null);
        when(repository.findById("f1")).thenReturn(Optional.of(fact));

        freshService.recordUsage("req-dup",
                List.of(new MemoryUsageAccountingService.FactRevision("f1", 1)));
        freshService.recordUsage("req-dup",
                List.of(new MemoryUsageAccountingService.FactRevision("f1", 1)));

        // save() should be called once (dedup blocks the second call)
        verify(repository).save(any());
    }

    @Test
    void recordUsage_factNotFound_noException() {
        when(repository.findById("f-missing")).thenReturn(Optional.empty());

        service.recordUsage("req-2",
                List.of(new MemoryUsageAccountingService.FactRevision("f-missing", 1)));

        verify(repository, never()).save(any());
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
