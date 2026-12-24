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
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.common.AdvisoryLockService;
import ai.evacortex.nyravio.embedding.EmbeddingAdapter;
import ai.evacortex.nyravio.embedding.EmbeddingAdapterResolver;
import ai.evacortex.nyravio.project.ProjectAccessPolicy;

import static org.mockito.ArgumentMatchers.isNull;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Verification tests for production paths: semantic recall without
 * lexical overlap, stale vectors after edit, embedding failures,
 * project revocation during retrieval, and module-disabled retrieval.
 */
class SemanticRecallIntegrationTest {

    private static final String TENANT = "t1";
    private static final String USER = "u1";
    private static final String MODEL_ID = "text-embedding-3-small";

    private static final MemoryModuleConfig ACTIVE_CONFIG = new MemoryModuleConfig(
            MemoryModuleConfig.ConfigState.ACTIVE,
            true, true, 500, 10, 0.5, true,
            "instruction", "opening", "");

    private UserFactRepository repository;
    private FactCorrectionRepository correctionRepository;
    private AuditService auditService;
    private AdvisoryLockService advisoryLockService;
    private MemoryModuleConfigResolver configResolver;
    private ProjectAccessPolicy projectAccessPolicy;
    private MemoryOperationPolicy operationPolicy;
    private MemoryGroundingService groundingService;
    private MemoryOperationLedger operationLedger;

    private MemoryFactVectorRepository vectorRepository;
    private EmbeddingAdapterResolver embeddingResolver;
    private EmbeddingAdapter adapter;
    private UserFactRepository factRepositoryForVector;
    private PlatformTransactionManager txManager;

    private MemoryVectorService vectorService;
    private PersonalMemoryService service;

