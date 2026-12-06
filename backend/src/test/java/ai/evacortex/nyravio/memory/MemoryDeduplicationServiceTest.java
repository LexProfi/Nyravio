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
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.memory.MemoryDeduplicationService.DedupDecision;
import ai.evacortex.nyravio.memory.MemoryVectorService.ScoredFactId;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;

@ExtendWith(MockitoExtension.class)
class MemoryDeduplicationServiceTest {

    private static final String TENANT = "t1";
    private static final String USER = "u1";

    @Mock private UserFactRepository factRepository;
    @Mock private MemoryModuleConfigResolver configResolver;
    @Mock private MemoryVectorService vectorService;

    private MemoryDeduplicationService service;

    @BeforeEach
    void setUp() {
        service = new MemoryDeduplicationService(factRepository, configResolver, vectorService);
        lenient().when(configResolver.resolve(any())).thenReturn(defaultConfig());
    }

    // ── Step 1: Content identity ──────────────────────────────────────

    @Test
    void contentIdenticalMatch_returnsNoOpDedup() {
        UserFact existing = fact("f1", "user prefers dark mode");
        when(factRepository.findActiveGlobalWithContent(TENANT, USER,
                "user prefers dark mode"))
                .thenReturn(Optional.of(existing));

        DedupDecision decision = service.evaluate(
                TENANT, USER, "User prefers dark mode", "preference",
                null, null, List.of());

        assertThat(decision).isInstanceOf(DedupDecision.NoOpDedup.class);
        assertThat(((DedupDecision.NoOpDedup) decision).existingFactId())
                .isEqualTo("f1");
    }

    // ── Step 6: No candidates, no relation → StoreNew ──────────────

    @Test
    void noCandidates_noRelation_storeNew() {
        when(factRepository.findActiveGlobalWithContent(any(), any(), any()))
                .thenReturn(Optional.empty());
        when(factRepository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                any(), any(), any(Pageable.class)))
                .thenReturn(List.of());

        DedupDecision decision = service.evaluate(
                TENANT, USER, "User likes Java", "preference",
                null, null, List.of());

