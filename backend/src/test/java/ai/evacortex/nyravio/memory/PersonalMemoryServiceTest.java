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
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.common.AdvisoryLockService;
import ai.evacortex.nyravio.project.ProjectAccessPolicy;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;

class PersonalMemoryServiceTest {

    private static final String TENANT = "t1";
    private static final String USER = "u1";
    private static final String PROJECT_A = "proj-a";
    private static final String PROJECT_B = "proj-b";

    private UserFactRepository repository;
    private FactCorrectionRepository correctionRepository;
    private AuditService auditService;
    private AdvisoryLockService advisoryLockService;
    private MemoryModuleConfigResolver configResolver;
    private ProjectAccessPolicy projectAccessPolicy;
    private MemoryOperationPolicy operationPolicy;
    private MemoryGroundingService groundingService;
    private MemoryOperationLedger operationLedger;
    private MemoryVectorService vectorService;
    private PersonalMemoryService service;

    private static final MemoryModuleConfig DEFAULT_CONFIG = new MemoryModuleConfig(
            MemoryModuleConfig.ConfigState.ACTIVE,
            true, true, 500, 10, 0.0, true, "instruction", "opening", "");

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
        vectorService = mock(MemoryVectorService.class);
        when(configResolver.resolve()).thenReturn(DEFAULT_CONFIG);
        when(projectAccessPolicy.canAccess(any(), any(), any())).thenReturn(true);
        when(operationPolicy.checkManualCreate(any()))
                .thenReturn(MemoryOperationPolicy.PolicyDecision.allow());
        when(operationPolicy.checkAutoExtraction(any(), any()))
                .thenReturn(MemoryOperationPolicy.PolicyDecision.allow());
        when(operationPolicy.checkManualEdit(any()))
                .thenReturn(MemoryOperationPolicy.PolicyDecision.allow());
        when(operationPolicy.checkManualForget(any()))
                .thenReturn(MemoryOperationPolicy.PolicyDecision.allow());
        when(operationPolicy.checkAutoRecall(any(), any()))
                .thenReturn(MemoryOperationPolicy.PolicyDecision.allow());
        when(operationPolicy.checkListView(any()))
                .thenReturn(MemoryOperationPolicy.PolicyDecision.allow());
        when(operationPolicy.checkExport(any()))
                .thenReturn(MemoryOperationPolicy.PolicyDecision.allow());
        when(operationPolicy.checkImport(any()))
                .thenReturn(MemoryOperationPolicy.PolicyDecision.allow());
        service = new PersonalMemoryService(repository, correctionRepository, auditService,
                advisoryLockService, configResolver, projectAccessPolicy,
                operationPolicy, groundingService, operationLedger, vectorService);
    }

    @Test
    void storeFactCreatesAndPersists() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        UserFact result = service.storeFact(
                TENANT, USER, "Likes Python", "preference",
                "proj1", 0.9);

        assertThat(result).isNotNull();
        assertThat(result.getContent()).isEqualTo("Likes Python");
        assertThat(result.getCategory()).isEqualTo("preference");
        assertThat(result.getTenantId()).isEqualTo(TENANT);
        assertThat(result.getUserId()).isEqualTo(USER);
        assertThat(result.getProjectId()).isEqualTo("proj1");
        verify(repository).save(result);
    }

    @Test
    void storeFactWithNullProjectIdPersistsNull() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        UserFact result = service.storeFact(
                TENANT, USER, "global fact", "general", null, null);

        assertThat(result).isNotNull();
        assertThat(result.getProjectId()).isNull();
    }

    @Test
    void storeFactAuditsFactStored() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        service.storeFact(TENANT, USER, "fact", "general", null, null);

        ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditService).record(captor.capture());
        AuditEntry entry = captor.getValue();
        assertThat(entry.getAction()).isEqualTo(AuditAction.FACT_STORED);
        assertThat(entry.getResourceType()).isEqualTo(AuditResourceType.USER_FACT);
        assertThat(entry.getTenantId()).isEqualTo(TENANT);
        assertThat(entry.getActorId()).isEqualTo(USER);
    }

    @Test
    void storeFactReturnsNullOnBlankContent() {
        assertThat(service.storeFact(TENANT, USER, "", "general", null, null))
                .isNull();
        assertThat(service.storeFact(TENANT, USER, "  ", "general", null, null))
                .isNull();
        assertThat(service.storeFact(TENANT, USER, null, "general", null, null))
                .isNull();

        verify(repository, never()).save(any());
    }

    @Test
    void storeFactReturnsNullAtCapacity() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn((long) PersonalMemoryService.MAX_FACTS_PER_USER);

        UserFact result = service.storeFact(
                TENANT, USER, "fact", "general", null, null);

        assertThat(result).isNull();
        verify(repository, never()).save(any());
    }

    @Test
    void storeFactNormalizesUnknownCategory() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        UserFact result = service.storeFact(
                TENANT, USER, "fact", "UNKNOWN_CAT", null, null);

        assertThat(result.getCategory()).isEqualTo("general");
    }

    @Test
    void storeFactNormalizesNullCategory() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        UserFact result = service.storeFact(
                TENANT, USER, "fact", null, null, null);

        assertThat(result.getCategory()).isEqualTo("uncategorized");
    }

    @Test
    void storeFactNormalizesBlankCategory() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        UserFact result = service.storeFact(
                TENANT, USER, "fact", "  ", null, null);

        assertThat(result.getCategory()).isEqualTo("uncategorized");
    }

    @Test
    void storeFactAcceptsCaseInsensitiveCategory() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        UserFact result = service.storeFact(
                TENANT, USER, "fact", "PREFERENCE", null, null);

        assertThat(result.getCategory()).isEqualTo("preference");
    }

    @Test
    void forgetByDescriptionSoftDeletesMatches() {
        UserFact match = new UserFact(
                TENANT, USER, "Likes Python programming", "preference",
                null, null, null);
        UserFact noMatch = new UserFact(
                TENANT, USER, "Lives in Berlin", "location",
                null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(match, noMatch));

        MemoryOperationResult result = service.forgetByDescription(TENANT, USER, null, "Likes Python programming");

        assertThat(result).isInstanceOf(MemoryOperationResult.Forgotten.class);
        assertThat(((MemoryOperationResult.Forgotten) result).count()).isEqualTo(1);
        assertThat(match.isForgotten()).isTrue();
        assertThat(match.getForgottenAt()).isNotNull();
        assertThat(noMatch.isForgotten()).isFalse();
        verify(repository).save(match);
    }

    @Test
    void forgetByDescriptionAuditsForgotten() {
        UserFact a = new UserFact(TENANT, USER, "Java dev", "profession", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(a));

        service.forgetByDescription(TENANT, USER, null, "Java dev");

        verify(auditService, times(1)).record(
                argThat(entry -> entry.getAction() == AuditAction.FACT_FORGOTTEN));
    }

    @Test
    void forgetByDescriptionReturnsNeedsClarificationOnMultipleMatches() {
        UserFact a = new UserFact(TENANT, USER, "Java dev", "profession", null, null, null);
        UserFact b = new UserFact(TENANT, USER, "Java lover", "preference", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(a, b));

        MemoryOperationResult result = service.forgetByDescription(TENANT, USER, null, "Java");

        assertThat(result).isInstanceOf(MemoryOperationResult.NeedsClarification.class);
        assertThat(a.isForgotten()).isFalse();
        assertThat(b.isForgotten()).isFalse();
        verify(auditService, never()).record(any());
    }

    @Test
    void forgetByDescriptionReturnsNoMatchesOnNoMatches() {
        UserFact fact = new UserFact(
                TENANT, USER, "Likes Rust", "preference", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(fact));

        MemoryOperationResult result = service.forgetByDescription(TENANT, USER, null, "Python");

        assertThat(result).isInstanceOf(MemoryOperationResult.NoMatches.class);
        assertThat(fact.isForgotten()).isFalse();
    }

    @Test
    void forgetByDescriptionReturnsInvalidInputOnBlankDescription() {
        assertThat(service.forgetByDescription(TENANT, USER, null, ""))
                .isInstanceOf(MemoryOperationResult.InvalidInput.class);
        assertThat(service.forgetByDescription(TENANT, USER, null, null))
                .isInstanceOf(MemoryOperationResult.InvalidInput.class);
    }

    @Test
    void forgetByDescriptionIsCaseInsensitive() {
        UserFact fact = new UserFact(
                TENANT, USER, "Likes PYTHON", "preference", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(fact));

        MemoryOperationResult result = service.forgetByDescription(TENANT, USER, null, "likes python");

        assertThat(result).isInstanceOf(MemoryOperationResult.Forgotten.class);
        assertThat(((MemoryOperationResult.Forgotten) result).count()).isEqualTo(1);
        assertThat(fact.isForgotten()).isTrue();
    }

    @Test
    void forgetByIdSoftDeletesFact() {
        UserFact fact = new UserFact(
                TENANT, USER, "fact", "general", null, null, null);

        when(repository.findByIdAndTenantIdAndUserId(fact.getId(), TENANT, USER))
                .thenReturn(Optional.of(fact));

        boolean result = service.forgetById(TENANT, USER, fact.getId());

        assertThat(result).isTrue();
        assertThat(fact.isForgotten()).isTrue();
        assertThat(fact.getForgottenAt()).isNotNull();
        verify(repository).save(fact);
        verify(auditService).record(
                argThat(entry -> entry.getAction() == AuditAction.FACT_FORGOTTEN));
    }

    @Test
    void forgetByIdReturnsFalseWhenNotFound() {
        when(repository.findByIdAndTenantIdAndUserId("x", TENANT, USER))
                .thenReturn(Optional.empty());

        assertThat(service.forgetById(TENANT, USER, "x")).isFalse();
        verify(repository, never()).save(any());
    }

    @Test
    void forgetByIdReturnsFalseWhenAlreadyForgotten() {
        UserFact fact = new UserFact(
                TENANT, USER, "fact", "general", null, null, null);
        fact.setForgotten(true);

        when(repository.findByIdAndTenantIdAndUserId(fact.getId(), TENANT, USER))
                .thenReturn(Optional.of(fact));

        assertThat(service.forgetById(TENANT, USER, fact.getId())).isFalse();
        verify(repository, never()).save(any());
    }

    @Test
    void retrieveForContextReturnsRecencyOrderWithoutQuery() {
        UserFact a = new UserFact(TENANT, USER, "fact a", "general", null, null, null);
        UserFact b = new UserFact(TENANT, USER, "fact b", "general", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(b, a));

        List<UserFact> result = service.retrieveForContext(TENANT, USER, null, null, 10, "conv-1");

        assertThat(result).containsExactly(b, a);
    }

    @Test
    void retrieveForContextRespectsTopK() {
        UserFact a = new UserFact(TENANT, USER, "fact a", "general", null, null, null);
        UserFact b = new UserFact(TENANT, USER, "fact b", "general", null, null, null);
        UserFact c = new UserFact(TENANT, USER, "fact c", "general", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(c, b, a));

        List<UserFact> result = service.retrieveForContext(TENANT, USER, null, null, 2, "conv-1");

        assertThat(result).hasSize(2);
        assertThat(result).containsExactly(c, b);
    }

    @Test
    void retrieveForContextRanksByKeywordOverlap() {
        UserFact low = new UserFact(TENANT, USER, "Likes cats", "preference", null, null, null);
        UserFact high = new UserFact(
                TENANT, USER, "Java and Python developer", "profession", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(low, high));

        List<UserFact> result = service.retrieveForContext(
                TENANT, USER, null, "Java Python", 10, "conv-1");

        assertThat(result.get(0)).isSameAs(high);
    }

    @Test
    void retrieveForContextReturnsEmptyForNoFacts() {
        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of());

        List<UserFact> result = service.retrieveForContext(TENANT, USER, null, "query", 10, "conv-1");

        assertThat(result).isEmpty();
    }

    @Test
    void retrieveForContextWithBlankQueryUsesRecency() {
        UserFact a = new UserFact(TENANT, USER, "fact a", "general", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(a));

        List<UserFact> result = service.retrieveForContext(TENANT, USER, null, "  ", 10, "conv-1");

        assertThat(result).containsExactly(a);
    }

    @Test
    void countActiveFactsDelegatesToRepository() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(42L);

        assertThat(service.countActiveFacts(TENANT, USER)).isEqualTo(42L);
    }

    @Test
    void normalizeCategoryAcceptsAllKnown() {
        for (String cat : PersonalMemoryService.KNOWN_CATEGORIES) {
            var result = service.normalizeCategory(cat);
            assertThat(result.category()).isEqualTo(cat);
            assertThat(result.metadata()).isNull();
        }
    }

    @Test
    void normalizeCategoryHandlesCaseAndWhitespace() {
        assertThat(service.normalizeCategory("  IDENTITY  ").category()).isEqualTo("identity");
        assertThat(service.normalizeCategory("Preference").category()).isEqualTo("preference");
    }

    @Test
    void normalizeCategoryFallsBackToGeneralAndPreservesOriginal() {
        var result = service.normalizeCategory("nonexistent");
        assertThat(result.category()).isEqualTo("general");
        assertThat(result.metadata()).contains("nonexistent");
    }

    @Test
    void normalizeCategoryHandlesNullAndBlank() {
        assertThat(service.normalizeCategory(null).category()).isEqualTo("uncategorized");
        assertThat(service.normalizeCategory("").category()).isEqualTo("uncategorized");
        assertThat(service.normalizeCategory("   ").category()).isEqualTo("uncategorized");
    }

    @Test
    void storeFactReturnsNullWhenContentTooLong() {
        String longContent = "x".repeat(PersonalMemoryService.MAX_CONTENT_LENGTH + 1);

        assertThat(service.storeFact(TENANT, USER, longContent, "general", null, null))
                .isNull();
        verify(repository, never()).save(any());
    }

    @Test
    void storeFactAcceptsContentAtMaxLength() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        String maxContent = "x".repeat(PersonalMemoryService.MAX_CONTENT_LENGTH);
        UserFact result = service.storeFact(
                TENANT, USER, maxContent, "general", null, null);

        assertThat(result).isNotNull();
    }

    @Test
    void forgetByDescriptionRequiresAllKeywords() {
        UserFact partial = new UserFact(
                TENANT, USER, "Likes Python", "preference", null, null, null);
        UserFact full = new UserFact(
                TENANT, USER, "Likes Python programming language", "preference",
                null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(partial, full));

        MemoryOperationResult result = service.forgetByDescription(
                TENANT, USER, null, "Likes Python programming language");

        assertThat(result).isInstanceOf(MemoryOperationResult.Forgotten.class);
        assertThat(((MemoryOperationResult.Forgotten) result).count()).isEqualTo(1);
        assertThat(partial.isForgotten()).isFalse();
        assertThat(full.isForgotten()).isTrue();
    }

    @Test
    void retrieveForContextFiltersZeroScoreFacts() {
        UserFact irrelevant = new UserFact(
                TENANT, USER, "Lives in Berlin", "location", null, null, null);
        UserFact relevant = new UserFact(
                TENANT, USER, "Likes Java", "preference", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(irrelevant, relevant));

        List<UserFact> result = service.retrieveForContext(
                TENANT, USER, null, "Java", 10, "conv-1");

        assertThat(result).containsExactly(relevant);
        assertThat(result).doesNotContain(irrelevant);
    }

    @Test
    void retrieveForContextReturnsEmptyWhenNoKeywordsMatch() {
        UserFact fact = new UserFact(
                TENANT, USER, "Lives in Berlin", "location", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(fact));

        List<UserFact> result = service.retrieveForContext(
                TENANT, USER, null, "unrelated query", 10, "conv-1");

        assertThat(result).isEmpty();
    }

    @Nested
    class ProjectScopedRetrieval {

        @Test
        void globalContextExcludesProjectFacts() {
            UserFact globalFact = new UserFact(TENANT, USER, "global fact", "general", null, null, null);

            when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), any(Pageable.class)))
                    .thenReturn(List.of(globalFact));

            List<UserFact> result = service.retrieveForContext(TENANT, USER, null, null, 10, "conv-1");

            assertThat(result).containsExactly(globalFact);
            verify(repository, never())
                    .findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
                            any(), any(), any(), any(Pageable.class));
        }

        @Test
        void projectContextIncludesGlobalAndProjectFacts() {
            UserFact globalFact = new UserFact(TENANT, USER, "global fact", "general", null, null, null);
            UserFact projectFact = new UserFact(TENANT, USER, "project fact", "general", null, PROJECT_A, null);

            when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), any(Pageable.class)))
                    .thenReturn(List.of(globalFact));
            when(repository.findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), eq(PROJECT_A), any(Pageable.class)))
                    .thenReturn(List.of(projectFact));

            List<UserFact> result = service.retrieveForContext(TENANT, USER, PROJECT_A, null, 10, "conv-1");

            assertThat(result).hasSize(2);
            assertThat(result).containsExactlyInAnyOrder(globalFact, projectFact);
        }

        @Test
        void projectContextExcludesOtherProjectFacts() {
            UserFact globalFact = new UserFact(TENANT, USER, "global fact", "general", null, null, null);

            when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), any(Pageable.class)))
                    .thenReturn(List.of(globalFact));
            when(repository.findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), eq(PROJECT_A), any(Pageable.class)))
                    .thenReturn(List.of());

            List<UserFact> result = service.retrieveForContext(TENANT, USER, PROJECT_A, null, 10, "conv-1");

            assertThat(result).containsExactly(globalFact);
            verify(repository, never())
                    .findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
                            eq(TENANT), eq(USER), eq(PROJECT_B), any(Pageable.class));
        }

        @Test
        void projectContextScoringAcrossScopes() {
            UserFact globalLow = new UserFact(TENANT, USER, "Likes cats", "preference", null, null, null);
            UserFact projectHigh = new UserFact(
                    TENANT, USER, "Java and Python developer", "profession", null, PROJECT_A, null);

            when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), any(Pageable.class)))
                    .thenReturn(List.of(globalLow));
            when(repository.findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), eq(PROJECT_A), any(Pageable.class)))
                    .thenReturn(List.of(projectHigh));

            List<UserFact> result = service.retrieveForContext(
                    TENANT, USER, PROJECT_A, "Java Python", 10, "conv-1");

            assertThat(result.get(0)).isSameAs(projectHigh);
        }

        @Test
        void projectContextRecencyFallbackMergesBothScopes() {
            UserFact globalFact = new UserFact(TENANT, USER, "global recent", "general", null, null, null);
            UserFact projectFact = new UserFact(TENANT, USER, "project recent", "general", null, PROJECT_A, null);

            when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), any(Pageable.class)))
                    .thenReturn(List.of(globalFact));
            when(repository.findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), eq(PROJECT_A), any(Pageable.class)))
                    .thenReturn(List.of(projectFact));

            List<UserFact> result = service.retrieveForContext(TENANT, USER, PROJECT_A, null, 10, "conv-1");

            assertThat(result).hasSize(2);
            assertThat(result).containsExactlyInAnyOrder(globalFact, projectFact);
        }

        @Test
        void projectContextWithNoProjectFactsReturnsOnlyGlobal() {
            UserFact globalFact = new UserFact(TENANT, USER, "global fact", "general", null, null, null);

            when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), any(Pageable.class)))
                    .thenReturn(List.of(globalFact));
            when(repository.findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), eq(PROJECT_A), any(Pageable.class)))
                    .thenReturn(List.of());

            List<UserFact> result = service.retrieveForContext(TENANT, USER, PROJECT_A, null, 10, "conv-1");

            assertThat(result).containsExactly(globalFact);
        }

        @Test
        void projectContextEmptyGlobalReturnsOnlyProjectFacts() {
            UserFact projectFact = new UserFact(TENANT, USER, "project only", "general", null, PROJECT_A, null);

            when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), any(Pageable.class)))
                    .thenReturn(List.of());
            when(repository.findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), eq(PROJECT_A), any(Pageable.class)))
                    .thenReturn(List.of(projectFact));

            List<UserFact> result = service.retrieveForContext(TENANT, USER, PROJECT_A, null, 10, "conv-1");

            assertThat(result).containsExactly(projectFact);
        }

        @Test
        void projectContextBothEmptyReturnsEmpty() {
            when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), any(Pageable.class)))
                    .thenReturn(List.of());
            when(repository.findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), eq(PROJECT_A), any(Pageable.class)))
                    .thenReturn(List.of());

            List<UserFact> result = service.retrieveForContext(TENANT, USER, PROJECT_A, null, 10, "conv-1");

            assertThat(result).isEmpty();
        }

        @Test
        void projectContextTopKLimitsMergedList() {
            UserFact g1 = new UserFact(TENANT, USER, "global 1", "general", null, null, null);
            UserFact g2 = new UserFact(TENANT, USER, "global 2", "general", null, null, null);
            UserFact g3 = new UserFact(TENANT, USER, "global 3", "general", null, null, null);
            UserFact p1 = new UserFact(TENANT, USER, "project 1", "general", null, PROJECT_A, null);
            UserFact p2 = new UserFact(TENANT, USER, "project 2", "general", null, PROJECT_A, null);

            when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), any(Pageable.class)))
                    .thenReturn(List.of(g1, g2, g3));
            when(repository.findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), eq(PROJECT_A), any(Pageable.class)))
                    .thenReturn(List.of(p1, p2));

            List<UserFact> result = service.retrieveForContext(TENANT, USER, PROJECT_A, null, 3, "conv-1");

            assertThat(result).hasSize(3);
        }
    }

    @Nested
    class ProjectScopedForget {

        @Test
        void globalContextOnlyForgetsGlobalFacts() {
            UserFact globalFact = new UserFact(TENANT, USER, "Likes Python", "preference", null, null, null);

            when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), any(Pageable.class)))
                    .thenReturn(List.of(globalFact));

            MemoryOperationResult result = service.forgetByDescription(TENANT, USER, null, "Likes Python");

            assertThat(result).isInstanceOf(MemoryOperationResult.Forgotten.class);
            assertThat(globalFact.isForgotten()).isTrue();
            verify(repository, never())
                    .findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
                            any(), any(), any(), any(Pageable.class));
        }

        @Test
        void globalContextDoesNotTouchProjectFacts() {
            when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), any(Pageable.class)))
                    .thenReturn(List.of());

            MemoryOperationResult result = service.forgetByDescription(TENANT, USER, null, "Python");

            assertThat(result).isInstanceOf(MemoryOperationResult.NoMatches.class);
            verify(repository, never())
                    .findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
                            any(), any(), any(), any(Pageable.class));
        }

        @Test
        void projectContextReturnsNeedsClarificationWhenMultipleFactsMatch() {
            UserFact globalFact = new UserFact(TENANT, USER, "Likes Python globally", "preference", null, null, null);
            UserFact projectFact = new UserFact(TENANT, USER, "Python in project", "preference", null, PROJECT_A, null);

            when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), any(Pageable.class)))
                    .thenReturn(List.of(globalFact));
            when(repository.findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), eq(PROJECT_A), any(Pageable.class)))
                    .thenReturn(List.of(projectFact));

            MemoryOperationResult result = service.forgetByDescription(TENANT, USER, PROJECT_A, "Python");

            assertThat(result).isInstanceOf(MemoryOperationResult.NeedsClarification.class);
            assertThat(globalFact.isForgotten()).isFalse();
            assertThat(projectFact.isForgotten()).isFalse();
        }

        @Test
        void projectContextDoesNotForgetOtherProjectFacts() {
            UserFact globalFact = new UserFact(TENANT, USER, "Likes Python", "preference", null, null, null);

            when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), any(Pageable.class)))
                    .thenReturn(List.of(globalFact));
            when(repository.findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), eq(PROJECT_A), any(Pageable.class)))
                    .thenReturn(List.of());

            service.forgetByDescription(TENANT, USER, PROJECT_A, "Python");

            verify(repository, never())
                    .findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
                            eq(TENANT), eq(USER), eq(PROJECT_B), any(Pageable.class));
        }
    }

    // ── Policy defense-in-depth ─────────────────────────────────────────

    @Test
    void forgetByIdDeniedWhenPolicyDisabled() {
        when(operationPolicy.checkManualForget(any()))
                .thenReturn(MemoryOperationPolicy.PolicyDecision.deny("Memory module is disabled"));

        MemoryOperationResult result = service.forgetById(TENANT, USER, "fact-1", null);

        assertThat(result).isInstanceOf(MemoryOperationResult.PolicyDenied.class);
    }

    @Test
    void updateFactDeniedWhenPolicyDisabled() {
        when(operationPolicy.checkManualEdit(any()))
                .thenReturn(MemoryOperationPolicy.PolicyDecision.deny("Memory module is disabled"));

        MemoryOperationResult result = service.updateFact(
                TENANT, USER, "fact-1", "new content", "general", null);

        assertThat(result).isInstanceOf(MemoryOperationResult.PolicyDenied.class);
    }

    @Test
    void batchForgetDeniedWhenPolicyDisabled() {
        when(operationPolicy.checkManualForget(any()))
                .thenReturn(MemoryOperationPolicy.PolicyDecision.deny("Memory module is disabled"));

        MemoryOperationResult result = service.batchForget(
                TENANT, USER, List.of("f1", "f2"));

        assertThat(result).isInstanceOf(MemoryOperationResult.PolicyDenied.class);
    }

    @Test
    void forgetByDescriptionDeniedWhenPolicyDisabled() {
        when(operationPolicy.checkManualForget(any()))
                .thenReturn(MemoryOperationPolicy.PolicyDecision.deny("Memory module is disabled"));

        MemoryOperationResult result = service.forgetByDescription(
                TENANT, USER, null, "some fact");

        assertThat(result).isInstanceOf(MemoryOperationResult.PolicyDenied.class);
    }

    @Test
    void listFactsReturnsEmptyWhenPolicyDisabled() {
        when(operationPolicy.checkListView(any()))
                .thenReturn(MemoryOperationPolicy.PolicyDecision.deny("Memory module is disabled"));

        var result = service.listFacts(TENANT, USER, null, null,
                org.springframework.data.domain.PageRequest.of(0, 10));

        assertThat(result.getContent()).isEmpty();
    }

    @Test
    void getStatsReturnsEmptyWhenPolicyDisabled() {
        when(operationPolicy.checkListView(any()))
                .thenReturn(MemoryOperationPolicy.PolicyDecision.deny("Memory module is disabled"));

        var result = service.getStats(TENANT, USER);

        assertThat(result.totalFacts()).isZero();
    }

    // ── Ledger forget outcome recording ─────────────────────────────────

    @Test
    void forgetByDescriptionRecordsForgottenOutcomeWhenOperationIdProvided() {
        UserFact fact = new UserFact(TENANT, USER, "my email is test@test.com",
                "general", null, null, null);
        setField(fact, "id", "fact-123");

        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(fact));
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        MemoryOperationResult result = service.forgetByDescription(
                TENANT, USER, null, "my email is test@test.com", "op-42", "conv-1", null, java.util.Map.of(fact.getId(), fact.getVersion()));

        assertThat(result).isInstanceOf(MemoryOperationResult.Forgotten.class);
        verify(operationLedger).recordOutcome(
                eq("op-42"), eq(TENANT), eq(USER),
                eq(MemoryOperationLedger.OutcomeType.FORGOTTEN),
                eq("fact-123"), eq(null), any(String.class));
    }

    @Test
    void forgetByDescriptionReplaysCanonicalOutcomeWhenAlreadyExecuted() {
        when(operationLedger.findOutcome("op-42", TENANT, USER))
                .thenReturn(java.util.Optional.of(
                        new MemoryOperationLedger.CanonicalOutcome(
                                "op-42",
                                MemoryOperationLedger.OutcomeType.FORGOTTEN,
                                "fact-123", null, null)));

        MemoryOperationResult result = service.forgetByDescription(
                TENANT, USER, null, "email", "op-42", "conv-1");

        assertThat(result).isInstanceOf(MemoryOperationResult.Forgotten.class);
        verify(repository, never()).save(any());
    }

    // ── Payload hash utility ────────────────────────────────────────────

    @Test
    void payloadHashIsDeterministic() {
        String hash1 = MemoryOperationLedger.computePayloadHash("a", "b", "c");
        String hash2 = MemoryOperationLedger.computePayloadHash("a", "b", "c");

        assertThat(hash1).isEqualTo(hash2);
        assertThat(hash1).hasSize(64); // SHA-256 hex
    }

    @Test
    void payloadHashDiffersForDifferentInputs() {
        String hash1 = MemoryOperationLedger.computePayloadHash("a", "b", "c");
        String hash2 = MemoryOperationLedger.computePayloadHash("a", "b", "d");

        assertThat(hash1).isNotEqualTo(hash2);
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

    @Test
    void aSingleTopicHitDoesNotIdentifyAnAssertionForDeletion() {
        var fact = new UserFact(TENANT, USER, "I no longer use Python", "general", null, null, null);
        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class))).thenReturn(List.of(fact));
        assertThat(service.forgetByDescription(TENANT, USER, null, "Python", "operation", "chat"))
                .isInstanceOf(MemoryOperationResult.NeedsClarification.class);
        assertThat(fact.isForgotten()).isFalse();
        verify(repository, never()).save(any());
    }
}
