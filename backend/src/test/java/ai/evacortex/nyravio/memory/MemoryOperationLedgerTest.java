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
import java.time.Instant;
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

    // ── isExpired must use persisted expires_at, not current config ──────

    @Test
    void isExpired_usesPersistedExpiresAt_notCurrentConfig() {
        // Prior was persisted with expires_at in the past
        var prior = new MemoryOperationLedger.PriorOutcome(
                "STORED", "fact-1",
                Instant.now().minusSeconds(600),
                Instant.now().minusSeconds(60));  // expired 60s ago

        // Even if current config says validity is 10000s, the persisted
        // expires_at should be used
        assertThat(ledger.isExpired(prior)).isTrue();
    }

    @Test
    void isExpired_notExpired_whenExpiresAtInFuture() {
        var prior = new MemoryOperationLedger.PriorOutcome(
                "STORED", "fact-1",
                Instant.now().minusSeconds(60),
                Instant.now().plusSeconds(300));  // still valid

        assertThat(ledger.isExpired(prior)).isFalse();
    }

    @Test
    void isExpired_notExpired_whenExpiresAtNull() {
        var prior = new MemoryOperationLedger.PriorOutcome(
                "STORED", "fact-1",
                Instant.now().minusSeconds(60),
                null);

        assertThat(ledger.isExpired(prior)).isFalse();
    }

    // ── PriorOutcome includes expiresAt ─────────────────────────────────

    @Test
    void findPriorOutcome_includesExpiresAt() {
        var identity = new MemoryOperationLedger.OperationIdentity(
                "hash-1", "t1", "u1", "REMEMBER", "msg-1", "ch", "");

        Instant expiresAt = Instant.now().plusSeconds(300);
        var entry = new MemoryOperationLedgerEntry(
                "hash-1", "t1", "u1", "REMEMBER", "msg-1", "ch", "",
                "STORED", "fact-1");
        entry.setExpiresAt(expiresAt);
        when(repository.findById("hash-1")).thenReturn(Optional.of(entry));

        var prior = ledger.findPriorOutcome(identity);
        assertThat(prior).isPresent();
        assertThat(prior.get().expiresAt()).isEqualTo(expiresAt);
    }

    // ── Tool-call-based identity ────────────────────────────────────────

    @Test
    void computeToolCallIdentity_deterministicHash() {
        var id1 = ledger.computeToolCallIdentity("t1", "u1", "REMEMBER", "call-abc-123");
        var id2 = ledger.computeToolCallIdentity("t1", "u1", "REMEMBER", "call-abc-123");

        assertThat(id1.hash()).isEqualTo(id2.hash());
        assertThat(id1.hash()).hasSize(64);
    }

    @Test
    void computeToolCallIdentity_differentCallId_differentHash() {
        var id1 = ledger.computeToolCallIdentity("t1", "u1", "REMEMBER", "call-1");
        var id2 = ledger.computeToolCallIdentity("t1", "u1", "REMEMBER", "call-2");

        assertThat(id1.hash()).isNotEqualTo(id2.hash());
    }

    @Test
    void computeToolCallIdentity_differentFromContentIdentity() {
        var toolId = ledger.computeToolCallIdentity("t1", "u1", "REMEMBER", "call-1");
        var contentId = ledger.computeIdentity("t1", "u1", "REMEMBER", "msg-1", "fact", null);

        assertThat(toolId.hash()).isNotEqualTo(contentId.hash());
    }

    // ── Ledger entry persists origin_type and tool_call_id ──────────────

    @Test
    void recordOutcome_persistsOriginTypeAndToolCallId() {
        var identity = ledger.computeToolCallIdentity("t1", "u1", "REMEMBER", "call-42");

        when(repository.findById(identity.hash())).thenReturn(Optional.empty());

        ledger.recordOutcome(identity, "STORED", "fact-1");

        ArgumentCaptor<MemoryOperationLedgerEntry> captor =
                ArgumentCaptor.forClass(MemoryOperationLedgerEntry.class);
        verify(entityManager).persist(captor.capture());

        MemoryOperationLedgerEntry saved = captor.getValue();
        assertThat(saved.getToolCallId()).isEqualTo("call-42");
        assertThat(saved.getOriginType()).isEqualTo("TOOL_CALL");
    }

    @Test
    void recordOutcome_contentDerived_setsOriginTypeContent() {
        var identity = ledger.computeIdentity("t1", "u1", "REMEMBER", "msg-1", "fact", null);

        when(repository.findById(identity.hash())).thenReturn(Optional.empty());

        ledger.recordOutcome(identity, "STORED", "fact-1");

        ArgumentCaptor<MemoryOperationLedgerEntry> captor =
                ArgumentCaptor.forClass(MemoryOperationLedgerEntry.class);
        verify(entityManager).persist(captor.capture());

        MemoryOperationLedgerEntry saved = captor.getValue();
        assertThat(saved.getToolCallId()).isNull();
        assertThat(saved.getOriginType()).isEqualTo("CONTENT");
    }

    // ── Tombstone lifecycle ─────────────────────────────────────────────

    @Test
    void transitionToTombstones_marksExpiredEntries() {
        var entry = new MemoryOperationLedgerEntry(
                "hash-1", "t1", "u1", "REMEMBER", "msg-1", "ch", "",
                "STORED", "fact-1");
        entry.setExpiresAt(Instant.now().minusSeconds(60));

        when(repository.findByTenantIdAndTombstoneFalseAndExpiresAtBefore(
                org.mockito.ArgumentMatchers.eq("t1"), org.mockito.ArgumentMatchers.any()))
                .thenReturn(java.util.List.of(entry));
        when(configResolver.resolve("t1")).thenReturn(defaultConfig());

        int count = ledger.transitionToTombstones("t1");

        assertThat(count).isEqualTo(1);
        assertThat(entry.isTombstone()).isTrue();
        // tombstoneExpiresAt should be set to now + tombstoneRetention
        assertThat(entry.getTombstoneExpiresAt()).isAfter(Instant.now().minusSeconds(1));
        // expiresAt remains unchanged (preserves original identity validity)
        assertThat(entry.getExpiresAt()).isBefore(Instant.now());
    }

    @Test
    void purgeTombstones_deletesExpiredTombstones() {
        when(repository.deleteByTenantIdAndTombstoneTrueAndTombstoneExpiresAtBefore(
                org.mockito.ArgumentMatchers.eq("t1"), org.mockito.ArgumentMatchers.any()))
                .thenReturn(3);

        int purged = ledger.purgeTombstones("t1");

        assertThat(purged).isEqualTo(3);
    }

    // ── Management-token-based identity ───────────────────────────────

    @Test
    void computeManagementIdentity_deterministicHash() {
        var id1 = ledger.computeManagementIdentity("t1", "u1", "CREATE", "nonce-abc");
        var id2 = ledger.computeManagementIdentity("t1", "u1", "CREATE", "nonce-abc");

        assertThat(id1.hash()).isEqualTo(id2.hash());
        assertThat(id1.hash()).hasSize(64);
    }

    @Test
    void computeManagementIdentity_differentNonce_differentHash() {
        var id1 = ledger.computeManagementIdentity("t1", "u1", "CREATE", "nonce-1");
        var id2 = ledger.computeManagementIdentity("t1", "u1", "CREATE", "nonce-2");

        assertThat(id1.hash()).isNotEqualTo(id2.hash());
    }

    @Test
    void computeManagementIdentity_setsOriginTypeManagement() {
        var id = ledger.computeManagementIdentity("t1", "u1", "FORGET_BY_ID", "nonce-x");

        assertThat(id.originType()).isEqualTo("MANAGEMENT");
        assertThat(id.commandType()).isEqualTo("FORGET_BY_ID");
        assertThat(id.sourceMessageId()).isNull();
        assertThat(id.contentHash()).isNull();
    }

    @Test
    void computeManagementIdentity_differentFromToolCallIdentity() {
        var mgmt = ledger.computeManagementIdentity("t1", "u1", "REMEMBER", "same-id");
        var tool = ledger.computeToolCallIdentity("t1", "u1", "REMEMBER", "same-id");

        assertThat(mgmt.hash()).isNotEqualTo(tool.hash());
    }

    // ── Canonical outcome and payload binding ───────────────────────────

    @Test
    void recordOutcome_withCanonicalOutcomeAndPayloadHash_persists() {
        var identity = ledger.computeManagementIdentity("t1", "u1", "CREATE", "nonce-co");

        when(repository.findById(identity.hash())).thenReturn(Optional.empty());
        when(configResolver.resolve("t1")).thenReturn(defaultConfig());

        ledger.recordOutcome(identity, "STORED", "fact-1",
                "{\"factId\":\"fact-1\"}", "sha256-payload-hash");

        ArgumentCaptor<MemoryOperationLedgerEntry> captor =
                ArgumentCaptor.forClass(MemoryOperationLedgerEntry.class);
        verify(entityManager).persist(captor.capture());

        MemoryOperationLedgerEntry saved = captor.getValue();
        assertThat(saved.getCanonicalOutcome()).isEqualTo("{\"factId\":\"fact-1\"}");
        assertThat(saved.getPayloadHash()).isEqualTo("sha256-payload-hash");
        assertThat(saved.getOriginType()).isEqualTo("MANAGEMENT");
    }

    @Test
    void recordOutcome_withCanonicalOutcome_returnedInPriorOutcome() {
        var identity = ledger.computeManagementIdentity("t1", "u1", "CREATE", "nonce-pr");

        when(repository.findById(identity.hash())).thenReturn(Optional.empty());
        when(configResolver.resolve("t1")).thenReturn(defaultConfig());

        var result = ledger.recordOutcome(identity, "STORED", "fact-1",
                "{\"factId\":\"fact-1\"}", "hash-abc");

        assertThat(result.canonicalOutcome()).isEqualTo("{\"factId\":\"fact-1\"}");
        assertThat(result.payloadHash()).isEqualTo("hash-abc");
    }

    @Test
    void verifyPayloadBinding_matchingHash_passes() {
        var prior = new MemoryOperationLedger.PriorOutcome(
                "STORED", "fact-1", Instant.now(), Instant.now().plusSeconds(300),
                "{\"factId\":\"fact-1\"}", "hash-abc");

        Optional<String> error = ledger.verifyPayloadBinding(prior, "hash-abc");

        assertThat(error).isEmpty();
    }

    @Test
    void verifyPayloadBinding_mismatchedHash_returnsError() {
        var prior = new MemoryOperationLedger.PriorOutcome(
                "STORED", "fact-1", Instant.now(), Instant.now().plusSeconds(300),
                "{\"factId\":\"fact-1\"}", "hash-abc");

        Optional<String> error = ledger.verifyPayloadBinding(prior, "hash-different");

        assertThat(error).isPresent();
        assertThat(error.get()).contains("Payload mismatch");
    }

    @Test
    void verifyPayloadBinding_nullPriorHash_passes() {
        var prior = new MemoryOperationLedger.PriorOutcome(
                "STORED", "fact-1", Instant.now(), Instant.now().plusSeconds(300),
                null, null);

        Optional<String> error = ledger.verifyPayloadBinding(prior, "hash-abc");

        assertThat(error).isEmpty();
    }

    @Test
    void verifyPayloadBinding_nullCurrentHash_rejectedWhenPriorHasHash() {
        var prior = new MemoryOperationLedger.PriorOutcome(
                "STORED", "fact-1", Instant.now(), Instant.now().plusSeconds(300),
                "{}", "hash-abc");

        Optional<String> error = ledger.verifyPayloadBinding(prior, null);

        assertThat(error).isPresent();
        assertThat(error.get()).contains("Payload binding required");
    }

    @Test
    void computePayloadHash_deterministicForSameInput() {
        String hash1 = MemoryOperationLedger.computePayloadHash("{\"content\":\"hello\"}");
        String hash2 = MemoryOperationLedger.computePayloadHash("{\"content\":\"hello\"}");

        assertThat(hash1).isEqualTo(hash2);
        assertThat(hash1).hasSize(64);
    }

    @Test
    void computePayloadHash_differentForDifferentInput() {
        String hash1 = MemoryOperationLedger.computePayloadHash("{\"content\":\"hello\"}");
        String hash2 = MemoryOperationLedger.computePayloadHash("{\"content\":\"world\"}");

        assertThat(hash1).isNotEqualTo(hash2);
    }

    @Test
    void computePayloadHash_nullOrEmpty_returnsNull() {
        assertThat(MemoryOperationLedger.computePayloadHash(null)).isNull();
        assertThat(MemoryOperationLedger.computePayloadHash("")).isNull();
    }

    private static MemoryModuleConfig defaultConfig() {
        return new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.ACTIVE, true, true, 500, 10, 0.2, 1.5, 0.92,
                120, 300, 300, 500, true, "instruction", "opening", "");
    }
}