        assertThat(decision).isInstanceOf(DedupDecision.StoreNew.class);
    }

    // ── Step 5: No relation signal with candidates → ConservativeSkip ──

    @Test
    void candidatesExist_noRelation_conservativeSkip() {
        when(factRepository.findActiveGlobalWithContent(any(), any(), any()))
                .thenReturn(Optional.empty());
        UserFact similar = fact("f2", "User prefers dark mode theme");
        when(factRepository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                any(), any(), any(Pageable.class)))
                .thenReturn(List.of(similar));

        DedupDecision decision = service.evaluate(
                TENANT, USER, "User prefers dark mode theme always", "preference",
                null, null, List.of());

        assertThat(decision).isInstanceOf(DedupDecision.ConservativeSkip.class);
    }

    // ── Step 2a: Supersession ──────────────────────────────────────────

    @Test
    void supersession_validTarget_returnsSupersedeDecision() {
        UserFact predecessor = fact("f3", "user prefers python");
        when(factRepository.findActiveGlobalWithContent(TENANT, USER, "user prefers rust"))
                .thenReturn(Optional.empty());
        when(factRepository.findActiveGlobalWithContent(TENANT, USER, "user prefers python"))
                .thenReturn(Optional.of(predecessor));
        lenient().when(factRepository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                any(), any(), any(Pageable.class)))
                .thenReturn(List.of(predecessor));

        FactRelation relation = new FactRelation(
                FactRelation.RelationType.SUPERSEDES, "User prefers Python");

        DedupDecision decision = service.evaluate(
                TENANT, USER, "User prefers Rust", "preference",
                null, relation, List.of("f3:0"));

        assertThat(decision).isInstanceOf(DedupDecision.Supersede.class);
        assertThat(((DedupDecision.Supersede) decision).predecessorId())
                .isEqualTo("f3");
    }

    @Test
    void supersession_targetNotFound_rejects() {
        when(factRepository.findActiveGlobalWithContent(any(), any(), any()))
                .thenReturn(Optional.empty());
        when(factRepository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                any(), any(), any(Pageable.class)))
                .thenReturn(List.of());

        FactRelation relation = new FactRelation(
                FactRelation.RelationType.SUPERSEDES, "nonexistent fact");

        DedupDecision decision = service.evaluate(
                TENANT, USER, "User prefers Rust", "preference",
                null, relation, List.of());

        assertThat(decision).isInstanceOf(DedupDecision.Reject.class);
        assertThat(((DedupDecision.Reject) decision).reason())
                .contains("not found");
    }

    @Test
    void supersession_missingTarget_rejects() {
        when(factRepository.findActiveGlobalWithContent(any(), any(), any()))
                .thenReturn(Optional.empty());

        FactRelation relation = new FactRelation(
                FactRelation.RelationType.SUPERSEDES, null);

        DedupDecision decision = service.evaluate(
                TENANT, USER, "User prefers Rust", "preference",
                null, relation, List.of());

        assertThat(decision).isInstanceOf(DedupDecision.Reject.class);
    }

    @Test
    void supersession_userCorrectedTarget_rejects() {
        UserFact predecessor = fact("f4", "user prefers python");
        predecessor.setLastModifiedBy("user");
        when(factRepository.findActiveGlobalWithContent(TENANT, USER, "user prefers rust"))
                .thenReturn(Optional.empty());
        when(factRepository.findActiveGlobalWithContent(TENANT, USER, "user prefers python"))
                .thenReturn(Optional.of(predecessor));

        FactRelation relation = new FactRelation(
                FactRelation.RelationType.SUPERSEDES, "User prefers Python");

        DedupDecision decision = service.evaluate(
                TENANT, USER, "User prefers Rust", "preference",
                null, relation, List.of("f4:0"));

        assertThat(decision).isInstanceOf(DedupDecision.Reject.class);
        assertThat(((DedupDecision.Reject) decision).reason())
                .contains("user");
    }

    @Test
    void supersession_notInDispatchedContext_rejects() {
        UserFact predecessor = fact("f5", "user prefers python");
        when(factRepository.findActiveGlobalWithContent(TENANT, USER, "user prefers rust"))
                .thenReturn(Optional.empty());
        when(factRepository.findActiveGlobalWithContent(TENANT, USER, "user prefers python"))
                .thenReturn(Optional.of(predecessor));

        FactRelation relation = new FactRelation(
                FactRelation.RelationType.SUPERSEDES, "User prefers Python");

        DedupDecision decision = service.evaluate(
                TENANT, USER, "User prefers Rust", "preference",
                null, relation, List.of());

        assertThat(decision).isInstanceOf(DedupDecision.Reject.class);
        assertThat(((DedupDecision.Reject) decision).reason())
                .contains("dispatched");
    }

    // ── Step 2b: Equivalence ───────────────────────────────────────────

    @Test
    void equivalence_validTarget_returnsNoOpEquivalence() {
        UserFact target = fact("f6", "user prefers dark mode");
        when(factRepository.findActiveGlobalWithContent(TENANT, USER, "user likes dark theme"))
                .thenReturn(Optional.empty());
        when(factRepository.findActiveGlobalWithContent(TENANT, USER, "user prefers dark mode"))
                .thenReturn(Optional.of(target));

        FactRelation relation = new FactRelation(
                FactRelation.RelationType.EQUIVALENT, "User prefers dark mode");

        DedupDecision decision = service.evaluate(
                TENANT, USER, "User likes dark theme", "preference",
                null, relation, List.of("f6:0"));

        assertThat(decision).isInstanceOf(DedupDecision.NoOpEquivalence.class);
        assertThat(((DedupDecision.NoOpEquivalence) decision).existingFactId())
                .isEqualTo("f6");
    }

    @Test
    void equivalence_notInDispatched_rejects() {
        UserFact target = fact("f7", "user prefers dark mode");
        when(factRepository.findActiveGlobalWithContent(TENANT, USER, "user likes dark theme"))
                .thenReturn(Optional.empty());
        when(factRepository.findActiveGlobalWithContent(TENANT, USER, "user prefers dark mode"))
                .thenReturn(Optional.of(target));

        FactRelation relation = new FactRelation(
                FactRelation.RelationType.EQUIVALENT, "User prefers dark mode");

        DedupDecision decision = service.evaluate(
                TENANT, USER, "User likes dark theme", "preference",
                null, relation, List.of());

        assertThat(decision).isInstanceOf(DedupDecision.Reject.class);
    }

    // ── Step 2c: Independence ──────────────────────────────────────────

    @Test
    void independence_allCandidatesInContext_storesIndependent() {
        UserFact existing = fact("f8", "user prefers rust for systems programming");
        when(factRepository.findActiveGlobalWithContent(any(), any(), any()))
                .thenReturn(Optional.empty());
        when(factRepository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                any(), any(), any(Pageable.class)))
                .thenReturn(List.of(existing));

        FactRelation relation = new FactRelation(
                FactRelation.RelationType.INDEPENDENT, null);

        DedupDecision decision = service.evaluate(
                TENANT, USER, "User prefers Rust for systems development", "preference",
                null, relation, List.of("f8:0"));

        assertThat(decision).isInstanceOf(DedupDecision.StoreIndependent.class);
    }

    @Test
    void independence_candidateNotInContext_conservativeSkip() {
        UserFact existing = fact("f9", "user prefers rust for systems programming");
        when(factRepository.findActiveGlobalWithContent(any(), any(), any()))
                .thenReturn(Optional.empty());
        when(factRepository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                any(), any(), any(Pageable.class)))
                .thenReturn(List.of(existing));

        FactRelation relation = new FactRelation(
                FactRelation.RelationType.INDEPENDENT, null);

        DedupDecision decision = service.evaluate(
                TENANT, USER, "User prefers Rust for systems development", "preference",
                null, relation, List.of());

        assertThat(decision).isInstanceOf(DedupDecision.ConservativeSkip.class);
    }

    @Test
    void independence_noCandidates_storesIndependent() {
        when(factRepository.findActiveGlobalWithContent(any(), any(), any()))
                .thenReturn(Optional.empty());
        when(factRepository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                any(), any(), any(Pageable.class)))
                .thenReturn(List.of());

        FactRelation relation = new FactRelation(
                FactRelation.RelationType.INDEPENDENT, null);

        DedupDecision decision = service.evaluate(
                TENANT, USER, "User likes Python", "preference",
                null, relation, List.of());

        assertThat(decision).isInstanceOf(DedupDecision.StoreIndependent.class);
    }

    // ── Semantic candidate discovery ───────────────────────────────────

    @Test
    void vectorServiceAvailable_usesSemanticCandidates() {
        UserFact f1 = fact("f10", "user prefers dark mode");
        UserFact f2 = fact("f11", "user likes cats");
        when(factRepository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                any(), any(), any(Pageable.class)))
                .thenReturn(List.of(f1, f2));
        when(vectorService.isAvailable(TENANT)).thenReturn(true);
        when(vectorService.findSimilar(eq(TENANT), any(), eq("User prefers dark theme"), eq(2)))
                .thenReturn(List.of(new ScoredFactId("f10", 0.95)));

        List<UserFact> candidates = service.findSimilarityCandidates(
                TENANT, USER, null, "User prefers dark theme");

        assertThat(candidates).hasSize(1);
        assertThat(candidates.getFirst().getId()).isEqualTo("f10");
    }

    @Test
    void vectorServiceUnavailable_fallsBackToJaccard() {
        UserFact f1 = fact("f12", "user prefers dark mode theme");
        when(factRepository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                any(), any(), any(Pageable.class)))
                .thenReturn(List.of(f1));
        when(vectorService.isAvailable(TENANT)).thenReturn(false);

        List<UserFact> candidates = service.findSimilarityCandidates(
                TENANT, USER, null, "User prefers dark mode theme always");

        assertThat(candidates).hasSize(1);
        assertThat(candidates.getFirst().getId()).isEqualTo("f12");
    }

    @Test
    void vectorServiceThrows_fallsBackToJaccard() {
        UserFact f1 = fact("f13", "user prefers dark mode theme");
        when(factRepository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                any(), any(), any(Pageable.class)))
                .thenReturn(List.of(f1));
        when(vectorService.isAvailable(TENANT)).thenReturn(true);
        when(vectorService.findSimilar(eq(TENANT), any(), any(), eq(1)))
                .thenThrow(new RuntimeException("embedding service down"));

        List<UserFact> candidates = service.findSimilarityCandidates(
                TENANT, USER, null, "User prefers dark mode theme always");

        assertThat(candidates).hasSize(1);
        assertThat(candidates.getFirst().getId()).isEqualTo("f13");
    }

    // ── Similarity computation ─────────────────────────────────────────

    @Test
    void computeSimilarity_identicalTokens_returnsOne() {
        String[] tokens = MemoryDeduplicationService.tokenize("user prefers dark mode");
        double sim = MemoryDeduplicationService.computeSimilarity(
                tokens, "user prefers dark mode");
        assertThat(sim).isEqualTo(1.0);
    }

    @Test
    void computeSimilarity_disjointTokens_returnsZero() {
        String[] tokens = MemoryDeduplicationService.tokenize("user prefers dark mode");
        double sim = MemoryDeduplicationService.computeSimilarity(
                tokens, "cat dog fish");
        assertThat(sim).isEqualTo(0.0);
    }

    // ── Helpers ─────────────────────────────────────────────────────────

    private UserFact fact(String id, String content) {
        UserFact f = new UserFact(TENANT, USER, content, "preference", null, null, null);
        try {
            var idField = UserFact.class.getDeclaredField("id");
            idField.setAccessible(true);
            idField.set(f, id);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
        return f;
    }

    private MemoryModuleConfig defaultConfig() {
        return new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.ACTIVE, true, true, 500, 10, 0.2, 1.5, 0.5,
                120, 300, 300, 500,
                true, null,
                "Known facts about the current user:",
                "");
    }
}
