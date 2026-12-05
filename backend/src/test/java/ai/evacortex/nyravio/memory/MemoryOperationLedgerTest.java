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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import jakarta.persistence.EntityManager;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class MemoryOperationLedgerTest {

    @Mock
    private MemoryOperationLedgerRepository repository;

    @Mock
    private MemoryModuleConfigResolver configResolver;

    @Mock
    private EntityManager entityManager;

    private MemoryOperationLedger ledger;

    @BeforeEach
    void setUp() {
        ledger = new MemoryOperationLedger(repository, configResolver);
        ReflectionTestUtils.setField(ledger, "entityManager", entityManager);
    }

    @Test
    void computeIdentity_deterministicHash() {
        var id1 = ledger.computeIdentity("t1", "u1", "REMEMBER", "msg-1", "I like Java", "proj-1");
        var id2 = ledger.computeIdentity("t1", "u1", "REMEMBER", "msg-1", "I like Java", "proj-1");

        assertThat(id1.hash()).isEqualTo(id2.hash());
        assertThat(id1.hash()).hasSize(64); // SHA-256 hex
    }

    @Test
    void computeIdentity_differentContent_differentHash() {
        var id1 = ledger.computeIdentity("t1", "u1", "REMEMBER", "msg-1", "I like Java", null);
        var id2 = ledger.computeIdentity("t1", "u1", "REMEMBER", "msg-1", "I like Python", null);

        assertThat(id1.hash()).isNotEqualTo(id2.hash());
    }

    @Test
    void computeIdentity_differentSourceMessage_differentHash() {
        var id1 = ledger.computeIdentity("t1", "u1", "REMEMBER", "msg-1", "I like Java", null);
        var id2 = ledger.computeIdentity("t1", "u1", "REMEMBER", "msg-2", "I like Java", null);

        assertThat(id1.hash()).isNotEqualTo(id2.hash());
    }

    @Test
    void computeIdentity_differentProjectScope_differentHash() {
        var id1 = ledger.computeIdentity("t1", "u1", "REMEMBER", "msg-1", "I like Java", "proj-A");
        var id2 = ledger.computeIdentity("t1", "u1", "REMEMBER", "msg-1", "I like Java", "proj-B");

        assertThat(id1.hash()).isNotEqualTo(id2.hash());
    }

    @Test
    void computeIdentity_contentNormalized() {
        var id1 = ledger.computeIdentity("t1", "u1", "REMEMBER", "msg-1", "I Like Java", null);
        var id2 = ledger.computeIdentity("t1", "u1", "REMEMBER", "msg-1", "  i like java  ", null);

        assertThat(id1.hash()).isEqualTo(id2.hash());
    }

    @Test
    void computeIdentity_nullProjectId_treatedAsEmptyScope() {
        var id1 = ledger.computeIdentity("t1", "u1", "REMEMBER", "msg-1", "fact", null);
        var id2 = ledger.computeIdentity("t1", "u1", "REMEMBER", "msg-1", "fact", null);

        assertThat(id1.hash()).isEqualTo(id2.hash());
        assertThat(id1.scopeKey()).isEmpty();
    }

    @Test
    void findPriorOutcome_noneExists_returnsEmpty() {
        when(repository.findById("some-hash")).thenReturn(Optional.empty());

        var identity = new MemoryOperationLedger.OperationIdentity(
                "some-hash", "t1", "u1", "REMEMBER", "msg-1", "ch", "");

        assertThat(ledger.findPriorOutcome(identity)).isEmpty();
    }

    @Test
    void recordAndFind_roundTrip() {
        var identity = ledger.computeIdentity(
                "t1", "u1", "REMEMBER", "msg-1", "I like Java", null);

        ArgumentCaptor<MemoryOperationLedgerEntry> captor =
                ArgumentCaptor.forClass(MemoryOperationLedgerEntry.class);
        when(repository.findById(identity.hash())).thenReturn(Optional.empty());

        var result = ledger.recordOutcome(identity, "STORED", "fact-42");

        assertThat(result.outcome()).isEqualTo("STORED");
        assertThat(result.resultFactId()).isEqualTo("fact-42");

        verify(entityManager).persist(captor.capture());
        MemoryOperationLedgerEntry saved = captor.getValue();
        assertThat(saved.getId()).isEqualTo(identity.hash());
        assertThat(saved.getTenantId()).isEqualTo("t1");
        assertThat(saved.getUserId()).isEqualTo("u1");
        assertThat(saved.getCommandType()).isEqualTo("REMEMBER");
        assertThat(saved.getSourceMessageId()).isEqualTo("msg-1");
        assertThat(saved.getOutcome()).isEqualTo("STORED");
        assertThat(saved.getResultFactId()).isEqualTo("fact-42");
    }

    @Test
    void duplicateRecord_returnsExistingOutcome() {
        var identity = ledger.computeIdentity(
                "t1", "u1", "REMEMBER", "msg-1", "I like Java", null);

        var existingEntry = new MemoryOperationLedgerEntry(
                identity.hash(), "t1", "u1", "REMEMBER", "msg-1",
                identity.contentHash(), "", "STORED", "fact-42");
        when(repository.findById(identity.hash()))
                .thenReturn(Optional.of(existingEntry));

        var result = ledger.recordOutcome(identity, "STORED", "fact-99");

        assertThat(result.outcome()).isEqualTo("STORED");
        assertThat(result.resultFactId()).isEqualTo("fact-42");
        verifyNoInteractions(entityManager);
    }
}