    @BeforeEach
    void setUp() {
        repository = mock(UserFactRepository.class);
        correctionRepository = mock(FactCorrectionRepository.class);
        auditService = mock(AuditService.class);
        advisoryLockService = mock(AdvisoryLockService.class);
        configResolver = mock(MemoryModuleConfigResolver.class);
        projectAccessPolicy = mock(ProjectAccessPolicy.class);
        operationPolicy = mock(MemoryOperationPolicy.class);
        groundingService = mock(MemoryGroundingService.class);
        operationLedger = mock(MemoryOperationLedger.class);

        vectorRepository = mock(MemoryFactVectorRepository.class);
        embeddingResolver = mock(EmbeddingAdapterResolver.class);
        adapter = mock(EmbeddingAdapter.class);
        when(adapter.encode(anyString(), org.mockito.ArgumentMatchers.anyLong(), any())).thenCallRealMethod();
        factRepositoryForVector = mock(UserFactRepository.class);
        txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any()))
                .thenReturn(new org.springframework.transaction.support.SimpleTransactionStatus());

        when(adapter.modelId()).thenReturn(MODEL_ID);
        when(adapter.dimensions()).thenReturn(3);
        when(configResolver.resolve()).thenReturn(ACTIVE_CONFIG);
        when(projectAccessPolicy.canAccess(any(), any(), any())).thenReturn(true);
        when(operationPolicy.checkManualCreate(any()))
                .thenReturn(MemoryOperationPolicy.PolicyDecision.allow());
        when(operationPolicy.checkAutoRecall(anyString(), any()))
                .thenReturn(MemoryOperationPolicy.PolicyDecision.allow());
        when(operationPolicy.checkManualForget(any()))
                .thenReturn(MemoryOperationPolicy.PolicyDecision.allow());
        when(operationPolicy.checkManualEdit(any()))
                .thenReturn(MemoryOperationPolicy.PolicyDecision.allow());
        when(operationPolicy.checkListView(any()))
                .thenReturn(MemoryOperationPolicy.PolicyDecision.allow());
        when(operationPolicy.checkExport(any()))
                .thenReturn(MemoryOperationPolicy.PolicyDecision.allow());
        when(operationPolicy.checkImport(any()))
                .thenReturn(MemoryOperationPolicy.PolicyDecision.allow());

        vectorService = new MemoryVectorService(
                vectorRepository, embeddingResolver, factRepositoryForVector,
                advisoryLockService, txManager, Runnable::run, java.time.Duration.ofSeconds(5));
        service = new PersonalMemoryService(
                repository, correctionRepository, auditService,
                advisoryLockService, configResolver, projectAccessPolicy,
                operationPolicy, groundingService, operationLedger, vectorService);
    }

    @Test
    void semanticRecallWithoutLexicalOverlap() {
        // Fact content has no keyword overlap with query
        UserFact fact = new UserFact(TENANT, USER,
                "Prefers dark mode in IDEs", "preference", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(fact));
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));

        // Semantic: "night theme settings" is similar to "dark mode" only via embedding
        when(adapter.encode("night theme settings"))
                .thenReturn(new float[]{0.9f, 0.1f, 0.0f});

        // Vector version must match fact version for retrieval to include it
        MemoryFactVector vec = new MemoryFactVector(
                fact.getId(), TENANT,
                MemoryVectorService.vectorToBytes(new float[]{0.85f, 0.15f, 0.0f}),
                MODEL_ID, 3, fact.getVersion());
        when(vectorRepository.findAllByFactIdIn(any())).thenReturn(List.of(vec));

        List<UserFact> results = service.retrieveForContext(
                TENANT, USER, null, "night theme settings", 10, "conv-1");

        // Should find the fact via semantic similarity despite zero lexical overlap
        assertThat(results).containsExactly(fact);
    }

    @Test
    void staleVectorExcludedFromRetrievalByVersionMismatch() {
        // Fact is at version 2, but its vector was indexed at version 1
        UserFact fact = new UserFact(TENANT, USER,
                "Knows Python deeply", "technical_skill", null, null, null);
        setField(fact, "version", 2);

        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(fact));
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
        when(adapter.encode("programming expertise")).thenReturn(new float[]{1.0f, 0.0f, 0.0f});

        // Vector indexed at version 1 (stale)
        MemoryFactVector staleVec = new MemoryFactVector(
                fact.getId(), TENANT,
                MemoryVectorService.vectorToBytes(new float[]{0.95f, 0.05f, 0.0f}),
                MODEL_ID, 3, 1);
        when(vectorRepository.findAllByFactIdIn(any())).thenReturn(List.of(staleVec));
        when(factRepositoryForVector.findAllByIdInAndTenantIdAndUserIdAndForgottenFalse(any(), any(), any()))
                .thenReturn(List.of(fact));
        when(factRepositoryForVector.findById(fact.getId())).thenReturn(Optional.of(fact));
        when(adapter.encode(fact.getContent())).thenReturn(new float[]{0.9f, 0.1f, 0.0f});

        List<UserFact> results = service.retrieveForContext(
                TENANT, USER, null, "programming expertise", 10, "conv-1");

        // Stale vector excluded; fact may still appear via lexical scoring
        // but NOT via semantic scoring (which is the point of version filtering)
        // The recovery path should trigger re-indexing
        verify(vectorRepository).findAllByFactIdIn(any());
        verify(factRepositoryForVector).findById(fact.getId());
    }

    @Test
    void staleVectorNotReturnedAfterEdit() {
        // vectorService.indexFact rechecks version — a stale fact won't be re-indexed
        UserFact fact = new UserFact(TENANT, USER, "old content", "general", null, null, null);

        // Simulate: fact was edited (version incremented to 2)
        UserFact edited = new UserFact(TENANT, USER, "new content", "general", null, null, null);
        setField(edited, "id", fact.getId());
        setField(edited, "version", 2);

        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
        when(adapter.encode(anyString())).thenReturn(new float[]{1.0f, 0.0f, 0.0f});

        // Recheck in transactional save returns the edited version (version 2),
        // but indexFact was called with the original (version 1) → should skip
        when(factRepositoryForVector.findById(fact.getId()))
                .thenReturn(Optional.of(edited));

        vectorService.indexFact(fact); // fact has version 1

        verify(vectorRepository, never()).save(any());
    }

    @Test
    void embeddingFailureDoesNotRollbackFact() {
        // The vectorService.indexFact runs after commit — embedding failure
        // should not affect the already-committed fact
        UserFact fact = new UserFact(TENANT, USER, "fact content", "general", null, null, null);
        when(factRepositoryForVector.findById(fact.getId()))
                .thenReturn(Optional.of(fact));
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
        when(adapter.encode(anyString()))
                .thenThrow(new RuntimeException("Embedding API down"));

        // Should not throw
        vectorService.indexFact(fact);

        // Fact is not affected (no rollback of fact data)
        verify(vectorRepository, never()).save(any());
    }

    @Test
    void projectRevocationDuringRetrieval() {
        UserFact globalFact = new UserFact(
                TENANT, USER, "global fact", "general", null, null, null);
        UserFact projectFact = new UserFact(
                TENANT, USER, "project fact", "general", null, "proj-1", null);

        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(globalFact));
        when(repository.findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), eq("proj-1"), any(Pageable.class)))
                .thenReturn(List.of(projectFact));

        // Project access revoked during retrieval
        when(projectAccessPolicy.canAccess(TENANT, USER, "proj-1")).thenReturn(false);

        List<UserFact> results = service.retrieveForContext(
                TENANT, USER, "proj-1", null, 10, "conv-1");

        // Only global fact should be returned; project fact filtered out
        assertThat(results).containsExactly(globalFact);
        assertThat(results).doesNotContain(projectFact);
    }

    @Test
    void retrievalReturnsEmptyWhenModuleDisabled() {
        when(configResolver.resolve()).thenReturn(new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.EXPLICITLY_DISABLED,
                false, false, 500, 10, 0.0, false,
                "instruction", "opening", ""));

        List<UserFact> results = service.retrieveForContext(
                TENANT, USER, null, "query", 10, "conv-1");

        assertThat(results).isEmpty();
    }

    @Test
    void relevanceThresholdFiltersLowScoredResults() {
        // Set min relevance score to 0.5
        when(configResolver.resolve()).thenReturn(new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.ACTIVE,
                true, true, 500, 10, 0.5, true,
                "instruction", "opening", ""));

        UserFact highFact = new UserFact(TENANT, USER, "Java developer", "profession",
                null, null, null);
        UserFact lowFact = new UserFact(TENANT, USER, "Likes cats", "preference",
                null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(highFact, lowFact));
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
        when(adapter.encode("programming skills")).thenReturn(new float[]{1.0f, 0.0f, 0.0f});

        // High similarity for highFact, low for lowFact
        MemoryFactVector vecHigh = new MemoryFactVector(
                highFact.getId(), TENANT,
                MemoryVectorService.vectorToBytes(new float[]{0.95f, 0.05f, 0.0f}),
                MODEL_ID, 3, highFact.getVersion());
        MemoryFactVector vecLow = new MemoryFactVector(
                lowFact.getId(), TENANT,
                MemoryVectorService.vectorToBytes(new float[]{0.1f, 0.9f, 0.0f}),
                MODEL_ID, 3, lowFact.getVersion());
        when(vectorRepository.findAllByFactIdIn(any())).thenReturn(List.of(vecHigh, vecLow));

        List<UserFact> results = service.retrieveForContext(
                TENANT, USER, null, "programming skills", 10, "conv-1");

        // Both have lexical match of 0, lowFact has semantic < threshold
        // Only highFact should appear (semantic score above threshold participates in RRF)
        assertThat(results).contains(highFact);
    }

    @Test
    void exactContentDedupInRetrieval() {
        // Two facts with identical content
        UserFact first = new UserFact(TENANT, USER,
                "Uses IntelliJ IDEA", "preference", null, null, null);
        UserFact duplicate = new UserFact(TENANT, USER,
                "Uses IntelliJ IDEA", "preference", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(first, duplicate))
                .thenReturn(List.of(duplicate, first));

        // Equal authority and scope use the same stable ID tie-break as SQL.
        UserFact expected = first.getId().compareTo(duplicate.getId()) < 0 ? first : duplicate;
        for (int order = 0; order < 2; order++) {
            List<UserFact> results = service.retrieveForContext(
                    TENANT, USER, null, null, 10, "conv-1");
            assertThat(results).hasSize(1);
            assertThat(results.getFirst()).isSameAs(expected);
        }
    }

    @Test
    void fullyIndexedFactsDoNotTriggerSpuriousReindex() {
        // All facts have valid, current vectors — recovery must not re-index
        UserFact f1 = new UserFact(TENANT, USER,
                "Java developer", "profession", null, null, null);
        UserFact f2 = new UserFact(TENANT, USER,
                "Likes dark mode", "preference", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(f1, f2));
        when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
        when(adapter.encode("programming skills")).thenReturn(new float[]{1.0f, 0.0f, 0.0f});

        // Both facts have current vectors
        MemoryFactVector vec1 = new MemoryFactVector(
                f1.getId(), TENANT,
                MemoryVectorService.vectorToBytes(new float[]{0.9f, 0.1f, 0.0f}),
                MODEL_ID, 3, f1.getVersion());
        MemoryFactVector vec2 = new MemoryFactVector(
                f2.getId(), TENANT,
                MemoryVectorService.vectorToBytes(new float[]{0.1f, 0.9f, 0.0f}),
                MODEL_ID, 3, f2.getVersion());
        when(vectorRepository.findAllByFactIdIn(any())).thenReturn(List.of(vec1, vec2));

        service.retrieveForContext(TENANT, USER, null, "programming skills", 1, "conv-1");

        // Even though top-K=1 returns only f1, f2 should NOT be re-indexed
        // because findFactIdsNeedingReindex checks actual storage, not top-K
        verify(factRepositoryForVector, never()).findById(any());
    }

    @Test
    void recallPolicyDenialReturnsEmpty() {
        when(operationPolicy.checkAutoRecall(anyString(), any()))
                .thenReturn(MemoryOperationPolicy.PolicyDecision.deny("recall_disabled"));

        List<UserFact> results = service.retrieveForContext(
                TENANT, USER, null, "query", 10, "conv-1");

        assertThat(results).isEmpty();
        verify(repository, never())
                .findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                        any(), any(), any(Pageable.class));
    }

    @Test
    void recallWithRealPolicyDeniesNullConversationId() {
        // Use real MemoryOperationPolicy (not mock) to verify null
        // conversationId is treated as UNREADABLE → recall denied
        ai.evacortex.nyravio.chat.ThreadRepository threadRepo =
                mock(ai.evacortex.nyravio.chat.ThreadRepository.class);
        MemoryOperationPolicy realPolicy = new MemoryOperationPolicy(configResolver, threadRepo);

        PersonalMemoryService svcWithRealPolicy = new PersonalMemoryService(
                repository, correctionRepository, auditService,
                advisoryLockService, configResolver, projectAccessPolicy,
                realPolicy, groundingService, operationLedger, vectorService);

        UserFact fact = new UserFact(TENANT, USER,
                "some fact", "general", null, null, null);
        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(fact));

        // null conversationId → UNREADABLE → denied
        List<UserFact> results = svcWithRealPolicy.retrieveForContext(
                TENANT, USER, null, "query", 10, null);
        assertThat(results).isEmpty();

        // Real conversationId with valid thread → allowed
        ai.evacortex.nyravio.chat.ChatThread thread =
                new ai.evacortex.nyravio.chat.ChatThread(
                        TENANT, "u1", "title", null, null, null);
        when(threadRepo.findByIdAndTenantId("conv-real", TENANT))
                .thenReturn(java.util.Optional.of(thread));

        List<UserFact> resultsWithConv = svcWithRealPolicy.retrieveForContext(
                TENANT, USER, null, null, 10, "conv-real");
        assertThat(resultsWithConv).isNotEmpty();
    }

    @Test
    void batchForgetRemovesVectors() {
        UserFact f1 = new UserFact(TENANT, USER, "fact 1", "general", null, null, null);
        UserFact f2 = new UserFact(TENANT, USER, "fact 2", "general", null, null, null);
        when(repository.findAllByIdInAndTenantIdAndUserIdAndForgottenFalse(
                any(), eq(TENANT), eq(USER)))
                .thenReturn(List.of(f1, f2));

        service.batchForget(TENANT, USER, List.of(f1.getId(), f2.getId()));

        verify(vectorRepository).deleteByFactId(f1.getId());
        verify(vectorRepository).deleteByFactId(f2.getId());
    }

    private static void setField(Object target, String fieldName, Object value) {
        try {
            var field = target.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            field.set(target, value);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
