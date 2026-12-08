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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.chat.ChatMessage;
import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.MessageRole;
import ai.evacortex.nyravio.common.AdvisoryLockService;
import ai.evacortex.nyravio.memory.MemoryDeduplicationService;
import ai.evacortex.nyravio.project.ProjectAccessPolicy;
import tools.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

class PersonalMemoryServiceTest {

    private static final String TENANT = "t1";
    private static final String USER = "u1";
    private static final String PROJECT_A = "proj-a";
    private static final String PROJECT_B = "proj-b";
    private static final String TOKEN_NONCE = "test-nonce";

    private UserFactRepository repository;
    private FactCorrectionRepository correctionRepository;
    private MessageRepository messageRepository;
    private AuditService auditService;
    private AdvisoryLockService advisoryLockService;
    private MemoryModuleConfigResolver configResolver;
    private ProjectAccessPolicy projectAccessPolicy;
    private MemoryOperationPolicy operationPolicy;
    private MemoryOperationLedger operationLedger;
    private MemoryOperationTokenService tokenService;
    private MemoryDeduplicationService deduplicationService;
    private MemoryVectorService vectorService;
    private ImportPreviewCache importPreviewCache;
    private PersonalMemoryService service;

    @BeforeEach
    void setUp() {
        repository = mock(UserFactRepository.class);
        correctionRepository = mock(FactCorrectionRepository.class);
        messageRepository = mock(MessageRepository.class);
        auditService = mock(AuditService.class);
        advisoryLockService = mock(AdvisoryLockService.class);
        configResolver = mock(MemoryModuleConfigResolver.class);
        projectAccessPolicy = mock(ProjectAccessPolicy.class);
        operationPolicy = mock(MemoryOperationPolicy.class);
        operationLedger = mock(MemoryOperationLedger.class);
        tokenService = mock(MemoryOperationTokenService.class);
        deduplicationService = mock(MemoryDeduplicationService.class);
        vectorService = mock(MemoryVectorService.class);
        importPreviewCache = new ImportPreviewCache();
        when(configResolver.resolve(any())).thenReturn(defaultConfig());
        when(projectAccessPolicy.canAccess(any(), any(), any())).thenReturn(true);
        when(operationPolicy.checkAutoExtraction(any(), any()))
                .thenReturn(MemoryOperationPolicy.PolicyResult.OK);
        when(operationPolicy.checkManualCreate(any()))
                .thenReturn(MemoryOperationPolicy.PolicyResult.OK);
        when(operationPolicy.checkManualEdit(any()))
                .thenReturn(MemoryOperationPolicy.PolicyResult.OK);
        when(operationPolicy.checkManualForget(any()))
                .thenReturn(MemoryOperationPolicy.PolicyResult.OK);
        when(operationPolicy.checkImport(any()))
                .thenReturn(MemoryOperationPolicy.PolicyResult.OK);
        when(operationPolicy.checkAutoRecall(any(), any()))
                .thenReturn(MemoryOperationPolicy.PolicyResult.OK);
        when(operationPolicy.checkListView(any()))
                .thenReturn(MemoryOperationPolicy.PolicyResult.OK);
        when(operationPolicy.checkExport(any()))
                .thenReturn(MemoryOperationPolicy.PolicyResult.OK);
        when(operationLedger.computeManagementIdentity(any(), any(), any(), any()))
                .thenReturn(new MemoryOperationLedger.OperationIdentity(
                        "mgmt-hash", TENANT, USER, "CMD", null, null, "", "MANAGEMENT", null));
        when(operationLedger.computeToolCallIdentity(any(), any(), any(), any()))
                .thenReturn(new MemoryOperationLedger.OperationIdentity(
                        "tool-hash", TENANT, USER, "CMD", null, null, "", "TOOL_CALL", "tc-default"));
        when(repository.findAllByTenantIdAndUserIdAndForgottenFalse(
                any(), any(), any(Pageable.class)))
                .thenReturn(Page.empty());
        service = new PersonalMemoryService(
                repository, correctionRepository, messageRepository, auditService,
                advisoryLockService, configResolver, projectAccessPolicy,
                operationPolicy, operationLedger, tokenService,
                deduplicationService, vectorService, new ObjectMapper(),
                importPreviewCache);
        when(deduplicationService.evaluate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new MemoryDeduplicationService.DedupDecision.StoreNew());
    }

    private static MemoryModuleConfig defaultConfig() {
        return new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.ACTIVE, true, true, 500, 10, 0.2, 1.5, 0.92, 120, 300, 300, 500, true,
                "instruction", "opening", "");
    }

    private String validTokenFor(String commandType) {
        String token = "token-" + commandType;
        long now = Instant.now().getEpochSecond();
        when(tokenService.verifyToken(eq(token), eq(TENANT), eq(USER)))
                .thenReturn(Optional.of(new MemoryOperationTokenService.VerifiedToken(
                        TOKEN_NONCE, commandType, now, now + 300)));
        return token;
    }

    @Test
    void storeFactCreatesAndPersists() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        MemoryOperationResult result = service.storeFact(
                new StoreFactCommand.ToolRemember(
                        TENANT, USER, "Likes Python", "preference",
                        "conv1", "proj1", 0.9,
                        OriginAuthor.ASSISTANT, null, null,
                        List.of(), null, "msg-create", null, "tc-1", null,
                        Instant.now(), "test-reservation", Instant.now().plusSeconds(300)));

        assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);
        UserFact stored = ((MemoryOperationResult.Stored) result).fact();
        assertThat(stored.getContent()).isEqualTo("Likes Python");
        assertThat(stored.getCategory()).isEqualTo("preference");
        assertThat(stored.getTenantId()).isEqualTo(TENANT);
        assertThat(stored.getUserId()).isEqualTo(USER);
        assertThat(stored.getProjectId()).isEqualTo("proj1");
        verify(repository).save(stored);
    }

    @Test
    void storeFactWithNullProjectIdPersistsNull() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        MemoryOperationResult result = service.storeFact(
                new StoreFactCommand.UserDirect(TENANT, USER, "global fact", "general", null),
                validTokenFor("CREATE"));

        assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);
        assertThat(((MemoryOperationResult.Stored) result).fact().getProjectId()).isNull();
    }

    @Test
    void storeFactAuditsFactStored() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        service.storeFact(
                new StoreFactCommand.UserDirect(TENANT, USER, "fact", "general", null),
                validTokenFor("CREATE"));

        ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditService).record(captor.capture());
        AuditEntry entry = captor.getValue();
        assertThat(entry.getAction()).isEqualTo(AuditAction.FACT_STORED);
        assertThat(entry.getResourceType()).isEqualTo(AuditResourceType.USER_FACT);
        assertThat(entry.getTenantId()).isEqualTo(TENANT);
        assertThat(entry.getActorId()).isEqualTo(USER);
    }

    @Test
    void storeFactReturnsInvalidInputOnBlankContent() {
        assertThat(service.storeFact(
                new StoreFactCommand.UserDirect(TENANT, USER, "", "general", null),
                validTokenFor("CREATE")))
                .isInstanceOf(MemoryOperationResult.InvalidInput.class);
        assertThat(service.storeFact(
                new StoreFactCommand.UserDirect(TENANT, USER, "  ", "general", null),
                validTokenFor("CREATE")))
                .isInstanceOf(MemoryOperationResult.InvalidInput.class);
        assertThat(service.storeFact(
                new StoreFactCommand.UserDirect(TENANT, USER, null, "general", null),
                validTokenFor("CREATE")))
                .isInstanceOf(MemoryOperationResult.InvalidInput.class);

        verify(repository, never()).save(any());
    }

    @Test
    void storeFactReturnsQuotaExceededAtCapacity() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(500L);

        MemoryOperationResult result = service.storeFact(
                new StoreFactCommand.UserDirect(TENANT, USER, "fact", "general", null),
                validTokenFor("CREATE"));

        assertThat(result).isInstanceOf(MemoryOperationResult.QuotaExceeded.class);
        verify(repository, never()).save(any());
    }

    @Test
    void storeFactNormalizesUnknownCategory() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        MemoryOperationResult result = service.storeFact(
                new StoreFactCommand.UserDirect(TENANT, USER, "fact", "UNKNOWN_CAT", null),
                validTokenFor("CREATE"));

        assertThat(((MemoryOperationResult.Stored) result).fact().getCategory()).isEqualTo("general");
    }

    @Test
    void storeFactNormalizesNullCategory() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        MemoryOperationResult result = service.storeFact(
                new StoreFactCommand.UserDirect(TENANT, USER, "fact", null, null),
                validTokenFor("CREATE"));

        assertThat(((MemoryOperationResult.Stored) result).fact().getCategory()).isEqualTo("uncategorized");
    }

    @Test
    void storeFactNormalizesBlankCategory() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        MemoryOperationResult result = service.storeFact(
                new StoreFactCommand.UserDirect(TENANT, USER, "fact", "  ", null),
                validTokenFor("CREATE"));

        assertThat(((MemoryOperationResult.Stored) result).fact().getCategory()).isEqualTo("uncategorized");
    }

    @Test
    void storeFactAcceptsCaseInsensitiveCategory() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        MemoryOperationResult result = service.storeFact(
                new StoreFactCommand.UserDirect(TENANT, USER, "fact", "PREFERENCE", null),
                validTokenFor("CREATE"));

        assertThat(((MemoryOperationResult.Stored) result).fact().getCategory()).isEqualTo("preference");
    }

    @Test
    void forgetByDescriptionSoftDeletesSingleHighConfidenceMatch() {
        UserFact match = new UserFact(
                TENANT, USER, "Likes Python programming", "preference",
                null, null, null);
        UserFact noMatch = new UserFact(
                TENANT, USER, "Lives in Berlin", "location",
                null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(match, noMatch));

        MemoryOperationResult result = service.forgetByDescriptionV2(TENANT, USER, null, "Python programming", "tc-forget", null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

        assertThat(result).isInstanceOf(MemoryOperationResult.Forgotten.class);
        assertThat(((MemoryOperationResult.Forgotten) result).count()).isEqualTo(1);
        assertThat(match.isForgotten()).isTrue();
        assertThat(match.getForgottenAt()).isNotNull();
        assertThat(match.getForgottenBy()).isEqualTo("assistant");
        assertThat(noMatch.isForgotten()).isFalse();
        verify(repository).save(match);
    }

    @Test
    void forgetByDescriptionV2ReturnsNeedsClarificationForMultipleMatches() {
        UserFact a = new UserFact(TENANT, USER, "Java dev", "profession", null, null, null);
        UserFact b = new UserFact(TENANT, USER, "Java lover", "preference", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(a, b));

        MemoryOperationResult result = service.forgetByDescriptionV2(
                TENANT, USER, null, "Java", "tc-forget", null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

        assertThat(result).isInstanceOf(MemoryOperationResult.NeedsClarification.class);
        var nc = (MemoryOperationResult.NeedsClarification) result;
        assertThat(nc.candidates()).containsExactly(a, b);
        assertThat(a.isForgotten()).isFalse();
        assertThat(b.isForgotten()).isFalse();
    }

    @Test
    void forgetByDescriptionV2ReturnsNoMatchesOnNoMatches() {
        UserFact fact = new UserFact(
                TENANT, USER, "Likes Rust", "preference", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(fact));

        MemoryOperationResult result = service.forgetByDescriptionV2(TENANT, USER, null, "Python", "tc-forget", null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

        assertThat(result).isInstanceOf(MemoryOperationResult.NoMatches.class);
        assertThat(fact.isForgotten()).isFalse();
    }

    @Test
    void forgetByDescriptionV2ReturnsNoMatchesOnBlankDescription() {
        assertThat(service.forgetByDescriptionV2(TENANT, USER, null, "", "tc-forget", null,
                Instant.now(), "test-reservation", Instant.now().plusSeconds(300)))
                .isInstanceOf(MemoryOperationResult.NoMatches.class);
        assertThat(service.forgetByDescriptionV2(TENANT, USER, null, null, "tc-forget", null,
                Instant.now(), "test-reservation", Instant.now().plusSeconds(300)))
                .isInstanceOf(MemoryOperationResult.NoMatches.class);
    }

    @Test
    void forgetByDescriptionV2IsCaseInsensitive() {
        UserFact fact = new UserFact(
                TENANT, USER, "Likes PYTHON a lot", "preference", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(fact));

        MemoryOperationResult result = service.forgetByDescriptionV2(TENANT, USER, null, "likes python", "tc-forget", null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

        assertThat(result).isInstanceOf(MemoryOperationResult.Forgotten.class);
        assertThat(fact.isForgotten()).isTrue();
    }

    @Test
    void forgetByIdV2SoftDeletesFact() {
        UserFact fact = new UserFact(
                TENANT, USER, "fact", "general", null, null, null);

        when(repository.findByIdAndTenantIdAndUserId(fact.getId(), TENANT, USER))
                .thenReturn(Optional.of(fact));

        MemoryOperationResult result = service.forgetByIdV2(
                TENANT, USER, fact.getId(), null, ActorType.USER,
                validTokenFor("FORGET_BY_ID"));

        assertThat(result).isInstanceOf(MemoryOperationResult.Forgotten.class);
        assertThat(fact.isForgotten()).isTrue();
        assertThat(fact.getForgottenAt()).isNotNull();
        verify(repository).save(fact);
        verify(auditService).record(
                argThat(entry -> entry.getAction() == AuditAction.FACT_FORGOTTEN));
    }

    @Test
    void forgetByIdV2ReturnsNotFoundWhenMissing() {
        when(repository.findByIdAndTenantIdAndUserId("x", TENANT, USER))
                .thenReturn(Optional.empty());

        MemoryOperationResult result = service.forgetByIdV2(
                TENANT, USER, "x", null, ActorType.USER,
                validTokenFor("FORGET_BY_ID"));
        assertThat(result).isInstanceOf(MemoryOperationResult.NotFound.class);
        verify(repository, never()).save(any());
    }

    @Test
    void forgetByIdV2ReturnsAlreadyForgottenWhenAlreadyForgotten() {
        UserFact fact = new UserFact(
                TENANT, USER, "fact", "general", null, null, null);
        fact.setForgotten(true);

        when(repository.findByIdAndTenantIdAndUserId(fact.getId(), TENANT, USER))
                .thenReturn(Optional.of(fact));

        MemoryOperationResult result = service.forgetByIdV2(
                TENANT, USER, fact.getId(), null, ActorType.USER,
                validTokenFor("FORGET_BY_ID"));
        assertThat(result).isInstanceOf(MemoryOperationResult.AlreadyForgotten.class);
        assertThat(((MemoryOperationResult.AlreadyForgotten) result).factId())
                .isEqualTo(fact.getId());
        verify(repository, never()).save(any());
    }

    @Test
    void retrieveForContextReturnsRecencyOrderWithoutQuery() {
        UserFact a = new UserFact(TENANT, USER, "fact a", "general", null, null, null);
        UserFact b = new UserFact(TENANT, USER, "fact b", "general", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(b, a));

        List<UserFact> result = service.retrieveForContext(TENANT, USER, null, null, 10, null);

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

        List<UserFact> result = service.retrieveForContext(TENANT, USER, null, null, 2, null);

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
                TENANT, USER, null, "Java Python", 10, null);

        assertThat(result.get(0)).isSameAs(high);
    }

    @Test
    void retrieveForContextReturnsEmptyForNoFacts() {
        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of());

        List<UserFact> result = service.retrieveForContext(TENANT, USER, null, "query", 10, null);

        assertThat(result).isEmpty();
    }

    @Test
    void retrieveForContextWithBlankQueryUsesRecency() {
        UserFact a = new UserFact(TENANT, USER, "fact a", "general", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(a));

        List<UserFact> result = service.retrieveForContext(TENANT, USER, null, "  ", 10, null);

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
    void storeFactReturnsInvalidInputWhenContentTooLong() {
        String longContent = "x".repeat(PersonalMemoryService.MAX_CONTENT_LENGTH + 1);

        assertThat(service.storeFact(
                new StoreFactCommand.UserDirect(TENANT, USER, longContent, "general", null),
                validTokenFor("CREATE")))
                .isInstanceOf(MemoryOperationResult.InvalidInput.class);
        verify(repository, never()).save(any());
    }

    @Test
    void storeFactAcceptsContentAtMaxLength() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        String maxContent = "x".repeat(PersonalMemoryService.MAX_CONTENT_LENGTH);
        MemoryOperationResult result = service.storeFact(
                new StoreFactCommand.UserDirect(TENANT, USER, maxContent, "general", null),
                validTokenFor("CREATE"));

        assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);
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

        MemoryOperationResult result = service.forgetByDescriptionV2(TENANT, USER, null, "Python programming", "tc-forget", null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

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
                TENANT, USER, null, "Java", 10, null);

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
                TENANT, USER, null, "unrelated query", 10, null);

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

            List<UserFact> result = service.retrieveForContext(TENANT, USER, null, null, 10, null);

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

            List<UserFact> result = service.retrieveForContext(TENANT, USER, PROJECT_A, null, 10, null);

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

            List<UserFact> result = service.retrieveForContext(TENANT, USER, PROJECT_A, null, 10, null);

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
                    TENANT, USER, PROJECT_A, "Java Python", 10, null);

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

            List<UserFact> result = service.retrieveForContext(TENANT, USER, PROJECT_A, null, 10, null);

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

            List<UserFact> result = service.retrieveForContext(TENANT, USER, PROJECT_A, null, 10, null);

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

            List<UserFact> result = service.retrieveForContext(TENANT, USER, PROJECT_A, null, 10, null);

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

            List<UserFact> result = service.retrieveForContext(TENANT, USER, PROJECT_A, null, 10, null);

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

            List<UserFact> result = service.retrieveForContext(TENANT, USER, PROJECT_A, null, 3, null);

            assertThat(result).hasSize(3);
        }
    }

    @Nested
    class ProjectScopedForget {

        @Test
        void globalContextOnlyForgetsGlobalFacts() {
            UserFact globalFact = new UserFact(TENANT, USER, "Likes Python programming", "preference", null, null, null);

            when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), any(Pageable.class)))
                    .thenReturn(List.of(globalFact));

            MemoryOperationResult result = service.forgetByDescriptionV2(TENANT, USER, null, "Likes Python", "tc-forget", null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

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

            MemoryOperationResult result = service.forgetByDescriptionV2(TENANT, USER, null, "Python", "tc-forget", null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

            assertThat(result).isInstanceOf(MemoryOperationResult.NoMatches.class);
            verify(repository, never())
                    .findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
                            any(), any(), any(), any(Pageable.class));
        }

        @Test
        void projectContextReturnsNeedsClarificationForMultipleMatches() {
            UserFact globalFact = new UserFact(TENANT, USER, "Likes Python globally", "preference", null, null, null);
            UserFact projectFact = new UserFact(TENANT, USER, "Python in project", "preference", null, PROJECT_A, null);

            when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), any(Pageable.class)))
                    .thenReturn(List.of(globalFact));
            when(repository.findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), eq(PROJECT_A), any(Pageable.class)))
                    .thenReturn(List.of(projectFact));

            MemoryOperationResult result = service.forgetByDescriptionV2(
                    TENANT, USER, PROJECT_A, "Python", "tc-forget", null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

            assertThat(result).isInstanceOf(MemoryOperationResult.NeedsClarification.class);
            var nc = (MemoryOperationResult.NeedsClarification) result;
            assertThat(nc.candidates()).containsExactlyInAnyOrder(globalFact, projectFact);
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

            service.forgetByDescriptionV2(TENANT, USER, PROJECT_A, "Python", "tc-forget", null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

            verify(repository, never())
                    .findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
                            eq(TENANT), eq(USER), eq(PROJECT_B), any(Pageable.class));
        }
    }

    // ── A1: Provenance roundtrip via storeFactV2 ──────────────────────

    @Test
    void storeFactV2SetsProvenanceFieldsOnCreatedFact() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        MemoryOperationResult result = service.storeFactV2(
                TENANT, USER, "Uses IntelliJ", "technical_skill",
                "conv1", "proj1", 0.9,
                OriginAuthor.ASSISTANT, ExtractionMethod.TOOL_EXTRACTION, null, null, null, null, List.of(), null, null, null, null, null);

        assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);
        UserFact fact = ((MemoryOperationResult.Stored) result).fact();
        assertThat(fact.getOriginAuthor()).isEqualTo("assistant");
        assertThat(fact.getExtractionMethod()).isEqualTo("tool_extraction");
        assertThat(fact.getContentVersion()).isEqualTo(1);
    }

    @Test
    void storeFactV2WithUserDirectProvenance() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        MemoryOperationResult result = service.storeFactV2(
                TENANT, USER, "Prefers dark mode", "preference",
                null, null, null,
                OriginAuthor.USER, ExtractionMethod.USER_DIRECT, null, null, null, null, List.of(), null, null, null, null, null);

        assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);
        UserFact fact = ((MemoryOperationResult.Stored) result).fact();
        assertThat(fact.getOriginAuthor()).isEqualTo("user");
        assertThat(fact.getExtractionMethod()).isEqualTo("user_direct");
    }

    // ── A2: Version conflict on updateFactV2 ──────────────────────────

    @Test
    void updateFactV2ReturnsVersionConflictOnStalExpectedVersion() {
        UserFact existing = new UserFact(TENANT, USER, "Old content", "preference",
                "conv1", null, null);
        existing.updateContent("Current content", ActorType.USER);
        // existing.getContentVersion() is now 2
        when(repository.findByIdAndTenantIdAndUserId("fact-1", TENANT, USER))
                .thenReturn(Optional.of(existing));

        MemoryOperationResult result = service.updateFactV2(
                TENANT, USER, "fact-1", "New content", null,
                existing.getVersion() + 999L, ActorType.USER,
                validTokenFor("UPDATE"));

        assertThat(result).isInstanceOf(MemoryOperationResult.VersionConflict.class);
    }

    // ── A4: Disambiguation — 0/1/multi matches in forgetByDescriptionV2 ──

    @Test
    void forgetByDescriptionV2ReturnsNoMatchesWhenNoneFound() {
        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of());

        MemoryOperationResult result = service.forgetByDescriptionV2(
                TENANT, USER, null, "nonexistent", "tc-forget", null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

        assertThat(result).isInstanceOf(MemoryOperationResult.NoMatches.class);
    }

    @Test
    void forgetByDescriptionV2AutoDeletesSingleHighConfidenceMatch() {
        UserFact match = new UserFact(TENANT, USER, "my email is test@example.com",
                "identity", null, null, null);
        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(match));

        MemoryOperationResult result = service.forgetByDescriptionV2(
                TENANT, USER, null, "my email", "tc-forget", null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

        assertThat(result).isInstanceOf(MemoryOperationResult.Forgotten.class);
        assertThat(match.isForgotten()).isTrue();
        assertThat(match.getForgottenBy()).isEqualTo("assistant");
    }

    @Test
    void forgetByDescriptionV2ReturnsNeedsClarificationForTwoOrMoreMatches() {
        UserFact fact1 = new UserFact(TENANT, USER, "work email is work@test.com",
                "identity", null, null, null);
        UserFact fact2 = new UserFact(TENANT, USER, "personal email is me@test.com",
                "identity", null, null, null);
        when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(List.of(fact1, fact2));

        MemoryOperationResult result = service.forgetByDescriptionV2(
                TENANT, USER, null, "email", "tc-forget", null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

        assertThat(result).isInstanceOf(MemoryOperationResult.NeedsClarification.class);
        var nc = (MemoryOperationResult.NeedsClarification) result;
        assertThat(nc.candidates()).hasSize(2);
        assertThat(fact1.isForgotten()).isFalse();
        assertThat(fact2.isForgotten()).isFalse();
    }

    // ── A5: User correction protection ────────────────────────────────

    @Test
    void updateFactV2RejectsAssistantOverwriteOfUserCorrection() {
        UserFact existing = new UserFact(TENANT, USER, "User corrected content",
                "preference", "conv1", null, null);
        existing.setOriginAuthor("user");
        existing.setExtractionMethod("correction");
        when(repository.findByIdAndTenantIdAndUserId("fact-1", TENANT, USER))
                .thenReturn(Optional.of(existing));

        MemoryOperationResult result = service.updateFactV2(
                TENANT, USER, "fact-1", "Assistant override attempt", null,
                null, ActorType.ASSISTANT, validTokenFor("UPDATE"));

        assertThat(result).isInstanceOf(MemoryOperationResult.InvalidInput.class);
        var inv = (MemoryOperationResult.InvalidInput) result;
        assertThat(inv.field()).isEqualTo("actor");
    }

    // ── A6: Quota from config, QuotaExceeded result ───────────────────

    @Test
    void storeFactV2ReturnsQuotaExceededWhenAtConfigLimit() {
        MemoryModuleConfig limitedConfig = new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.ACTIVE, true, true, 10, 10, 0.2, 1.5, 0.92, 120, 300, 300, 500, true,
                "instruction", "opening", "");
        when(configResolver.resolve(TENANT)).thenReturn(limitedConfig);
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(10L);

        MemoryOperationResult result = service.storeFactV2(
                TENANT, USER, "One more fact", "general",
                null, null, null,
                OriginAuthor.USER, ExtractionMethod.USER_DIRECT, null, null, null, null, List.of(), null, null, null, null, null);

        assertThat(result).isInstanceOf(MemoryOperationResult.QuotaExceeded.class);
        var qe = (MemoryOperationResult.QuotaExceeded) result;
        assertThat(qe.current()).isEqualTo(10);
        assertThat(qe.max()).isEqualTo(10);
    }

    // ── A7: Import provenance and no resurrection ─────────────────────

    @Test
    void importSetsExtractionMethodAndTrustBoundary() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        MemoryImportRequest importReq = new MemoryImportRequest(
                1, TENANT,
                List.of(new MemoryImportEntry(
                        "id-1", "Imported fact", "general", "ai",
                        null, null, 1L, 1, "assistant", "tool_extraction",
                        null, null, null, null, null, null)));

        MemoryImportResponse resp = service.importFacts(TENANT, USER, importReq).summary();

        assertThat(resp.imported()).isEqualTo(1);
        ArgumentCaptor<UserFact> captor = ArgumentCaptor.forClass(UserFact.class);
        verify(repository).save(captor.capture());
        UserFact saved = captor.getValue();
        assertThat(saved.getExtractionMethod()).isEqualTo("import");
        // Trust boundary: origin is always "unknown", claimed value in metadata.
        assertThat(saved.getOriginAuthor()).isEqualTo("unknown");
        assertThat(saved.getLastModifiedBy()).isEqualTo("import");
        assertThat(saved.getMetadata()).contains("claimed_origin_author");
        assertThat(saved.getMetadata()).contains("assistant");
    }

    @Test
    void importDoesNotResurrectForgottenFacts() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.existsForgottenWithContent(eq(TENANT), eq(USER), org.mockito.ArgumentMatchers.isNull(), any()))
                .thenReturn(true);

        MemoryImportRequest importReq = new MemoryImportRequest(
                1, TENANT,
                List.of(new MemoryImportEntry(
                        "id-2", "Previously forgotten fact", "general", "ai",
                        null, null, 1L, 1, null, null,
                        null, null, null, null, null, null)));

        MemoryImportResponse resp = service.importFacts(TENANT, USER, importReq).summary();

        assertThat(resp.imported()).isEqualTo(0);
        assertThat(resp.skipped()).isEqualTo(1);
        assertThat(resp.skippedResurrection()).isEqualTo(1);
        verify(repository, never()).save(any(UserFact.class));
    }

    @Test
    void importDoesNotResurrectSupersededCorrectedContent() {
        // Scenario: create "Живу в Ханое" → export → correct to "Живу в Нячанге" → forget
        // → import stale export with "Живу в Ханое". Must be blocked.
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        // The forgotten fact has the CORRECTED content "Живу в Нячанге",
        // so direct content match against "живу в ханое" returns false.
        when(repository.existsForgottenWithContent(eq(TENANT), eq(USER), org.mockito.ArgumentMatchers.isNull(), any()))
                .thenReturn(false);
        // But the correction record links originalContent="Живу в Ханое" to a forgotten fact.
        when(correctionRepository.existsSupersededContentInScope(
                eq(TENANT), eq(USER), org.mockito.ArgumentMatchers.isNull(), eq("живу в ханое")))
                .thenReturn(true);

        MemoryImportRequest req = new MemoryImportRequest(
                2, TENANT,
                List.of(new MemoryImportEntry(
                        null, "Живу в Ханое", "location", null,
                        null, null, null, null, null, null,
                        null, null, null, null, null, null)));

        MemoryImportResponse resp = service.importFacts(TENANT, USER, req).summary();

        assertThat(resp.imported()).isEqualTo(0);
        assertThat(resp.skipped()).isEqualTo(1);
        assertThat(resp.skippedResurrection()).isEqualTo(1);
        verify(repository, never()).save(any(UserFact.class));
    }

    @Test
    void importRejectsNullEntryWithoutAbortingBatch() {
        MemoryImportRequest request = new MemoryImportRequest(
                2, TENANT, java.util.Collections.singletonList(null));
        MemoryImportResponse result = service.importFacts(TENANT, USER, request).summary();
        assertThat(result.imported()).isZero();
        assertThat(result.skippedValidation()).isEqualTo(1);
        verify(repository, never()).save(any(UserFact.class));
    }

    @Test
    void importRejectsUnknownVersion() {
        MemoryImportRequest req = new MemoryImportRequest(
                99, TENANT,
                List.of(new MemoryImportEntry(
                        null, "some fact", "general", null,
                        null, null, null, null, null, null,
                        null, null, null, null, null, null)));

        MemoryImportResponse resp = service.importFacts(TENANT, USER, req).summary();

        assertThat(resp.skippedValidation()).isEqualTo(1);
        assertThat(resp.imported()).isEqualTo(0);
        assertThat(resp.message()).contains("Unsupported import version");
    }

    @Test
    void importAcceptsVersion2() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        MemoryImportRequest req = new MemoryImportRequest(
                2, TENANT,
                List.of(new MemoryImportEntry(
                        null, "v2 fact", "general", "import",
                        null, null, null, null, null, null,
                        null, null, null, null, null, null)));

        MemoryImportResponse resp = service.importFacts(TENANT, USER, req).summary();

        assertThat(resp.imported()).isEqualTo(1);
    }

    @Test
    void importScopeAwareDedup_globalDoesNotMatchProject() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        // Global scope has the content already.
        when(repository.existsActiveGlobalWithContent(eq(TENANT), eq(USER), any()))
                .thenReturn(true);
        // Project scope does NOT have it.
        when(repository.existsActiveProjectWithContent(
                eq(TENANT), eq(USER), eq("proj-x"), any()))
                .thenReturn(false);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        MemoryImportRequest req = new MemoryImportRequest(
                2, TENANT, List.of(
                new MemoryImportEntry(null, "same content", "general", null,
                        "proj-x", null, null, null, null, null,
                        null, null, null, null, null, null)));

        MemoryImportResponse resp = service.importFacts(TENANT, USER, req).summary();

        // Project-scoped fact should still be imported despite global duplicate.
        assertThat(resp.imported()).isEqualTo(1);
    }

    @Test
    void importPerReasonSkipCounts() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        // First entry: duplicate
        when(repository.existsActiveGlobalWithContent(
                eq(TENANT), eq(USER), eq("dup content")))
                .thenReturn(true);
        // Second entry: not duplicate, but forgotten
        when(repository.existsActiveGlobalWithContent(
                eq(TENANT), eq(USER), eq("forgotten content")))
                .thenReturn(false);
        when(repository.existsForgottenWithContent(
                eq(TENANT), eq(USER), org.mockito.ArgumentMatchers.isNull(), eq("forgotten content")))
                .thenReturn(true);
        // Third entry: project denied
        when(projectAccessPolicy.canAccess(eq(TENANT), eq(USER), eq("denied-proj")))
                .thenReturn(false);

        MemoryImportRequest req = new MemoryImportRequest(
                2, TENANT, List.of(
                new MemoryImportEntry(null, "Dup content", "general", null,
                        null, null, null, null, null, null,
                        null, null, null, null, null, null),
                new MemoryImportEntry(null, "Forgotten content", "general", null,
                        null, null, null, null, null, null,
                        null, null, null, null, null, null),
                new MemoryImportEntry(null, "Denied content", "general", null,
                        "denied-proj", null, null, null, null, null,
                        null, null, null, null, null, null)));

        MemoryImportResponse resp = service.importFacts(TENANT, USER, req).summary();

        assertThat(resp.skippedDuplicate()).isEqualTo(1);
        assertThat(resp.skippedResurrection()).isEqualTo(1);
        assertThat(resp.skippedProjectDenied()).isEqualTo(1);
        assertThat(resp.skipped()).isEqualTo(3);
        assertThat(resp.imported()).isEqualTo(0);
    }

    @Test
    void importIntraBatchDedup() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        MemoryImportRequest req = new MemoryImportRequest(
                2, TENANT, List.of(
                new MemoryImportEntry(null, "Same fact", "general", null,
                        null, null, null, null, null, null,
                        null, null, null, null, null, null),
                new MemoryImportEntry(null, "Same fact", "general", null,
                        null, null, null, null, null, null,
                        null, null, null, null, null, null)));

        MemoryImportResponse resp = service.importFacts(TENANT, USER, req).summary();

        assertThat(resp.imported()).isEqualTo(1);
        assertThat(resp.skippedDuplicate()).isEqualTo(1);
    }

    // ── Authorization acceptance tests ───────────────────────────────

    @Nested
    class AuthorizationBoundary {

        @Test
        void storeFactV2RejectsInaccessibleProject() {
            when(projectAccessPolicy.canAccess(TENANT, USER, "secret-proj"))
                    .thenReturn(false);

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "some fact", "general",
                    null, "secret-proj", null,
                    OriginAuthor.USER, ExtractionMethod.USER_DIRECT, null, null, null, null, List.of(), null, null, null, null, null);

            assertThat(result).isInstanceOf(MemoryOperationResult.Unauthorized.class);
            var u = (MemoryOperationResult.Unauthorized) result;
            assertThat(u.reason()).contains("project");
            verify(repository, never()).save(any());
        }

        @Test
        void storeFactV2AllowsNullProject() {
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(repository.save(any(UserFact.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "global fact", "general",
                    null, null, null,
                    OriginAuthor.USER, ExtractionMethod.USER_DIRECT, null, null, null, null, List.of(), null, null, null, null, null);

            assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);
        }

        @Test
        void storeFactV2AllowsBlankProject() {
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(repository.save(any(UserFact.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "global fact", "general",
                    null, "  ", null,
                    OriginAuthor.USER, ExtractionMethod.USER_DIRECT, null, null, null, null, List.of(), null, null, null, null, null);

            assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);
        }

        @Test
        void importSkipsFactsWithInaccessibleProject() {
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(projectAccessPolicy.canAccess(eq(TENANT), eq(USER), eq("allowed-proj")))
                    .thenReturn(true);
            when(projectAccessPolicy.canAccess(eq(TENANT), eq(USER), eq("forbidden-proj")))
                    .thenReturn(false);
            when(repository.save(any(UserFact.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            MemoryImportRequest req = new MemoryImportRequest(
                    1, TENANT, List.of(
                    new MemoryImportEntry("e1", "Allowed fact", "general", "ai",
                            "allowed-proj", null, 1L, 1, "user", "user_direct",
                            null, null, null, null, null, null),
                    new MemoryImportEntry("e2", "Forbidden fact", "general", "ai",
                            "forbidden-proj", null, 1L, 1, "user", "user_direct",
                            null, null, null, null, null, null)));

            MemoryImportResponse resp = service.importFacts(TENANT, USER, req).summary();

            assertThat(resp.imported()).isEqualTo(1);
            assertThat(resp.skippedProjectDenied()).isEqualTo(1);
        }

        @Test
        void importAllowsFactsWithNullProject() {
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(repository.save(any(UserFact.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            MemoryImportRequest req = new MemoryImportRequest(
                    1, TENANT, List.of(
                    new MemoryImportEntry("e3", "Global fact", "general", "ai",
                            null, null, 1L, 1, null, null,
                            null, null, null, null, null, null)));

            MemoryImportResponse resp = service.importFacts(TENANT, USER, req).summary();

            assertThat(resp.imported()).isEqualTo(1);
        }
    }

    // ── Content dedup returns actual duplicate ─────────────────────

    @Test
    void contentDedup_returnsExistingFactInAlreadyApplied() {
        UserFact existing = new UserFact(TENANT, USER, "I love pizza",
                "preference", null, null, null);
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(1L);
        when(repository.findActiveGlobalWithContent(
                eq(TENANT), eq(USER), eq("i love pizza")))
                .thenReturn(Optional.of(existing));
        when(deduplicationService.evaluate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new MemoryDeduplicationService.DedupDecision.NoOpDedup(existing.getId()));
        when(repository.findByIdAndTenantIdAndUserId(existing.getId(), TENANT, USER))
                .thenReturn(Optional.of(existing));

        MemoryOperationResult result = service.storeFactV2(
                TENANT, USER, "I love pizza", "preference",
                null, null, null,
                OriginAuthor.USER, ExtractionMethod.USER_DIRECT, null, null, null, null, List.of(), null, null, null, null, null);

        assertThat(result).isInstanceOf(MemoryOperationResult.AlreadyApplied.class);
        var aa = (MemoryOperationResult.AlreadyApplied) result;
        assertThat(aa.existing()).isNotNull();
        assertThat(aa.existing().getContent()).isEqualTo("I love pizza");
        assertThat(aa.existing().getId()).isEqualTo(existing.getId());
    }

    // ── Quota acceptance tests ───────────────────────────────────────

    @Nested
    class QuotaEnforcement {

        @Test
        void failClosedQuotaBlocksAllStoresWhenConfigThrows() {
            when(configResolver.resolve(TENANT)).thenThrow(new RuntimeException("config unavailable"));

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "new fact", "general",
                    null, null, null,
                    OriginAuthor.USER, ExtractionMethod.USER_DIRECT, null, null, null, null, List.of(), null, null, null, null, null);

            assertThat(result).isInstanceOf(MemoryOperationResult.QuotaExceeded.class);
            var qe = (MemoryOperationResult.QuotaExceeded) result;
            assertThat(qe.max()).isEqualTo(PersonalMemoryService.FAIL_CLOSED_QUOTA);
            verify(repository, never()).save(any());
        }

        @Test
        void failClosedQuotaBlocksAllStoresForNegativeMax() {
            MemoryModuleConfig negativeConfig = new MemoryModuleConfig(
                    MemoryModuleConfig.ConfigState.ACTIVE, true, true, -1, 10, 0.2, 1.5, 0.92, 120, 300, 300, 500, true,
                    "instruction", "opening", "");
            when(configResolver.resolve(TENANT)).thenReturn(negativeConfig);

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "new fact", "general",
                    null, null, null,
                    OriginAuthor.USER, ExtractionMethod.USER_DIRECT, null, null, null, null, List.of(), null, null, null, null, null);

            assertThat(result).isInstanceOf(MemoryOperationResult.QuotaExceeded.class);
            var qe = (MemoryOperationResult.QuotaExceeded) result;
            assertThat(qe.max()).isEqualTo(0);
        }

        @Test
        void quotaAllowsZeroConfigExplicitly() {
            MemoryModuleConfig zeroConfig = new MemoryModuleConfig(
                    MemoryModuleConfig.ConfigState.ACTIVE, true, true, 0, 10, 0.2, 1.5, 0.92, 120, 300, 300, 500, true,
                    "instruction", "opening", "");
            when(configResolver.resolve(TENANT)).thenReturn(zeroConfig);
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "new fact", "general",
                    null, null, null,
                    OriginAuthor.USER, ExtractionMethod.USER_DIRECT, null, null, null, null, List.of(), null, null, null, null, null);

            assertThat(result).isInstanceOf(MemoryOperationResult.QuotaExceeded.class);
        }

        @Test
        void storeFactV2UsesMemoryQuotaLockNamespace() {
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(repository.save(any(UserFact.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            service.storeFactV2(
                    TENANT, USER, "fact", "general",
                    null, null, null,
                    OriginAuthor.USER, ExtractionMethod.USER_DIRECT, null, null, null, null, List.of(), null, null, null, null, null);

            verify(advisoryLockService).acquireLock("memory_quota", TENANT, USER);
        }

        @Test
        void importFactsUsesMemoryQuotaLockNamespace() {
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(repository.save(any(UserFact.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            MemoryImportRequest req = new MemoryImportRequest(
                    1, TENANT, List.of(
                    new MemoryImportEntry("e1", "some fact", "general", "ai",
                            null, null, 1L, 1, null, null, null, null,
                            null, null, null, null)));
            service.importFacts(TENANT, USER, req).summary();

            verify(advisoryLockService).acquireLock("memory_quota", TENANT, USER);
        }

        @Test
        void importStopsAcceptingFactsAtQuota() {
            MemoryModuleConfig smallConfig = new MemoryModuleConfig(
                    MemoryModuleConfig.ConfigState.ACTIVE, true, true, 2, 10, 0.2, 1.5, 0.92, 120, 300, 300, 500, true,
                    "instruction", "opening", "");
            when(configResolver.resolve(TENANT)).thenReturn(smallConfig);
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(1L);
            when(repository.save(any(UserFact.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            MemoryImportRequest req = new MemoryImportRequest(
                    1, TENANT, List.of(
                    new MemoryImportEntry("e1", "first", "general", "ai",
                            null, null, 1L, 1, null, null, null, null,
                            null, null, null, null),
                    new MemoryImportEntry("e2", "second", "general", "ai",
                            null, null, 1L, 1, null, null, null, null,
                            null, null, null, null),
                    new MemoryImportEntry("e3", "third", "general", "ai",
                            null, null, 1L, 1, null, null, null, null,
                            null, null, null, null)));

            MemoryImportResponse resp = service.importFacts(TENANT, USER, req).summary();

            assertThat(resp.imported()).isEqualTo(1);
            assertThat(resp.skippedQuotaExceeded()).isEqualTo(2);
        }
    }

    // ── Safe forgetting acceptance tests ─────────────────────────────

    @Nested
    class SafeForgetting {

        @Test
        void singleWordDescriptionReturnsNeedsClarification() {
            UserFact fact = new UserFact(TENANT, USER, "my email is test@test.com",
                    "identity", null, null, null);
            when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), any(Pageable.class)))
                    .thenReturn(List.of(fact));

            MemoryOperationResult result = service.forgetByDescriptionV2(
                    TENANT, USER, null, "email", "tc-forget", null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

            assertThat(result).isInstanceOf(MemoryOperationResult.NeedsClarification.class);
            assertThat(fact.isForgotten()).isFalse();
        }

        @Test
        void highConfidenceMultiWordDescriptionAutoDeletes() {
            UserFact fact = new UserFact(TENANT, USER, "my email is test@test.com",
                    "identity", null, null, null);
            when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), any(Pageable.class)))
                    .thenReturn(List.of(fact));

            MemoryOperationResult result = service.forgetByDescriptionV2(
                    TENANT, USER, null, "my email", "tc-forget", null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

            assertThat(result).isInstanceOf(MemoryOperationResult.Forgotten.class);
            assertThat(fact.isForgotten()).isTrue();
        }

        @Test
        void lowCoverageMultiWordDescriptionReturnsNeedsClarification() {
            // Both "long" and "fact" appear in content → match found by keyword search.
            // Coverage: 2 of 10 fact words matched (0.2) < 0.5 → low confidence.
            UserFact fact = new UserFact(TENANT, USER,
                    "long fact content with many words that are mostly different",
                    "general", null, null, null);
            when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), any(Pageable.class)))
                    .thenReturn(List.of(fact));

            MemoryOperationResult result = service.forgetByDescriptionV2(
                    TENANT, USER, null, "long fact", "tc-forget", null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

            assertThat(result).isInstanceOf(MemoryOperationResult.NeedsClarification.class);
        }

        @Test
        void exactMatchAlwaysAutoDeletes() {
            UserFact fact = new UserFact(TENANT, USER, "X",
                    "general", null, null, null);
            when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), any(Pageable.class)))
                    .thenReturn(List.of(fact));

            MemoryOperationResult result = service.forgetByDescriptionV2(
                    TENANT, USER, null, "X", "tc-forget", null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

            assertThat(result).isInstanceOf(MemoryOperationResult.Forgotten.class);
        }

        @Test
        void v2ReturnsNeedsClarificationForLowConfidenceSingleMatch() {
            UserFact fact = new UserFact(TENANT, USER, "my email is test@test.com",
                    "identity", null, null, null);
            when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), any(Pageable.class)))
                    .thenReturn(List.of(fact));

            MemoryOperationResult result = service.forgetByDescriptionV2(TENANT, USER, null, "email", "tc-forget", null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

            assertThat(result).isInstanceOf(MemoryOperationResult.NeedsClarification.class);
            assertThat(fact.isForgotten()).isFalse();
        }
    }

    // ── isHighConfidenceMatch unit tests ─────────────────────────────

    @Nested
    class HighConfidenceMatchLogic {

        @Test
        void exactMatchReturnsTrue() {
            assertThat(PersonalMemoryService.isHighConfidenceMatch(
                    "my email", "my email")).isTrue();
        }

        @Test
        void exactMatchCaseInsensitive() {
            assertThat(PersonalMemoryService.isHighConfidenceMatch(
                    "My Email", "my email")).isTrue();
        }

        @Test
        void singleWordDescriptionReturnsFalse() {
            assertThat(PersonalMemoryService.isHighConfidenceMatch(
                    "email", "my email is test@test.com")).isFalse();
        }

        @Test
        void multiWordHighCoverageReturnsTrue() {
            assertThat(PersonalMemoryService.isHighConfidenceMatch(
                    "likes python programming", "Likes Python programming")).isTrue();
        }

        @Test
        void multiWordLowCoverageReturnsFalse() {
            assertThat(PersonalMemoryService.isHighConfidenceMatch(
                    "likes python",
                    "long fact content with many totally different words")).isFalse();
        }

        @Test
        void nullDescriptionReturnsFalse() {
            assertThat(PersonalMemoryService.isHighConfidenceMatch(
                    null, "some content")).isFalse();
        }

        @Test
        void nullContentReturnsFalse() {
            assertThat(PersonalMemoryService.isHighConfidenceMatch(
                    "description", null)).isFalse();
        }

        @Test
        void fiftyPercentCoverageIsThreshold() {
            // "likes python" (2 words desc) vs "likes python cats dogs" (4 fact words)
            // matched: "likes"(1), "python"(1) = 2/4 = 0.50 >= 0.5 → true
            assertThat(PersonalMemoryService.isHighConfidenceMatch(
                    "likes python", "likes python cats dogs")).isTrue();
        }

        @Test
        void belowFiftyPercentCoverageReturnsFalse() {
            // "likes python" (2 desc words) vs "likes cats dogs birds fish" (5 fact words)
            // matched: "likes"(1) = 1/5 = 0.20 < 0.5 → false
            assertThat(PersonalMemoryService.isHighConfidenceMatch(
                    "likes python", "likes cats dogs birds fish")).isFalse();
        }
    }

    // ── Concurrency acceptance tests ─────────────────────────────────

    @Nested
    class ConcurrencyProtection {

        @Test
        void updateFactV2DetectsStaleVersion() {
            UserFact existing = new UserFact(TENANT, USER, "Original", "preference",
                    null, null, null);
            when(repository.findByIdAndTenantIdAndUserId("fact-1", TENANT, USER))
                    .thenReturn(Optional.of(existing));

            MemoryOperationResult result = service.updateFactV2(
                    TENANT, USER, "fact-1", "Changed", null,
                    existing.getVersion() + 999L, ActorType.USER,
                    validTokenFor("UPDATE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.VersionConflict.class);
            var vc = (MemoryOperationResult.VersionConflict) result;
            assertThat(vc.current()).isSameAs(existing);
        }

        @Test
        void forgetByIdV2DetectsStaleVersion() {
            UserFact existing = new UserFact(TENANT, USER, "fact content", "general",
                    null, null, null);
            when(repository.findByIdAndTenantIdAndUserId("fact-1", TENANT, USER))
                    .thenReturn(Optional.of(existing));

            MemoryOperationResult result = service.forgetByIdV2(
                    TENANT, USER, "fact-1",
                    existing.getVersion() + 999L, ActorType.USER,
                    validTokenFor("FORGET_BY_ID"));

            assertThat(result).isInstanceOf(MemoryOperationResult.VersionConflict.class);
        }

        @Test
        void forgetByIdV2AcceptsNullExpectedVersion() {
            UserFact existing = new UserFact(TENANT, USER, "fact content", "general",
                    null, null, null);
            when(repository.findByIdAndTenantIdAndUserId("fact-1", TENANT, USER))
                    .thenReturn(Optional.of(existing));
            when(repository.save(any(UserFact.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            MemoryOperationResult result = service.forgetByIdV2(
                    TENANT, USER, "fact-1", null, ActorType.USER,
                    validTokenFor("FORGET_BY_ID"));

            assertThat(result).isInstanceOf(MemoryOperationResult.Forgotten.class);
        }

        @Test
        void updateFactV2CatchesOptimisticLockExceptionAndReturnsConflict() {
            UserFact existing = new UserFact(TENANT, USER, "Original", "preference",
                    null, null, null);
            when(repository.findByIdAndTenantIdAndUserId("fact-1", TENANT, USER))
                    .thenReturn(Optional.of(existing));
            when(repository.save(any(UserFact.class)))
                    .thenThrow(new ObjectOptimisticLockingFailureException(
                            UserFact.class.getName(), "fact-1"));

            MemoryOperationResult result = service.updateFactV2(
                    TENANT, USER, "fact-1", "Changed content", null,
                    null, ActorType.USER, validTokenFor("UPDATE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.VersionConflict.class);
        }

        @Test
        void forgetByIdV2CatchesOptimisticLockExceptionAndReturnsConflict() {
            UserFact existing = new UserFact(TENANT, USER, "fact content", "general",
                    null, null, null);
            when(repository.findByIdAndTenantIdAndUserId("fact-1", TENANT, USER))
                    .thenReturn(Optional.of(existing));
            when(repository.save(any(UserFact.class)))
                    .thenThrow(new ObjectOptimisticLockingFailureException(
                            UserFact.class.getName(), "fact-1"));

            MemoryOperationResult result = service.forgetByIdV2(
                    TENANT, USER, "fact-1", null, ActorType.USER,
                    validTokenFor("FORGET_BY_ID"));

            assertThat(result).isInstanceOf(MemoryOperationResult.VersionConflict.class);
        }
    }

    // ── Correction authority acceptance tests ────────────────────────────

    @Nested
    class CorrectionAuthority {

        private UserFact prepareFactForUpdate(String factId, OriginAuthor origin,
                                               String lastModifiedBy) {
            UserFact fact = new UserFact(TENANT, USER, "Original content",
                    "preference", null, null, null);
            fact.setOriginAuthor(origin.toStorageValue());
            if (lastModifiedBy != null) {
                fact.setLastModifiedBy(lastModifiedBy);
            }
            when(repository.findByIdAndTenantIdAndUserId(factId, TENANT, USER))
                    .thenReturn(Optional.of(fact));
            when(repository.save(any(UserFact.class)))
                    .thenAnswer(inv -> inv.getArgument(0));
            return fact;
        }

        @Test
        void assistantBlockedFromOverwritingUserCorrectedFact() {
            // origin=ASSISTANT, lastModifiedBy=USER → assistant blocked
            prepareFactForUpdate("f1", OriginAuthor.ASSISTANT, "user");

            MemoryOperationResult result = service.updateFactV2(
                    TENANT, USER, "f1", "New content", null,
                    null, ActorType.ASSISTANT, validTokenFor("UPDATE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.InvalidInput.class);
            var inv = (MemoryOperationResult.InvalidInput) result;
            assertThat(inv.field()).isEqualTo("actor");
        }

        @Test
        void assistantAllowedToCorrectOwnFact() {
            // origin=ASSISTANT, lastModifiedBy=ASSISTANT → assistant allowed
            prepareFactForUpdate("f1", OriginAuthor.ASSISTANT, "assistant");
            when(correctionRepository.save(any(FactCorrection.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            MemoryOperationResult result = service.updateFactV2(
                    TENANT, USER, "f1", "Corrected content", null,
                    null, ActorType.ASSISTANT, validTokenFor("UPDATE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.Corrected.class);
        }

        @Test
        void assistantAllowedForLegacyNullLastModifiedByAssistantOrigin() {
            // origin=ASSISTANT, lastModifiedBy=null → fallback to origin, assistant allowed
            prepareFactForUpdate("f1", OriginAuthor.ASSISTANT, null);
            when(correctionRepository.save(any(FactCorrection.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            MemoryOperationResult result = service.updateFactV2(
                    TENANT, USER, "f1", "Updated content", null,
                    null, ActorType.ASSISTANT, validTokenFor("UPDATE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.Corrected.class);
        }

        @Test
        void assistantBlockedForLegacyNullLastModifiedByUserOrigin() {
            // origin=USER, lastModifiedBy=null → fallback to origin, assistant blocked
            prepareFactForUpdate("f1", OriginAuthor.USER, null);

            MemoryOperationResult result = service.updateFactV2(
                    TENANT, USER, "f1", "New content", null,
                    null, ActorType.ASSISTANT, validTokenFor("UPDATE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.InvalidInput.class);
        }

        @Test
        void userCanAlwaysCorrectAnyFact() {
            // origin=ASSISTANT, lastModifiedBy=ASSISTANT → user always allowed
            prepareFactForUpdate("f1", OriginAuthor.ASSISTANT, "assistant");
            when(correctionRepository.save(any(FactCorrection.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            MemoryOperationResult result = service.updateFactV2(
                    TENANT, USER, "f1", "User corrected", null,
                    null, ActorType.USER, validTokenFor("UPDATE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.Corrected.class);
        }

        @Test
        void userCanCorrectUserCorrectedFact() {
            // origin=ASSISTANT, lastModifiedBy=USER → user still allowed
            prepareFactForUpdate("f1", OriginAuthor.ASSISTANT, "user");
            when(correctionRepository.save(any(FactCorrection.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            MemoryOperationResult result = service.updateFactV2(
                    TENANT, USER, "f1", "User re-corrected", null,
                    null, ActorType.USER, validTokenFor("UPDATE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.Corrected.class);
        }

        @Test
        void noOpWhenContentAndCategoryUnchanged() {
            prepareFactForUpdate("f1", OriginAuthor.USER, "user");

            MemoryOperationResult result = service.updateFactV2(
                    TENANT, USER, "f1", "Original content", "preference",
                    null, ActorType.ASSISTANT, validTokenFor("UPDATE"));

            // Even though actor is ASSISTANT on a user fact, no mutation means no-op
            assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);
            verify(correctionRepository, never()).save(any());
        }

        @Test
        void categoryOnlyChangeBlockedForAssistantOnUserCorrectedFact() {
            prepareFactForUpdate("f1", OriginAuthor.ASSISTANT, "user");

            MemoryOperationResult result = service.updateFactV2(
                    TENANT, USER, "f1", "Original content", "technical_skill",
                    null, ActorType.ASSISTANT, validTokenFor("UPDATE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.InvalidInput.class);
        }

        @Test
        void categoryOnlyChangeAllowedForUser() {
            prepareFactForUpdate("f1", OriginAuthor.ASSISTANT, "assistant");

            MemoryOperationResult result = service.updateFactV2(
                    TENANT, USER, "f1", "Original content", "technical_skill",
                    null, ActorType.USER, validTokenFor("UPDATE"));

            // Category changed, content unchanged → Stored (category-only update)
            assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);
        }
    }

    // ── Domain idempotency acceptance tests ──────────────────────────────

    @Nested
    class DomainIdempotency {

        @Test
        void regenerationWithSameSourceMessageId_returnsAlreadyApplied() {
            UserFact existing = new UserFact(TENANT, USER, "I like Java",
                    "preference", null, null, null);
            var opId = new MemoryOperationLedger.OperationIdentity(
                    "hash-1", TENANT, USER, "REMEMBER", null, null, "", "TOOL_CALL", "tc-1");
            when(operationLedger.computeToolCallIdentity(TENANT, USER, "REMEMBER", "tc-1"))
                    .thenReturn(opId);
            when(operationLedger.findPriorOutcome(opId.hash()))
                    .thenReturn(Optional.of(new MemoryOperationLedger.PriorOutcome(
                            "STORED", existing.getId(), java.time.Instant.now(), null)));
            when(repository.findByIdAndTenantIdAndUserId(existing.getId(), TENANT, USER))
                    .thenReturn(Optional.of(existing));

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "I like Java", "preference",
                    null, null, null,
                    OriginAuthor.USER, ExtractionMethod.TOOL_EXTRACTION, null,
                    "msg-1", null, null, List.of(), "tc-1", null, Instant.now(), "hash-1", Instant.now().plusSeconds(300));

            assertThat(result).isInstanceOf(MemoryOperationResult.AlreadyApplied.class);
        }

        @Test
        void differentContent_sameSourceMessage_storesBothFacts() {
            var opId = new MemoryOperationLedger.OperationIdentity(
                    "hash-2", TENANT, USER, "REMEMBER", null, null, "", "TOOL_CALL", "tc-2");
            when(operationLedger.computeToolCallIdentity(TENANT, USER, "REMEMBER", "tc-2"))
                    .thenReturn(opId);
            when(operationLedger.findPriorOutcome(opId.hash())).thenReturn(Optional.empty());
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(repository.save(any(UserFact.class)))
                    .thenAnswer(inv -> inv.getArgument(0));
            when(operationLedger.recordOutcome(any(VerifiedOperationIdentity.class), any(), any(), any()))
                    .thenReturn(new MemoryOperationLedger.PriorOutcome(
                            "STORED", "new-id", java.time.Instant.now(), null));

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "I like Python", "preference",
                    null, null, null,
                    OriginAuthor.USER, ExtractionMethod.TOOL_EXTRACTION, null,
                    "msg-1", null, null, List.of(), "tc-2", null, Instant.now(), "hash-2", Instant.now().plusSeconds(300));

            assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);
        }

        @Test
        void noSourceMessageId_fallsToContentDedupOnly() {
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(repository.save(any(UserFact.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "I like Rust", "preference",
                    null, null, null,
                    OriginAuthor.ASSISTANT, ExtractionMethod.TOOL_EXTRACTION, null,
                    null, null, null, List.of(), null, null, null, null, null);

            assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);
            // operationLedger should not have been consulted
            verify(operationLedger, never()).computeIdentity(any(), any(), any(),
                    any(), any(), any());
        }

        @Test
        void storedFactReceivesSourceIdentityFields() {
            var opId = new MemoryOperationLedger.OperationIdentity(
                    "hash-3", TENANT, USER, "REMEMBER", null, null, "", "TOOL_CALL", "tc-3");
            when(operationLedger.computeToolCallIdentity(TENANT, USER, "REMEMBER", "tc-3"))
                    .thenReturn(opId);
            when(operationLedger.findPriorOutcome(opId.hash())).thenReturn(Optional.empty());
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(repository.save(any(UserFact.class)))
                    .thenAnswer(inv -> inv.getArgument(0));
            when(operationLedger.recordOutcome(any(VerifiedOperationIdentity.class), any(), any(), any()))
                    .thenReturn(new MemoryOperationLedger.PriorOutcome(
                            "STORED", "new-id", java.time.Instant.now(), null));

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "I use Vim", "preference",
                    "conv-1", null, null,
                    OriginAuthor.USER, ExtractionMethod.TOOL_EXTRACTION,
                    "msg:msg-5", "msg-5", "conv-1", null, List.of(), "tc-3", null, Instant.now(), "hash-3", Instant.now().plusSeconds(300));

            assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);
            UserFact fact = ((MemoryOperationResult.Stored) result).fact();
            assertThat(fact.getSourceMessageId()).isEqualTo("msg-5");
            assertThat(fact.getSourceConversationId()).isEqualTo("conv-1");
            assertThat(fact.getOriginOperationId()).isEqualTo("hash-3");
        }

        @Test
        void replayOfStoredOutcome_factForgotten_returnsResurrectionBlocked() {
            UserFact forgotten = new UserFact(TENANT, USER, "Secret info",
                    "identity", null, null, null);
            forgotten.forget(ActorType.USER);

            var opId = new MemoryOperationLedger.OperationIdentity(
                    "hash-d1", TENANT, USER, "REMEMBER", null, null, "", "TOOL_CALL", "tc-10");
            when(operationLedger.computeToolCallIdentity(TENANT, USER, "REMEMBER", "tc-10"))
                    .thenReturn(opId);
            var prior = new MemoryOperationLedger.PriorOutcome(
                    "STORED", forgotten.getId(), java.time.Instant.now(),
                    java.time.Instant.now().plusSeconds(120),
                    null, "payload-hash",
                    java.time.Instant.now().plusSeconds(300));
            when(operationLedger.findPriorOutcome(opId.hash()))
                    .thenReturn(Optional.of(prior));
            when(operationLedger.isExpired(prior)).thenReturn(false);
            when(operationLedger.verifyPayloadBinding(eq(prior), any()))
                    .thenReturn(Optional.empty());
            when(repository.findByIdAndTenantIdAndUserId(
                    forgotten.getId(), TENANT, USER))
                    .thenReturn(Optional.of(forgotten));

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "Secret info", "identity",
                    null, null, null,
                    OriginAuthor.USER, ExtractionMethod.TOOL_EXTRACTION, null,
                    "msg-10", null, null, List.of(), "tc-10", null, Instant.now(), "hash-d1", Instant.now().plusSeconds(300));

            assertThat(result).isInstanceOf(MemoryOperationResult.ResurrectionBlocked.class);
            var rb = (MemoryOperationResult.ResurrectionBlocked) result;
            assertThat(rb.originalFactId()).isEqualTo(forgotten.getId());
        }

        @Test
        void replayOfAlreadyAppliedOutcome_factForgotten_returnsResurrectionBlocked() {
            UserFact forgotten = new UserFact(TENANT, USER, "Old fact",
                    "general", null, null, null);
            forgotten.forget(ActorType.USER);

            var opId = new MemoryOperationLedger.OperationIdentity(
                    "hash-d2", TENANT, USER, "REMEMBER", null, null, "", "TOOL_CALL", "tc-11");
            when(operationLedger.computeToolCallIdentity(TENANT, USER, "REMEMBER", "tc-11"))
                    .thenReturn(opId);
            var prior = new MemoryOperationLedger.PriorOutcome(
                    "ALREADY_APPLIED", forgotten.getId(),
                    java.time.Instant.now(),
                    java.time.Instant.now().plusSeconds(120),
                    null, "payload-hash",
                    java.time.Instant.now().plusSeconds(300));
            when(operationLedger.findPriorOutcome(opId.hash()))
                    .thenReturn(Optional.of(prior));
            when(operationLedger.isExpired(prior)).thenReturn(false);
            when(operationLedger.verifyPayloadBinding(eq(prior), any()))
                    .thenReturn(Optional.empty());
            when(repository.findByIdAndTenantIdAndUserId(
                    forgotten.getId(), TENANT, USER))
                    .thenReturn(Optional.of(forgotten));

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "Old fact", "general",
                    null, null, null,
                    OriginAuthor.USER, ExtractionMethod.TOOL_EXTRACTION, null,
                    "msg-11", null, null, List.of(), "tc-11", null, Instant.now(), "hash-d2", Instant.now().plusSeconds(300));

            assertThat(result).isInstanceOf(MemoryOperationResult.ResurrectionBlocked.class);
        }

        @Test
        void replayOfStoredOutcome_factActive_returnsAlreadyApplied() {
            UserFact active = new UserFact(TENANT, USER, "Active fact",
                    "preference", null, null, null);

            var opId = new MemoryOperationLedger.OperationIdentity(
                    "hash-d3", TENANT, USER, "REMEMBER", null, null, "", "TOOL_CALL", "tc-12");
            when(operationLedger.computeToolCallIdentity(TENANT, USER, "REMEMBER", "tc-12"))
                    .thenReturn(opId);
            var prior = new MemoryOperationLedger.PriorOutcome(
                    "STORED", active.getId(), java.time.Instant.now(),
                    java.time.Instant.now().plusSeconds(120),
                    null, "payload-hash",
                    java.time.Instant.now().plusSeconds(300));
            when(operationLedger.findPriorOutcome(opId.hash()))
                    .thenReturn(Optional.of(prior));
            when(operationLedger.isExpired(prior)).thenReturn(false);
            when(operationLedger.verifyPayloadBinding(eq(prior), any()))
                    .thenReturn(Optional.empty());
            when(repository.findByIdAndTenantIdAndUserId(
                    active.getId(), TENANT, USER))
                    .thenReturn(Optional.of(active));

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "Active fact", "preference",
                    null, null, null,
                    OriginAuthor.USER, ExtractionMethod.TOOL_EXTRACTION, null,
                    "msg-12", null, null, List.of(), "tc-12", null, Instant.now(), "hash-d3", Instant.now().plusSeconds(300));

            assertThat(result).isInstanceOf(MemoryOperationResult.AlreadyApplied.class);
            var aa = (MemoryOperationResult.AlreadyApplied) result;
            assertThat(aa.existing().getContent()).isEqualTo("Active fact");
        }
    }

    @Nested
    class PostLockLedgerRecheck {

        @Test
        void concurrentAlreadyAppliedOutcome_replayed() {
            UserFact existing = new UserFact(TENANT, USER, "concurrent fact",
                    "preference", null, null, null);

            var opId = new MemoryOperationLedger.OperationIdentity(
                    "hash-c1", TENANT, USER, "REMEMBER", null, null, "", "TOOL_CALL", "tc-c1");
            when(operationLedger.computeToolCallIdentity(TENANT, USER, "REMEMBER", "tc-c1"))
                    .thenReturn(opId);
            var prior = new MemoryOperationLedger.PriorOutcome(
                    "ALREADY_APPLIED", existing.getId(),
                    java.time.Instant.now(),
                    java.time.Instant.now().plusSeconds(120),
                    null, "payload-hash",
                    java.time.Instant.now().plusSeconds(300));
            when(operationLedger.findPriorOutcome(opId.hash()))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(prior));
            when(operationLedger.isExpired(prior)).thenReturn(false);
            when(operationLedger.verifyPayloadBinding(eq(prior), any()))
                    .thenReturn(Optional.empty());
            when(repository.findByIdAndTenantIdAndUserId(
                    existing.getId(), TENANT, USER))
                    .thenReturn(Optional.of(existing));
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "concurrent fact", "preference",
                    null, null, null,
                    OriginAuthor.USER, ExtractionMethod.TOOL_EXTRACTION, null,
                    "msg-c1", null, null, List.of(), "tc-c1", null, Instant.now(), "hash-c1", Instant.now().plusSeconds(300));

            assertThat(result).isInstanceOf(MemoryOperationResult.AlreadyApplied.class);
            var aa = (MemoryOperationResult.AlreadyApplied) result;
            assertThat(aa.existing()).isNotNull();
            assertThat(aa.existing().getContent()).isEqualTo("concurrent fact");
            verify(repository, never()).save(any());
        }

        @Test
        void concurrentStoredOutcome_replaysAlreadyApplied() {
            UserFact existing = new UserFact(TENANT, USER, "race fact",
                    "preference", null, null, null);

            var opId = new MemoryOperationLedger.OperationIdentity(
                    "hash-c2", TENANT, USER, "REMEMBER", null, null, "", "TOOL_CALL", "tc-c2");
            when(operationLedger.computeToolCallIdentity(TENANT, USER, "REMEMBER", "tc-c2"))
                    .thenReturn(opId);
            var prior = new MemoryOperationLedger.PriorOutcome(
                    "STORED", existing.getId(),
                    java.time.Instant.now(),
                    java.time.Instant.now().plusSeconds(120),
                    null, "payload-hash",
                    java.time.Instant.now().plusSeconds(300));
            when(operationLedger.findPriorOutcome(opId.hash()))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(prior));
            when(operationLedger.isExpired(prior)).thenReturn(false);
            when(operationLedger.verifyPayloadBinding(eq(prior), any()))
                    .thenReturn(Optional.empty());
            when(repository.findByIdAndTenantIdAndUserId(
                    existing.getId(), TENANT, USER))
                    .thenReturn(Optional.of(existing));
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "race fact", "preference",
                    null, null, null,
                    OriginAuthor.USER, ExtractionMethod.TOOL_EXTRACTION, null,
                    "msg-c2", null, null, List.of(), "tc-c2", null, Instant.now(), "hash-c2", Instant.now().plusSeconds(300));

            assertThat(result).isInstanceOf(MemoryOperationResult.AlreadyApplied.class);
            verify(repository, never()).save(any());
        }
    }

    // ── Resurrection prevention acceptance tests ─────────────────────────

    @Nested
    class ResurrectionPrevention {

        @Test
        void replayAfterForget_blocked() {
            UserFact forgotten = new UserFact(TENANT, USER, "I like Python",
                    "preference", null, null, null);
            forgotten.forget(ActorType.USER);

            var opId = new MemoryOperationLedger.OperationIdentity(
                    "hash-r1", TENANT, USER, "REMEMBER", null, null, "", "TOOL_CALL", "tc-r1");
            when(operationLedger.computeToolCallIdentity(TENANT, USER, "REMEMBER", "tc-r1"))
                    .thenReturn(opId);
            // First check (domain idempotency): no prior outcome
            // Second check (post-lock recheck): finds the STORED entry pointing to forgotten fact
            var prior = new MemoryOperationLedger.PriorOutcome(
                    "STORED", forgotten.getId(),
                    java.time.Instant.now(),
                    java.time.Instant.now().plusSeconds(120),
                    null, "payload-hash",
                    java.time.Instant.now().plusSeconds(300));
            when(operationLedger.findPriorOutcome(opId.hash()))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(prior));
            when(operationLedger.isExpired(prior)).thenReturn(false);
            when(operationLedger.verifyPayloadBinding(eq(prior), any()))
                    .thenReturn(Optional.empty());
            when(repository.findByIdAndTenantIdAndUserId(
                    forgotten.getId(), TENANT, USER))
                    .thenReturn(Optional.of(forgotten));
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "I like Python", "preference",
                    null, null, null,
                    OriginAuthor.USER, ExtractionMethod.TOOL_EXTRACTION, null,
                    "msg-1", null, null, List.of(), "tc-r1", null, Instant.now(), "hash-r1", Instant.now().plusSeconds(300));

            assertThat(result).isInstanceOf(MemoryOperationResult.ResurrectionBlocked.class);
            var rb = (MemoryOperationResult.ResurrectionBlocked) result;
            assertThat(rb.originalFactId()).isEqualTo(forgotten.getId());
        }

        @Test
        void newIntentAfterForget_allowed() {
            var opId = new MemoryOperationLedger.OperationIdentity(
                    "hash-r2", TENANT, USER, "REMEMBER", null, null, "", "TOOL_CALL", "tc-r2");
            when(operationLedger.computeToolCallIdentity(TENANT, USER, "REMEMBER", "tc-r2"))
                    .thenReturn(opId);
            when(operationLedger.findPriorOutcome(opId.hash())).thenReturn(Optional.empty());
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(repository.save(any(UserFact.class)))
                    .thenAnswer(inv -> inv.getArgument(0));
            when(operationLedger.recordOutcome(any(VerifiedOperationIdentity.class), any(), any(), any()))
                    .thenReturn(new MemoryOperationLedger.PriorOutcome(
                            "STORED", "new-id", java.time.Instant.now(), null));

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "I like Python", "preference",
                    null, null, null,
                    OriginAuthor.USER, ExtractionMethod.TOOL_EXTRACTION, null,
                    "msg-2", null, null, List.of(), "tc-r2", null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

            assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);
        }

        @Test
        void resurrectionCheckOnlyTriggeredWithSourceMessageId() {
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(repository.save(any(UserFact.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "I like Python", "preference",
                    null, null, null,
                    OriginAuthor.ASSISTANT, ExtractionMethod.TOOL_EXTRACTION, null,
                    null, null, null, List.of(), null, null, null, null, null);

            assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);
            verify(operationLedger, never()).findPriorOutcome(any(String.class));
        }
    }

    @Nested
    class FailClosedNullChecks {

        @Test
        void storeFactV2RejectsNullTenantId() {
            assertThatThrownBy(() -> service.storeFactV2(
                    null, USER, "fact", "general",
                    null, null, null,
                    OriginAuthor.USER, ExtractionMethod.USER_DIRECT,
                    null, null, null, null, List.of(), null, null, null, null, null))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessageContaining("tenantId");
        }

        @Test
        void storeFactV2RejectsNullUserId() {
            assertThatThrownBy(() -> service.storeFactV2(
                    TENANT, null, "fact", "general",
                    null, null, null,
                    OriginAuthor.USER, ExtractionMethod.USER_DIRECT,
                    null, null, null, null, List.of(), null, null, null, null, null))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessageContaining("userId");
        }

        @Test
        void storeFactCommandRejectsNullCommand() {
            assertThatThrownBy(() -> service.storeFact((StoreFactCommand) null))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessageContaining("command");
        }

        @Test
        void forgetByDescriptionV2RejectsNullTenantId() {
            assertThatThrownBy(() -> service.forgetByDescriptionV2(
                    null, USER, null, "some desc", null, null,
                    Instant.now(), "test-reservation", Instant.now().plusSeconds(300)))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessageContaining("tenantId");
        }

        @Test
        void forgetByDescriptionV2RejectsNullUserId() {
            assertThatThrownBy(() -> service.forgetByDescriptionV2(
                    TENANT, null, null, "some desc", null, null,
                    Instant.now(), "test-reservation", Instant.now().plusSeconds(300)))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessageContaining("userId");
        }

        @Test
        void forgetByIdV2RejectsNullTenantId() {
            assertThatThrownBy(() -> service.forgetByIdV2(
                    null, USER, "fact-1", null, ActorType.USER))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessageContaining("tenantId");
        }

        @Test
        void forgetByIdV2RejectsNullUserId() {
            assertThatThrownBy(() -> service.forgetByIdV2(
                    TENANT, null, "fact-1", null, ActorType.USER))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessageContaining("userId");
        }

        @Test
        void updateFactV2RejectsNullTenantId() {
            assertThatThrownBy(() -> service.updateFactV2(
                    null, USER, "fact-1", "content", null,
                    null, ActorType.USER))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessageContaining("tenantId");
        }

        @Test
        void updateFactV2RejectsNullUserId() {
            assertThatThrownBy(() -> service.updateFactV2(
                    TENANT, null, "fact-1", "content", null,
                    null, ActorType.USER))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessageContaining("userId");
        }

        @Test
        void batchForgetRejectsNullTenantId() {
            assertThatThrownBy(() -> service.batchForget(
                    null, USER, List.of("f1")))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessageContaining("tenantId");
        }

        @Test
        void batchForgetRejectsNullUserId() {
            assertThatThrownBy(() -> service.batchForget(
                    TENANT, null, List.of("f1")))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessageContaining("userId");
        }

        @Test
        void importFactsRejectsNullTenantId() {
            MemoryImportRequest req = new MemoryImportRequest(1, TENANT, List.of());
            assertThatThrownBy(() -> service.importFacts(null, USER, req))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessageContaining("tenantId");
        }

        @Test
        void importFactsRejectsNullUserId() {
            MemoryImportRequest req = new MemoryImportRequest(1, TENANT, List.of());
            assertThatThrownBy(() -> service.importFacts(TENANT, null, req))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessageContaining("userId");
        }
    }

    @Nested
    class ActorTypeConstraints {

        @Test
        void forgetByIdV2RejectsSystemActor() {
            assertThatThrownBy(() -> service.forgetByIdV2(
                    TENANT, USER, "fact-1", null, ActorType.SYSTEM))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("USER or ASSISTANT");
        }

        @Test
        void forgetByIdV2RejectsImportActor() {
            assertThatThrownBy(() -> service.forgetByIdV2(
                    TENANT, USER, "fact-1", null, ActorType.IMPORT))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("USER or ASSISTANT");
        }

        @Test
        void forgetByIdV2RejectsUnknownActor() {
            assertThatThrownBy(() -> service.forgetByIdV2(
                    TENANT, USER, "fact-1", null, ActorType.UNKNOWN))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("USER or ASSISTANT");
        }

        @Test
        void forgetByIdV2RejectsNullActor() {
            assertThatThrownBy(() -> service.forgetByIdV2(
                    TENANT, USER, "fact-1", null, null))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessageContaining("actor");
        }

        @Test
        void forgetByIdV2AcceptsUserActor() {
            UserFact fact = new UserFact(TENANT, USER, "fact", "general",
                    null, null, null);
            when(repository.findByIdAndTenantIdAndUserId("f1", TENANT, USER))
                    .thenReturn(Optional.of(fact));
            when(repository.save(any(UserFact.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            MemoryOperationResult result = service.forgetByIdV2(
                    TENANT, USER, "f1", null, ActorType.USER,
                    validTokenFor("FORGET_BY_ID"));

            assertThat(result).isInstanceOf(MemoryOperationResult.Forgotten.class);
        }

        @Test
        void forgetByIdV2RejectsAssistantWithoutUserAuthorization() {
            MemoryOperationResult result = service.forgetByIdV2(
                    TENANT, USER, "f1", null, ActorType.ASSISTANT,
                    validTokenFor("FORGET_BY_ID"));
            assertThat(result).isInstanceOf(MemoryOperationResult.PolicyDenied.class);
            verify(repository, never()).findByIdAndTenantIdAndUserId(any(), any(), any());
            verify(repository, never()).save(any());
        }

        @Test
        void updateFactV2RejectsSystemActor() {
            assertThatThrownBy(() -> service.updateFactV2(
                    TENANT, USER, "fact-1", "new content", null,
                    null, ActorType.SYSTEM))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("USER or ASSISTANT");
        }

        @Test
        void updateFactV2RejectsImportActor() {
            assertThatThrownBy(() -> service.updateFactV2(
                    TENANT, USER, "fact-1", "new content", null,
                    null, ActorType.IMPORT))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("USER or ASSISTANT");
        }

        @Test
        void updateFactV2RejectsNullActor() {
            assertThatThrownBy(() -> service.updateFactV2(
                    TENANT, USER, "fact-1", "new content", null,
                    null, null))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessageContaining("actor");
        }
    }

    @Nested
    class ForgetByDescriptionProjectAccess {

        @Test
        void rejectsInaccessibleProject() {
            when(projectAccessPolicy.canAccess(TENANT, USER, "secret-proj"))
                    .thenReturn(false);

            MemoryOperationResult result = service.forgetByDescriptionV2(
                    TENANT, USER, "secret-proj", "some fact", "tc-forget", null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

            assertThat(result).isInstanceOf(MemoryOperationResult.Unauthorized.class);
            var u = (MemoryOperationResult.Unauthorized) result;
            assertThat(u.reason()).contains("project");
        }

        @Test
        void allowsNullProject() {
            when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), any(Pageable.class)))
                    .thenReturn(List.of());

            MemoryOperationResult result = service.forgetByDescriptionV2(
                    TENANT, USER, null, "query", "tc-forget", null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

            assertThat(result).isInstanceOf(MemoryOperationResult.NoMatches.class);
        }

        @Test
        void allowsAccessibleProject() {
            when(projectAccessPolicy.canAccess(TENANT, USER, PROJECT_A))
                    .thenReturn(true);
            when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), any(Pageable.class)))
                    .thenReturn(List.of());
            when(repository.findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), eq(PROJECT_A), any(Pageable.class)))
                    .thenReturn(List.of());

            MemoryOperationResult result = service.forgetByDescriptionV2(
                    TENANT, USER, PROJECT_A, "query", "tc-forget", null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

            assertThat(result).isInstanceOf(MemoryOperationResult.NoMatches.class);
        }
    }

    @Nested
    class SourceBasedResurrection {

        @Test
        void blocksParaphraseFromSameSourceMessage() {
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(repository.existsForgottenWithSourceMessageIdInScope(
                    TENANT, USER, "msg-forgotten", null))
                    .thenReturn(true);

            var opId = new MemoryOperationLedger.OperationIdentity(
                    "hash-src", TENANT, USER, "REMEMBER", "msg-forgotten",
                    "ch", "");
            when(operationLedger.computeIdentity(
                    TENANT, USER, "REMEMBER", "msg-forgotten",
                    "rephrased content", null))
                    .thenReturn(opId);
            when(operationLedger.findPriorOutcome(opId.hash()))
                    .thenReturn(Optional.empty());

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "rephrased content", "general",
                    null, null, null,
                    OriginAuthor.USER, ExtractionMethod.TOOL_EXTRACTION,
                    null, "msg-forgotten", null, null, List.of(), null, null, null, null, null);

            assertThat(result)
                    .isInstanceOf(MemoryOperationResult.ResurrectionBlocked.class);
            verify(repository, never()).save(any(UserFact.class));
        }

        @Test
        void allowsDifferentSourceMessageAfterForget() {
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(repository.existsForgottenWithSourceMessageIdInScope(
                    TENANT, USER, "msg-new", null))
                    .thenReturn(false);
            when(repository.save(any(UserFact.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            var opId = new MemoryOperationLedger.OperationIdentity(
                    "hash-new", TENANT, USER, "REMEMBER", "msg-new",
                    "ch", "");
            when(operationLedger.computeIdentity(
                    TENANT, USER, "REMEMBER", "msg-new",
                    "new content", null))
                    .thenReturn(opId);
            when(operationLedger.findPriorOutcome(opId.hash()))
                    .thenReturn(Optional.empty());
            when(operationLedger.recordOutcome(any(VerifiedOperationIdentity.class), any(), any(), any()))
                    .thenReturn(new MemoryOperationLedger.PriorOutcome(
                            "STORED", "new-id", java.time.Instant.now(), null));

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "new content", "general",
                    null, null, null,
                    OriginAuthor.USER, ExtractionMethod.TOOL_EXTRACTION,
                    null, "msg-new", null, null, List.of(), null, null, null, null, null);

            assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);
        }

        @Test
        void sourceResurrectionNotCheckedWithoutSourceMessageId() {
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(repository.save(any(UserFact.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "some fact", "general",
                    null, null, null,
                    OriginAuthor.ASSISTANT, ExtractionMethod.TOOL_EXTRACTION,
                    null, null, null, null, List.of(), null, null, null, null, null);

            assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);
            verify(repository, never()).existsForgottenWithSourceMessageIdInScope(
                    any(), any(), any(), any());
        }

        @Test
        void sourceResurrectionRecordsLedgerOutcome() {
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(repository.existsForgottenWithSourceMessageIdInScope(
                    TENANT, USER, "msg-block", null))
                    .thenReturn(true);

            var opId = new MemoryOperationLedger.OperationIdentity(
                    "hash-block", TENANT, USER, "REMEMBER", null, null, "", "TOOL_CALL", "tc-block");
            when(operationLedger.computeToolCallIdentity(TENANT, USER, "REMEMBER", "tc-block"))
                    .thenReturn(opId);
            when(operationLedger.findPriorOutcome(opId.hash()))
                    .thenReturn(Optional.empty());

            service.storeFactV2(
                    TENANT, USER, "blocked fact", "general",
                    null, null, null,
                    OriginAuthor.USER, ExtractionMethod.TOOL_EXTRACTION,
                    null, "msg-block", null, null, List.of(), "tc-block", null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

            verify(operationLedger).recordOutcome(any(VerifiedOperationIdentity.class), eq("RESURRECTION_BLOCKED"), isNull(), any());
        }
    }

    @Test
    void duplicateAutomaticOperationKeepsCanonicalFactIdentity() {
        UserFact existing = new UserFact(TENANT, USER, "I use Java", "preference",
                null, null, null);
        var identity = new MemoryOperationLedger.OperationIdentity(
                "operation-hash", TENANT, USER, "REMEMBER", "source-message", "content-hash", "");
        when(operationLedger.computeIdentity(
                TENANT, USER, "REMEMBER", "source-message", "I use Java", null))
                .thenReturn(identity);
        when(operationLedger.findPriorOutcome(identity.hash())).thenReturn(Optional.empty());
        when(repository.findActiveGlobalWithContent(TENANT, USER, "i use java"))
                .thenReturn(Optional.of(existing));
        when(deduplicationService.evaluate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new MemoryDeduplicationService.DedupDecision.NoOpDedup(existing.getId()));
        when(repository.findByIdAndTenantIdAndUserId(existing.getId(), TENANT, USER))
                .thenReturn(Optional.of(existing));

        var result = service.storeFactV2(TENANT, USER, "I use Java", "preference",
                null, null, null, OriginAuthor.USER, ExtractionMethod.TOOL_EXTRACTION,
                "msg:source-message", "source-message", null, null, List.of(), null, null, null, null, null);

        assertThat(result).isInstanceOf(MemoryOperationResult.AlreadyApplied.class);
        assertThat(((MemoryOperationResult.AlreadyApplied) result).existing())
                .isSameAs(existing);
        verify(operationLedger, never()).recordOutcome(any(VerifiedOperationIdentity.class), any(), any(), any());
    }


    @Test
    void finalRecallRevalidationUsesCurrentProjectScope() {
        UserFact visible = new UserFact(TENANT, USER, "visible fact", "general",
                null, PROJECT_A, null);
        List<String> ids = List.of(visible.getId(), "foreign-project-fact");
        when(repository.findActiveVisibleByIds(ids, TENANT, USER, PROJECT_A))
                .thenReturn(List.of(visible));

        assertThat(service.verifyActiveByIds(TENANT, USER, PROJECT_A, ids))
                .containsExactly(visible);
        verify(repository).findActiveVisibleByIds(ids, TENANT, USER, PROJECT_A);
    }

    @Test
    void finalRecallRevalidationRejectsRevokedProjectAccess() {
        when(projectAccessPolicy.canAccess(TENANT, USER, PROJECT_A)).thenReturn(false);

        assertThat(service.verifyActiveByIds(TENANT, USER, PROJECT_A, List.of("fact-id")))
                .isEmpty();
        verify(repository, never()).findActiveVisibleByIds(any(), any(), any(), any());
    }

    @Nested
    class DomainPolicyEnforcement {

        @Test
        void storeFact_toolRemember_returnsPolicyDenied_whenModuleSuspended() {
            when(operationPolicy.checkAutoExtraction(eq(TENANT), any()))
                    .thenReturn(new MemoryOperationPolicy.PolicyResult(false,
                            "Memory module is suspended due to configuration issue"));

            MemoryOperationResult result = service.storeFact(
                    new StoreFactCommand.ToolRemember(
                            TENANT, USER, "fact", "general",
                            "conv1", null, 0.9,
                            OriginAuthor.ASSISTANT, null, null,
                            List.of(), null, "msg-1", null, "tc-1", null,
                            Instant.now(), "test-reservation", Instant.now().plusSeconds(300)));

            assertThat(result).isInstanceOf(MemoryOperationResult.PolicyDenied.class);
            assertThat(((MemoryOperationResult.PolicyDenied) result).reason())
                    .contains("suspended");
            verify(repository, never()).save(any());
        }

        @Test
        void storeFact_userDirect_returnsPolicyDenied_whenModuleSuspended() {
            when(operationPolicy.checkManualCreate(TENANT))
                    .thenReturn(new MemoryOperationPolicy.PolicyResult(false,
                            "Memory module is suspended due to configuration issue"));

            MemoryOperationResult result = service.storeFact(
                    new StoreFactCommand.UserDirect(TENANT, USER, "fact", "general", null),
                    validTokenFor("CREATE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.PolicyDenied.class);
            verify(repository, never()).save(any());
        }

        @Test
        void storeFact_userDirect_returnsPolicyDenied_whenModuleDisabled() {
            when(operationPolicy.checkManualCreate(TENANT))
                    .thenReturn(new MemoryOperationPolicy.PolicyResult(false,
                            "Memory module is disabled"));

            MemoryOperationResult result = service.storeFact(
                    new StoreFactCommand.UserDirect(TENANT, USER, "fact", "general", null),
                    validTokenFor("CREATE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.PolicyDenied.class);
            assertThat(((MemoryOperationResult.PolicyDenied) result).reason())
                    .contains("disabled");
        }

        @Test
        void forgetByIdV2_returnsPolicyDenied_whenModuleDisabled() {
            when(operationPolicy.checkManualForget(TENANT))
                    .thenReturn(new MemoryOperationPolicy.PolicyResult(false,
                            "Memory module is disabled"));

            MemoryOperationResult result = service.forgetByIdV2(
                    TENANT, USER, "fact-1", null, ActorType.USER,
                    validTokenFor("FORGET_BY_ID"));

            assertThat(result).isInstanceOf(MemoryOperationResult.PolicyDenied.class);
            verify(repository, never()).save(any());
        }

        @Test
        void forgetByIdV2_allowedWhenModuleSuspended() {
            when(operationPolicy.checkManualForget(TENANT))
                    .thenReturn(MemoryOperationPolicy.PolicyResult.OK);

            UserFact fact = new UserFact(TENANT, USER, "some fact", "general", null, null, null);
            when(repository.findByIdAndTenantIdAndUserId("fact-1", TENANT, USER))
                    .thenReturn(Optional.of(fact));
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            MemoryOperationResult result = service.forgetByIdV2(
                    TENANT, USER, "fact-1", null, ActorType.USER,
                    validTokenFor("FORGET_BY_ID"));

            assertThat(result).isInstanceOf(MemoryOperationResult.Forgotten.class);
        }

        @Test
        void updateFactV2_returnsPolicyDenied_whenModuleDisabled() {
            when(operationPolicy.checkManualEdit(TENANT))
                    .thenReturn(new MemoryOperationPolicy.PolicyResult(false,
                            "Memory module is disabled"));

            MemoryOperationResult result = service.updateFactV2(
                    TENANT, USER, "fact-1", "new content", "general",
                    null, ActorType.USER, validTokenFor("UPDATE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.PolicyDenied.class);
            verify(repository, never()).save(any());
        }

        @Test
        void updateFactV2_allowedWhenModuleSuspended() {
            when(operationPolicy.checkManualEdit(TENANT))
                    .thenReturn(MemoryOperationPolicy.PolicyResult.OK);

            UserFact fact = new UserFact(TENANT, USER, "old content", "general", null, null, null);
            when(repository.findByIdAndTenantIdAndUserId("fact-1", TENANT, USER))
                    .thenReturn(Optional.of(fact));
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            MemoryOperationResult result = service.updateFactV2(
                    TENANT, USER, "fact-1", "new content", "general",
                    null, ActorType.USER, validTokenFor("UPDATE"));

            assertThat(result).isNotInstanceOf(MemoryOperationResult.PolicyDenied.class);
        }

        @Test
        void forgetByDescription_returnsPolicyDenied_whenModuleSuspended() {
            when(operationPolicy.checkAutoExtraction(eq(TENANT), any()))
                    .thenReturn(new MemoryOperationPolicy.PolicyResult(false,
                            "Memory module is suspended due to configuration issue"));

            MemoryOperationResult result = service.forgetByDescriptionV2(
                    TENANT, USER, null, "some description", "tc-forget", null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

            assertThat(result).isInstanceOf(MemoryOperationResult.PolicyDenied.class);
            verify(repository, never()).save(any());
        }

        @Test
        void importFacts_returnsPolicyDenied_whenModuleSuspended() {
            when(operationPolicy.checkImport(TENANT))
                    .thenReturn(new MemoryOperationPolicy.PolicyResult(false,
                            "Memory module is suspended due to configuration issue"));

            MemoryImportRequest request = new MemoryImportRequest(
                    2, TENANT, List.of(new MemoryImportEntry(
                            null, "fact", "general", null, null,
                            null, null, null, null, null, null, null,
                            null, null, null, null)));

            MemoryOperationResult.ImportResult result = service.importFacts(
                    TENANT, USER, request);

            assertThat(result.summary().imported()).isZero();
            assertThat(result.summary().message()).contains("suspended");
            verify(repository, never()).save(any());
        }
    }

    @Nested
    class ExpiredIdentityRejects {

        @Test
        void storeFactReturnsExpiredIdentity_whenPriorIsExpired() {
            var opId = new MemoryOperationLedger.OperationIdentity(
                    "hash-1", TENANT, USER, "REMEMBER", null, null, "", "TOOL_CALL", "tc-1");
            var expiredPrior = new MemoryOperationLedger.PriorOutcome(
                    "STORED", "fact-old",
                    java.time.Instant.now().minusSeconds(600),
                    java.time.Instant.now().minusSeconds(60));

            when(operationLedger.computeToolCallIdentity(TENANT, USER, "REMEMBER", "tc-1"))
                    .thenReturn(opId);
            when(operationLedger.findPriorOutcome(opId.hash()))
                    .thenReturn(Optional.of(expiredPrior));
            when(operationLedger.isExpired(expiredPrior)).thenReturn(true);

            MemoryOperationResult result = service.storeFact(
                    new StoreFactCommand.ToolRemember(
                            TENANT, USER, "fact", "general",
                            "conv1", null, 0.9,
                            OriginAuthor.ASSISTANT, null, null,
                            List.of(), null, "msg-1", null, "tc-1", null,
                            Instant.now(), "hash-1", Instant.now().plusSeconds(300)));

            assertThat(result).isInstanceOf(MemoryOperationResult.ExpiredIdentity.class);
            assertThat(((MemoryOperationResult.ExpiredIdentity) result).reason())
                    .contains("expired");
            verify(repository, never()).save(any());
        }

        @Test
        void storeFactReturnsReconstructed_whenPriorNotExpired() {
            var opId = new MemoryOperationLedger.OperationIdentity(
                    "hash-1", TENANT, USER, "REMEMBER", null, null, "", "TOOL_CALL", "tc-1");
            var validPrior = new MemoryOperationLedger.PriorOutcome(
                    "STORED", "fact-existing",
                    java.time.Instant.now().minusSeconds(60),
                    java.time.Instant.now().plusSeconds(300));

            when(operationLedger.computeToolCallIdentity(TENANT, USER, "REMEMBER", "tc-1"))
                    .thenReturn(opId);
            when(operationLedger.findPriorOutcome(opId.hash()))
                    .thenReturn(Optional.of(validPrior));
            when(operationLedger.isExpired(validPrior)).thenReturn(false);

            UserFact existingFact = new UserFact(TENANT, USER, "fact", "general", null, null, null);
            when(repository.findByIdAndTenantIdAndUserId("fact-existing", TENANT, USER))
                    .thenReturn(Optional.of(existingFact));

            MemoryOperationResult result = service.storeFact(
                    new StoreFactCommand.ToolRemember(
                            TENANT, USER, "fact", "general",
                            "conv1", null, 0.9,
                            OriginAuthor.ASSISTANT, null, null,
                            List.of(), null, "msg-1", null, "tc-1", null,
                            Instant.now(), "hash-1", Instant.now().plusSeconds(300)));

            assertThat(result).isInstanceOf(MemoryOperationResult.AlreadyApplied.class);
        }
    }

    @Nested
    class SourceRevisionTracking {

        @Test
        void storeFactPersistsSourceMessageRevision() {
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(deduplicationService.evaluate(any(), any(), any(), any(), any(), any(), any()))
                    .thenReturn(new MemoryDeduplicationService.DedupDecision.StoreNew());

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "likes Java", "general",
                    null, null, null, OriginAuthor.USER,
                    ExtractionMethod.TOOL_EXTRACTION, null,
                    null, null, null, List.of(), null, null, null, null, null);

            assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);
            var stored = (MemoryOperationResult.Stored) result;
            assertThat(stored.fact().getSourceMessageRevision()).isNull();
        }

        @Test
        void storeFactPersistsNonNullRevision() {
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(deduplicationService.evaluate(any(), any(), any(), any(), any(), any(), any()))
                    .thenReturn(new MemoryDeduplicationService.DedupDecision.StoreNew());

            ChatMessage sourceMsg = mock(ChatMessage.class);
            when(sourceMsg.getEditCount()).thenReturn(3);
            when(sourceMsg.getRole()).thenReturn(MessageRole.USER);
            when(messageRepository.findByIdAndTenantId("msg-1", TENANT))
                    .thenReturn(Optional.of(sourceMsg));

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "likes Java", "general",
                    null, null, null, OriginAuthor.USER,
                    ExtractionMethod.TOOL_EXTRACTION, null,
                    "msg-1", null, null, List.of(), null, 3, null, null, null);

            assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);
            var stored = (MemoryOperationResult.Stored) result;
            assertThat(stored.fact().getSourceMessageRevision()).isEqualTo(3);
        }

        @Test
        void sourceEditedBetweenDispatchAndStore_returnsRevisionMismatch() {
            ChatMessage sourceMsg = mock(ChatMessage.class);
            when(sourceMsg.getEditCount()).thenReturn(5);
            when(sourceMsg.getRole()).thenReturn(MessageRole.USER);
            when(messageRepository.findByIdAndTenantId("msg-1", TENANT))
                    .thenReturn(Optional.of(sourceMsg));

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "likes Java", "general",
                    null, null, null, OriginAuthor.USER,
                    ExtractionMethod.TOOL_EXTRACTION, null,
                    "msg-1", null, null, List.of(), null, 3, null, null, null);

            assertThat(result).isInstanceOf(MemoryOperationResult.SourceRevisionMismatch.class);
            var mismatch = (MemoryOperationResult.SourceRevisionMismatch) result;
            assertThat(mismatch.expected()).isEqualTo(3);
            assertThat(mismatch.actual()).isEqualTo(5);
            verify(repository, never()).save(any());
        }

        @Test
        void sourceDeletedBeforeStore_returnsGroundingFailed() {
            when(messageRepository.findByIdAndTenantId("msg-1", TENANT))
                    .thenReturn(Optional.empty());

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "likes Java", "general",
                    null, null, null, OriginAuthor.USER,
                    ExtractionMethod.TOOL_EXTRACTION, null,
                    "msg-1", null, null, List.of(), null, 2, null, null, null);

            assertThat(result).isInstanceOf(MemoryOperationResult.GroundingFailed.class);
            verify(repository, never()).save(any());
        }
    }

    @Nested
    class StructuralProvenanceInvariant {

        @Test
        void assistantSourceOverridesUserOriginToAssistant() {
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(deduplicationService.evaluate(any(), any(), any(), any(), any(), any(), any()))
                    .thenReturn(new MemoryDeduplicationService.DedupDecision.StoreNew());

            ChatMessage assistantMsg = mock(ChatMessage.class);
            when(assistantMsg.getEditCount()).thenReturn(0);
            when(assistantMsg.getRole()).thenReturn(MessageRole.ASSISTANT);
            when(messageRepository.findByIdAndTenantId("msg-asst", TENANT))
                    .thenReturn(Optional.of(assistantMsg));

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "inferred fact", "general",
                    null, null, null, OriginAuthor.USER,
                    ExtractionMethod.TOOL_EXTRACTION, null,
                    "msg-asst", null, null, List.of(), null, 0, null, null, null);

            assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);
            var stored = (MemoryOperationResult.Stored) result;
            assertThat(stored.fact().getOriginAuthor()).isEqualTo("assistant");
        }

        @Test
        void userSourcePreservesUserOrigin() {
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(deduplicationService.evaluate(any(), any(), any(), any(), any(), any(), any()))
                    .thenReturn(new MemoryDeduplicationService.DedupDecision.StoreNew());

            ChatMessage userMsg = mock(ChatMessage.class);
            when(userMsg.getEditCount()).thenReturn(0);
            when(userMsg.getRole()).thenReturn(MessageRole.USER);
            when(messageRepository.findByIdAndTenantId("msg-user", TENANT))
                    .thenReturn(Optional.of(userMsg));

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "user stated fact", "general",
                    null, null, null, OriginAuthor.USER,
                    ExtractionMethod.TOOL_EXTRACTION, null,
                    "msg-user", null, null, List.of(), null, 0, null, null, null);

            assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);
            var stored = (MemoryOperationResult.Stored) result;
            assertThat(stored.fact().getOriginAuthor()).isEqualTo("user");
        }

        @Test
        void noRevisionSkipsProvenanceGuard() {
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(deduplicationService.evaluate(any(), any(), any(), any(), any(), any(), any()))
                    .thenReturn(new MemoryDeduplicationService.DedupDecision.StoreNew());

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "user stated fact", "general",
                    null, null, null, OriginAuthor.USER,
                    ExtractionMethod.TOOL_EXTRACTION, null,
                    "msg-1", null, null, List.of(), null, null, null, null, null);

            assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);
            var stored = (MemoryOperationResult.Stored) result;
            assertThat(stored.fact().getOriginAuthor()).isEqualTo("user");
        }
    }

    @Nested
    class ForgetIdempotency {

        @Test
        void forgetByDescriptionWithToolCallId_recordsInLedger() {
            UserFact fact = new UserFact(TENANT, USER, "likes Java", "general", null, null, null);
            when(repository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                    eq(TENANT), eq(USER), any()))
                    .thenReturn(List.of(fact));

            var opId = new MemoryOperationLedger.OperationIdentity(
                    "hash-f", TENANT, USER, "FORGET", null,
                    null, "", "TOOL_CALL", "call-forget-1");
            when(operationLedger.computeToolCallIdentity(TENANT, USER, "FORGET", "call-forget-1"))
                    .thenReturn(opId);
            when(operationLedger.findPriorOutcome(opId.hash()))
                    .thenReturn(Optional.empty());

            MemoryOperationResult result = service.forgetByDescriptionV2(
                    TENANT, USER, null, "likes Java", "call-forget-1", null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

            assertThat(result).isInstanceOf(MemoryOperationResult.Forgotten.class);
            verify(operationLedger).recordOutcome(any(VerifiedOperationIdentity.class), eq("FORGOTTEN"), eq(fact.getId()), any());
        }

        @Test
        void forgetByDescriptionReplay_returnsPriorResult() {
            UserFact fact = new UserFact(TENANT, USER, "likes Java", "general", null, null, null);

            var opId = new MemoryOperationLedger.OperationIdentity(
                    "hash-f", TENANT, USER, "FORGET", null,
                    null, "", "TOOL_CALL", "call-forget-1");
            String payloadHash = MemoryOperationLedger.computePayloadHash("likes Java");
            var prior = new MemoryOperationLedger.PriorOutcome(
                    "FORGOTTEN", fact.getId(),
                    java.time.Instant.now().minusSeconds(30),
                    java.time.Instant.now().plusSeconds(270),
                    null, payloadHash,
                    java.time.Instant.now().plusSeconds(270));
            when(operationLedger.computeToolCallIdentity(TENANT, USER, "FORGET", "call-forget-1"))
                    .thenReturn(opId);
            when(operationLedger.findPriorOutcome(opId.hash()))
                    .thenReturn(Optional.of(prior));
            when(operationLedger.isExpired(prior)).thenReturn(false);
            when(operationLedger.verifyPayloadBinding(eq(prior), any()))
                    .thenReturn(Optional.empty());
            when(repository.findByIdAndTenantIdAndUserId(fact.getId(), TENANT, USER))
                    .thenReturn(Optional.of(fact));

            MemoryOperationResult result = service.forgetByDescriptionV2(
                    TENANT, USER, null, "likes Java", "call-forget-1", null, Instant.now(), "hash-f", Instant.now().plusSeconds(300));

            assertThat(result).isInstanceOf(MemoryOperationResult.Forgotten.class);
            verify(repository, never()).save(any());
        }
    }

    @Nested
    class ReadOnlyPolicyEnforcement {

        @Test
        void retrieveForContextReturnsEmptyWhenPolicyDenied() {
            when(operationPolicy.checkAutoRecall(eq(TENANT), any()))
                    .thenReturn(new MemoryOperationPolicy.PolicyResult(false,
                            "Memory module is disabled"));

            List<UserFact> result = service.retrieveForContext(
                    TENANT, USER, null, "query", 10, null);

            assertThat(result).isEmpty();
            verify(repository, never()).findAllByTenantIdAndUserIdAndForgottenFalse(
                    any(), any(), any(Pageable.class));
        }

        @Test
        void listFactsReturnsEmptyWhenPolicyDenied() {
            when(operationPolicy.checkListView(TENANT))
                    .thenReturn(new MemoryOperationPolicy.PolicyResult(false,
                            "Memory module is disabled"));

            Page<UserFact> result = service.listFacts(
                    TENANT, USER, null, null, Pageable.unpaged());

            assertThat(result).isEmpty();
            verify(repository, never()).findAllByTenantIdAndUserIdAndForgottenFalse(
                    any(), any(), any(Pageable.class));
        }

        @Test
        void getStatsReturnsZerosWhenPolicyDenied() {
            when(operationPolicy.checkListView(TENANT))
                    .thenReturn(new MemoryOperationPolicy.PolicyResult(false,
                            "Memory module is disabled"));

            MemoryStatsResponse result = service.getStats(TENANT, USER);

            assertThat(result.totalFacts()).isZero();
            assertThat(result.maxFacts()).isZero();
            assertThat(result.categoryCounts()).isEmpty();
            verify(repository, never()).countByTenantIdAndUserIdAndForgottenFalse(any(), any());
        }

        @Test
        void exportFactsReturnsEmptyWhenPolicyDenied() {
            when(operationPolicy.checkExport(TENANT))
                    .thenReturn(new MemoryOperationPolicy.PolicyResult(false,
                            "Memory module is disabled"));

            MemoryExportResponse result = service.exportFacts(TENANT, USER);

            assertThat(result.totalFacts()).isZero();
            assertThat(result.facts()).isEmpty();
            verify(repository, never()).findAllByTenantIdAndUserIdAndForgottenFalse(
                    any(), any(), any(Pageable.class));
        }
    }

    @Nested
    class DedupDoesNotRecordInLedger {

        @Test
        void noOpDedupDoesNotRecordInLedger() {
            var opId = new MemoryOperationLedger.OperationIdentity(
                    "hash-d", TENANT, USER, "REMEMBER", "msg-1", "ch", "");
            when(operationLedger.computeIdentity(any(), any(), any(), any(), any(), any()))
                    .thenReturn(opId);
            when(operationLedger.findPriorOutcome(opId.hash())).thenReturn(Optional.empty());

            UserFact existing = new UserFact(TENANT, USER, "fact", "general", null, null, null);
            when(repository.findByIdAndTenantIdAndUserId(existing.getId(), TENANT, USER))
                    .thenReturn(Optional.of(existing));
            when(deduplicationService.evaluate(any(), any(), any(), any(), any(), any(), any()))
                    .thenReturn(new MemoryDeduplicationService.DedupDecision.NoOpDedup(existing.getId()));

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "fact", "general",
                    null, null, null, OriginAuthor.USER,
                    ExtractionMethod.TOOL_EXTRACTION, null,
                    "msg-1", null, null, List.of(), null, null, null, null, null);

            assertThat(result).isInstanceOf(MemoryOperationResult.AlreadyApplied.class);
            verify(operationLedger, never()).recordOutcome(any(VerifiedOperationIdentity.class), any(), any(), any());
        }

        @Test
        void storeNewRecordsInLedger() {
            var opId = new MemoryOperationLedger.OperationIdentity(
                    "hash-s", TENANT, USER, "REMEMBER", null, null, "", "TOOL_CALL", "tc-s1");
            when(operationLedger.computeToolCallIdentity(TENANT, USER, "REMEMBER", "tc-s1"))
                    .thenReturn(opId);
            when(operationLedger.findPriorOutcome(opId.hash())).thenReturn(Optional.empty());

            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(deduplicationService.evaluate(any(), any(), any(), any(), any(), any(), any()))
                    .thenReturn(new MemoryDeduplicationService.DedupDecision.StoreNew());

            MemoryOperationResult result = service.storeFactV2(
                    TENANT, USER, "new fact", "general",
                    null, null, null, OriginAuthor.USER,
                    ExtractionMethod.TOOL_EXTRACTION, null,
                    "msg-1", null, null, List.of(), "tc-s1", null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

            assertThat(result).isInstanceOf(MemoryOperationResult.Stored.class);
            verify(operationLedger).recordOutcome(any(VerifiedOperationIdentity.class), eq("STORED"), any(), any());
        }
    }

    // ── Scope change ────────────────────────────────────────────────────

    @Nested
    class ScopeChange {

        @Test
        void changeScopeGlobalToProject() {
            UserFact fact = new UserFact(TENANT, USER, "fact", "general",
                    null, null, null);
            when(repository.findByIdAndTenantIdAndUserId(fact.getId(), TENANT, USER))
                    .thenReturn(Optional.of(fact));
            when(repository.save(any(UserFact.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            MemoryOperationResult result = service.changeScopeV2(
                    TENANT, USER, fact.getId(), PROJECT_A, fact.getVersion(),
                    validTokenFor("SCOPE_CHANGE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.ScopeChanged.class);
            var sc = (MemoryOperationResult.ScopeChanged) result;
            assertThat(sc.updated().getProjectId()).isEqualTo(PROJECT_A);
            assertThat(sc.updated().getLastModifiedBy()).isEqualTo("user");
            verify(repository).save(fact);
            verify(auditService).record(
                    argThat(entry -> entry.getAction() == AuditAction.FACT_SCOPE_CHANGED));
        }

        @Test
        void changeScopeProjectToGlobal() {
            UserFact fact = new UserFact(TENANT, USER, "fact", "general",
                    null, PROJECT_A, null);
            when(repository.findByIdAndTenantIdAndUserId(fact.getId(), TENANT, USER))
                    .thenReturn(Optional.of(fact));
            when(repository.save(any(UserFact.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            MemoryOperationResult result = service.changeScopeV2(
                    TENANT, USER, fact.getId(), null, fact.getVersion(),
                    validTokenFor("SCOPE_CHANGE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.ScopeChanged.class);
            assertThat(((MemoryOperationResult.ScopeChanged) result).updated().getProjectId())
                    .isNull();
        }

        @Test
        void changeScopeProjectToProject() {
            UserFact fact = new UserFact(TENANT, USER, "fact", "general",
                    null, PROJECT_A, null);
            when(repository.findByIdAndTenantIdAndUserId(fact.getId(), TENANT, USER))
                    .thenReturn(Optional.of(fact));
            when(repository.save(any(UserFact.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            MemoryOperationResult result = service.changeScopeV2(
                    TENANT, USER, fact.getId(), PROJECT_B, fact.getVersion(),
                    validTokenFor("SCOPE_CHANGE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.ScopeChanged.class);
            assertThat(((MemoryOperationResult.ScopeChanged) result).updated().getProjectId())
                    .isEqualTo(PROJECT_B);
        }

        @Test
        void changeScopeReturnsVersionConflictOnStaleLock() {
            UserFact fact = new UserFact(TENANT, USER, "fact", "general",
                    null, null, null);
            when(repository.findByIdAndTenantIdAndUserId(fact.getId(), TENANT, USER))
                    .thenReturn(Optional.of(fact));

            MemoryOperationResult result = service.changeScopeV2(
                    TENANT, USER, fact.getId(), PROJECT_A,
                    fact.getVersion() + 999L, validTokenFor("SCOPE_CHANGE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.VersionConflict.class);
            verify(repository, never()).save(any());
        }

        @Test
        void changeScopeReturnsNotFoundWhenMissing() {
            when(repository.findByIdAndTenantIdAndUserId("unknown", TENANT, USER))
                    .thenReturn(Optional.empty());

            MemoryOperationResult result = service.changeScopeV2(
                    TENANT, USER, "unknown", PROJECT_A, 0L,
                    validTokenFor("SCOPE_CHANGE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.NotFound.class);
        }

        @Test
        void changeScopeReturnsAlreadyForgottenOnDeletedFact() {
            UserFact fact = new UserFact(TENANT, USER, "fact", "general",
                    null, null, null);
            fact.setForgotten(true);
            when(repository.findByIdAndTenantIdAndUserId(fact.getId(), TENANT, USER))
                    .thenReturn(Optional.of(fact));

            MemoryOperationResult result = service.changeScopeV2(
                    TENANT, USER, fact.getId(), PROJECT_A, fact.getVersion(),
                    validTokenFor("SCOPE_CHANGE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.AlreadyForgotten.class);
        }

        @Test
        void changeScopeReturnsUnauthorizedWhenNoProjectAccess() {
            UserFact fact = new UserFact(TENANT, USER, "fact", "general",
                    null, null, null);
            when(repository.findByIdAndTenantIdAndUserId(fact.getId(), TENANT, USER))
                    .thenReturn(Optional.of(fact));
            when(projectAccessPolicy.canAccess(TENANT, USER, PROJECT_A))
                    .thenReturn(false);

            MemoryOperationResult result = service.changeScopeV2(
                    TENANT, USER, fact.getId(), PROJECT_A, fact.getVersion(),
                    validTokenFor("SCOPE_CHANGE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.Unauthorized.class);
            verify(repository, never()).save(any());
        }

        @Test
        void changeScopeReturnsPolicyDeniedWhenModuleDisabled() {
            when(operationPolicy.checkManualEdit(TENANT))
                    .thenReturn(new MemoryOperationPolicy.PolicyResult(
                            false, "Module disabled"));

            MemoryOperationResult result = service.changeScopeV2(
                    TENANT, USER, "any-id", PROJECT_A, 0L,
                    validTokenFor("SCOPE_CHANGE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.PolicyDenied.class);
        }

        @Test
        void changeScopeNoOpWhenScopeUnchanged() {
            UserFact fact = new UserFact(TENANT, USER, "fact", "general",
                    null, PROJECT_A, null);
            when(repository.findByIdAndTenantIdAndUserId(fact.getId(), TENANT, USER))
                    .thenReturn(Optional.of(fact));

            MemoryOperationResult result = service.changeScopeV2(
                    TENANT, USER, fact.getId(), PROJECT_A, fact.getVersion(),
                    validTokenFor("SCOPE_CHANGE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.ScopeChanged.class);
            verify(repository, never()).save(any());
            verify(auditService, never()).record(any());
        }

        @Test
        void changeScopeCatchesOptimisticLockException() {
            UserFact fact = new UserFact(TENANT, USER, "fact", "general",
                    null, null, null);
            when(repository.findByIdAndTenantIdAndUserId(fact.getId(), TENANT, USER))
                    .thenReturn(Optional.of(fact));
            when(repository.save(any(UserFact.class)))
                    .thenThrow(new ObjectOptimisticLockingFailureException(
                            UserFact.class.getName(), fact.getId()));

            MemoryOperationResult result = service.changeScopeV2(
                    TENANT, USER, fact.getId(), PROJECT_A, null,
                    validTokenFor("SCOPE_CHANGE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.VersionConflict.class);
        }
    }

    // ── Batch forget V2 (per-entry outcomes) ────────────────────────────

    @Nested
    class BatchForgetV2 {

        @Test
        void returnsPerEntryOutcomes() {
            UserFact active = new UserFact(TENANT, USER, "active fact", "general",
                    null, null, null);
            UserFact forgotten = new UserFact(TENANT, USER, "forgotten fact", "general",
                    null, null, null);
            forgotten.setForgotten(true);

            when(repository.findAllByIdInAndTenantIdAndUserId(
                    List.of(active.getId(), forgotten.getId(), "missing"),
                    TENANT, USER))
                    .thenReturn(List.of(active, forgotten));

            MemoryOperationResult result = service.batchForgetV2(
                    TENANT, USER,
                    List.of(active.getId(), forgotten.getId(), "missing"),
                    validTokenFor("BATCH_FORGET"));

            assertThat(result).isInstanceOf(MemoryOperationResult.BatchForgetResult.class);
            var br = (MemoryOperationResult.BatchForgetResult) result;
            assertThat(br.forgottenCount()).isEqualTo(1);
            assertThat(br.outcomes()).containsEntry(active.getId(), "FORGOTTEN");
            assertThat(br.outcomes()).containsEntry(forgotten.getId(), "ALREADY_FORGOTTEN");
            assertThat(br.outcomes()).containsEntry("missing", "NOT_FOUND");
            assertThat(active.isForgotten()).isTrue();
        }

        @Test
        void emptyListReturnsEmptyResult() {
            MemoryOperationResult result = service.batchForgetV2(
                    TENANT, USER, List.of());

            assertThat(result).isInstanceOf(MemoryOperationResult.BatchForgetResult.class);
            var br = (MemoryOperationResult.BatchForgetResult) result;
            assertThat(br.forgottenCount()).isZero();
            assertThat(br.outcomes()).isEmpty();
        }

        @Test
        void returnsPolicyDeniedWhenModuleDisabled() {
            when(operationPolicy.checkManualForget(TENANT))
                    .thenReturn(new MemoryOperationPolicy.PolicyResult(
                            false, "Module disabled"));

            MemoryOperationResult result = service.batchForgetV2(
                    TENANT, USER, List.of("any-id"),
                    validTokenFor("BATCH_FORGET"));

            assertThat(result).isInstanceOf(MemoryOperationResult.PolicyDenied.class);
        }

        @Test
        void auditsEachForgottenFact() {
            UserFact a = new UserFact(TENANT, USER, "fact a", "general",
                    null, null, null);
            UserFact b = new UserFact(TENANT, USER, "fact b", "general",
                    null, null, null);

            when(repository.findAllByIdInAndTenantIdAndUserId(
                    List.of(a.getId(), b.getId()), TENANT, USER))
                    .thenReturn(List.of(a, b));

            service.batchForgetV2(TENANT, USER, List.of(a.getId(), b.getId()),
                    validTokenFor("BATCH_FORGET"));

            verify(auditService, times(2)).record(
                    argThat(entry -> entry.getAction() == AuditAction.FACT_BATCH_FORGOTTEN));
        }
    }

    // ── Scope-level deletion ────────────────────────────────────────────

    @Nested
    class ForgetByScope {

        @Test
        void forgetsByScopeProject() {
            when(repository.findActiveIdsByProjectIdAndUser(PROJECT_A, TENANT, USER))
                    .thenReturn(List.of("f1", "f2", "f3"));
            when(repository.forgetByProjectIdAndUser(PROJECT_A, TENANT, USER))
                    .thenReturn(3);

            MemoryOperationResult result = service.forgetByScope(
                    TENANT, USER, PROJECT_A, validTokenFor("FORGET_BY_SCOPE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.Forgotten.class);
            assertThat(((MemoryOperationResult.Forgotten) result).count()).isEqualTo(3);
        }

        @Test
        void forgetsByScopeGlobal() {
            when(repository.findActiveGlobalIdsByUser(TENANT, USER))
                    .thenReturn(List.of("g1", "g2", "g3", "g4", "g5"));
            when(repository.forgetGlobalByUser(TENANT, USER))
                    .thenReturn(5);

            MemoryOperationResult result = service.forgetByScope(
                    TENANT, USER, null, validTokenFor("FORGET_BY_SCOPE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.Forgotten.class);
            assertThat(((MemoryOperationResult.Forgotten) result).count()).isEqualTo(5);
        }

        @Test
        void forgetByScopeSchedulesVectorRemovalForAffectedFacts() {
            when(repository.findActiveIdsByProjectIdAndUser(PROJECT_A, TENANT, USER))
                    .thenReturn(List.of("v1", "v2"));
            when(repository.forgetByProjectIdAndUser(PROJECT_A, TENANT, USER))
                    .thenReturn(2);

            service.forgetByScope(TENANT, USER, PROJECT_A, validTokenFor("FORGET_BY_SCOPE"));

            verify(vectorService).removeFact("v1");
            verify(vectorService).removeFact("v2");
        }

        @Test
        void returnsPolicyDeniedWhenModuleDisabled() {
            when(operationPolicy.checkManualForget(TENANT))
                    .thenReturn(new MemoryOperationPolicy.PolicyResult(
                            false, "Module disabled"));

            MemoryOperationResult result = service.forgetByScope(
                    TENANT, USER, PROJECT_A, validTokenFor("FORGET_BY_SCOPE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.PolicyDenied.class);
        }

        @Test
        void scopeForgetSucceedsWithoutProjectAccess() {
            // Per §5a: users retain the right to forget their own facts after
            // project access revocation. Deletion does not disclose fact content
            // (Forgotten result returns only the count).
            when(projectAccessPolicy.canAccess(TENANT, USER, PROJECT_A))
                    .thenReturn(false);
            when(repository.findActiveIdsByProjectIdAndUser(PROJECT_A, TENANT, USER))
                    .thenReturn(List.of());
            when(repository.forgetByProjectIdAndUser(PROJECT_A, TENANT, USER))
                    .thenReturn(0);

            MemoryOperationResult result = service.forgetByScope(
                    TENANT, USER, PROJECT_A, validTokenFor("FORGET_BY_SCOPE"));

            assertThat(result).isInstanceOf(MemoryOperationResult.Forgotten.class);
        }

        @Test
        void emptyResultDoesNotAudit() {
            when(repository.findActiveGlobalIdsByUser(TENANT, USER))
                    .thenReturn(List.of());
            when(repository.forgetGlobalByUser(TENANT, USER)).thenReturn(0);

            service.forgetByScope(TENANT, USER, null, validTokenFor("FORGET_BY_SCOPE"));

            verify(auditService, never()).record(any());
        }
    }

    // ── Import preview ────────────────────────────────────────────────

    @Nested
    class ImportPreview {

        @Test
        void previewReturnsCorrectCounts() {
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(repository.existsActiveGlobalWithContent(eq(TENANT), eq(USER), any()))
                    .thenReturn(false);
            when(repository.existsForgottenWithContent(eq(TENANT), eq(USER), any(), any()))
                    .thenReturn(false);
            when(correctionRepository.existsSupersededContentInScope(
                    eq(TENANT), eq(USER), any(), any()))
                    .thenReturn(false);

            var request = new MemoryImportRequest(2, null, List.of(
                    new MemoryImportEntry(null, "fact 1", "general", null,
                            null, null, null, null, null, null, null, null,
                            null, null, null, null),
                    new MemoryImportEntry(null, "fact 2", "preference", null,
                            null, null, null, null, null, null, null, null,
                            null, null, null, null)
            ));

            ImportPreviewResponse preview = service.previewImport(TENANT, USER, request);

            assertThat(preview.totalEntries()).isEqualTo(2);
            assertThat(preview.willImport()).isEqualTo(2);
            assertThat(preview.previewToken()).isNotNull();
            assertThat(preview.entries()).hasSize(2);
            assertThat(preview.entries().get(0).predictedOutcome()).isEqualTo("WILL_IMPORT");
        }

        @Test
        void previewIdentifiesDuplicates() {
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(repository.existsActiveGlobalWithContent(TENANT, USER, "existing fact"))
                    .thenReturn(true);
            when(repository.existsForgottenWithContent(eq(TENANT), eq(USER), any(), any()))
                    .thenReturn(false);
            when(correctionRepository.existsSupersededContentInScope(
                    eq(TENANT), eq(USER), any(), any()))
                    .thenReturn(false);

            var request = new MemoryImportRequest(2, null, List.of(
                    new MemoryImportEntry(null, "Existing fact", "general", null,
                            null, null, null, null, null, null, null, null,
                            null, null, null, null)
            ));

            ImportPreviewResponse preview = service.previewImport(TENANT, USER, request);

            assertThat(preview.willSkipDuplicate()).isEqualTo(1);
            assertThat(preview.entries().get(0).predictedOutcome()).isEqualTo("DUPLICATE");
        }

        @Test
        void previewMarksResurrectionAsWarning() {
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(repository.existsActiveGlobalWithContent(eq(TENANT), eq(USER), any()))
                    .thenReturn(false);
            when(repository.existsForgottenWithContent(TENANT, USER, null, "forgotten fact"))
                    .thenReturn(true);
            when(correctionRepository.existsSupersededContentInScope(
                    eq(TENANT), eq(USER), any(), any()))
                    .thenReturn(false);

            var request = new MemoryImportRequest(2, null, List.of(
                    new MemoryImportEntry(null, "Forgotten fact", "general", null,
                            null, null, null, null, null, null, null, null,
                            null, null, null, null)
            ));

            ImportPreviewResponse preview = service.previewImport(TENANT, USER, request);

            assertThat(preview.willSkipResurrection()).isEqualTo(1);
            assertThat(preview.entries().get(0).predictedOutcome())
                    .isEqualTo("RESURRECTION_WARNING");
        }

        @Test
        void previewTokenIsUniquePerCall() {
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(repository.existsActiveGlobalWithContent(eq(TENANT), eq(USER), any()))
                    .thenReturn(false);
            when(repository.existsForgottenWithContent(eq(TENANT), eq(USER), any(), any()))
                    .thenReturn(false);
            when(correctionRepository.existsSupersededContentInScope(
                    eq(TENANT), eq(USER), any(), any()))
                    .thenReturn(false);

            var request = new MemoryImportRequest(2, null, List.of(
                    new MemoryImportEntry(null, "fact", "general", null,
                            null, null, null, null, null, null, null, null,
                            null, null, null, null)
            ));

            ImportPreviewResponse p1 = service.previewImport(TENANT, USER, request);
            ImportPreviewResponse p2 = service.previewImport(TENANT, USER, request);

            assertThat(p1.previewToken()).isNotEqualTo(p2.previewToken());
        }

        @Test
        void previewCachesPayload() {
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(repository.existsActiveGlobalWithContent(eq(TENANT), eq(USER), any()))
                    .thenReturn(false);
            when(repository.existsForgottenWithContent(eq(TENANT), eq(USER), any(), any()))
                    .thenReturn(false);
            when(correctionRepository.existsSupersededContentInScope(
                    eq(TENANT), eq(USER), any(), any()))
                    .thenReturn(false);

            var request = new MemoryImportRequest(2, null, List.of(
                    new MemoryImportEntry(null, "fact", "general", null,
                            null, null, null, null, null, null, null, null,
                            null, null, null, null)
            ));

            ImportPreviewResponse preview = service.previewImport(TENANT, USER, request);

            assertThat(importPreviewCache.get(preview.previewToken())).isPresent();
        }
    }

    // ── Import confirmation ────────────────────────────────────────────

    @Nested
    class ImportConfirmation {

        private String setupPreviewAndGetToken() {
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(repository.existsActiveGlobalWithContent(eq(TENANT), eq(USER), any()))
                    .thenReturn(false);
            when(repository.existsForgottenWithContent(eq(TENANT), eq(USER), any(), any()))
                    .thenReturn(false);
            when(correctionRepository.existsSupersededContentInScope(
                    eq(TENANT), eq(USER), any(), any()))
                    .thenReturn(false);
            when(repository.save(any(UserFact.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            var request = new MemoryImportRequest(2, null, List.of(
                    new MemoryImportEntry(null, "fact 1", "general", null,
                            null, null, null, null, null, null, null, null,
                            null, null, null, null)
            ));

            ImportPreviewResponse preview = service.previewImport(TENANT, USER, request);
            return preview.previewToken();
        }

        @Test
        void confirmValidTokenImportsFacts() {
            String token = setupPreviewAndGetToken();

            MemoryOperationResult result = service.confirmImport(
                    TENANT, USER, token, false,
                    validTokenFor("IMPORT_CONFIRM"));

            assertThat(result).isInstanceOf(MemoryOperationResult.ImportResult.class);
            var ir = (MemoryOperationResult.ImportResult) result;
            assertThat(ir.summary().imported()).isEqualTo(1);
            verify(repository).save(any(UserFact.class));
        }

        @Test
        void confirmExpiredTokenReturnsExpiredIdentity() {
            MemoryOperationResult result = service.confirmImport(
                    TENANT, USER, "nonexistent-token", false,
                    validTokenFor("IMPORT_CONFIRM"));

            assertThat(result).isInstanceOf(MemoryOperationResult.ExpiredIdentity.class);
        }

        @Test
        void confirmMarksTokenAsCompletedForLostResponseRecovery() {
            String token = setupPreviewAndGetToken();

            service.confirmImport(TENANT, USER, token, false,
                    validTokenFor("IMPORT_CONFIRM"));

            assertThat(importPreviewCache.get(token)).isPresent();
            assertThat(importPreviewCache.get(token).get().isCompleted()).isTrue();
        }

        @Test
        void confirmWithResurrectionOptInCreatesNewFact() {
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(repository.existsActiveGlobalWithContent(eq(TENANT), eq(USER), any()))
                    .thenReturn(false);
            when(repository.existsForgottenWithContent(TENANT, USER, null, "forgotten fact"))
                    .thenReturn(true);
            when(correctionRepository.existsSupersededContentInScope(
                    eq(TENANT), eq(USER), any(), any()))
                    .thenReturn(false);
            when(repository.save(any(UserFact.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            var request = new MemoryImportRequest(2, null, List.of(
                    new MemoryImportEntry(null, "Forgotten fact", "general", null,
                            null, null, null, null, null, null, null, null,
                            null, null, null, null)
            ));
            ImportPreviewResponse preview = service.previewImport(TENANT, USER, request);
            assertThat(preview.willSkipResurrection()).isEqualTo(1);

            MemoryOperationResult result = service.confirmImport(
                    TENANT, USER, preview.previewToken(), true,
                    validTokenFor("IMPORT_CONFIRM"));

            assertThat(result).isInstanceOf(MemoryOperationResult.ImportResult.class);
            assertThat(((MemoryOperationResult.ImportResult) result).summary().imported())
                    .isEqualTo(1);
        }

        @Test
        void confirmWithResurrectionOptOutSkips() {
            when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                    .thenReturn(0L);
            when(repository.existsActiveGlobalWithContent(eq(TENANT), eq(USER), any()))
                    .thenReturn(false);
            when(repository.existsForgottenWithContent(TENANT, USER, null, "forgotten fact"))
                    .thenReturn(true);
            when(correctionRepository.existsSupersededContentInScope(
                    eq(TENANT), eq(USER), any(), any()))
                    .thenReturn(false);

            var request = new MemoryImportRequest(2, null, List.of(
                    new MemoryImportEntry(null, "Forgotten fact", "general", null,
                            null, null, null, null, null, null, null, null,
                            null, null, null, null)
            ));
            ImportPreviewResponse preview = service.previewImport(TENANT, USER, request);

            MemoryOperationResult result = service.confirmImport(
                    TENANT, USER, preview.previewToken(), false,
                    validTokenFor("IMPORT_CONFIRM"));

            assertThat(result).isInstanceOf(MemoryOperationResult.ImportResult.class);
            var ir = (MemoryOperationResult.ImportResult) result;
            assertThat(ir.summary().imported()).isZero();
            assertThat(ir.summary().skippedResurrection()).isEqualTo(1);
        }

        @Test
        void confirmReturnsPolicyDeniedWhenModuleDisabled() {
            String token = setupPreviewAndGetToken();

            when(operationPolicy.checkImport(TENANT))
                    .thenReturn(new MemoryOperationPolicy.PolicyResult(
                            false, "Module disabled"));

            MemoryOperationResult result = service.confirmImport(
                    TENANT, USER, token, false,
                    validTokenFor("IMPORT_CONFIRM"));

            assertThat(result).isInstanceOf(MemoryOperationResult.PolicyDenied.class);
        }

        @Test
        void confirmRejectsTokenFromDifferentUser() {
            String token = setupPreviewAndGetToken();

            // The operationToken was issued for TENANT/USER, so verifying it
            // against a different userId returns InvalidInput (token mismatch).
            MemoryOperationResult result = service.confirmImport(
                    TENANT, "other-user", token, false,
                    validTokenFor("IMPORT_CONFIRM"));

            assertThat(result).isInstanceOf(MemoryOperationResult.InvalidInput.class);
            assertThat(((MemoryOperationResult.InvalidInput) result).field())
                    .isEqualTo("operationToken");
        }

        @Test
        void confirmRejectsTokenFromDifferentTenant() {
            String token = setupPreviewAndGetToken();

            when(operationPolicy.checkImport("other-tenant"))
                    .thenReturn(new MemoryOperationPolicy.PolicyResult(true, null));

            // The operationToken was issued for TENANT/USER, so verifying it
            // against a different tenantId returns InvalidInput (token mismatch).
            MemoryOperationResult result = service.confirmImport(
                    "other-tenant", USER, token, false,
                    validTokenFor("IMPORT_CONFIRM"));

            assertThat(result).isInstanceOf(MemoryOperationResult.InvalidInput.class);
            assertThat(((MemoryOperationResult.InvalidInput) result).field())
                    .isEqualTo("operationToken");
        }
    }

    // ── List facts with scope/source filters (composable via JPA Specifications) ─

    @Nested
    class ListFactsFiltered {

        @SuppressWarnings("unchecked")
        @Test
        void globalScopeFilterUsesSpecification() {
            when(repository.findAll(any(Specification.class), any(Pageable.class)))
                    .thenReturn(Page.empty());

            service.listFacts(TENANT, USER, null, null, "GLOBAL", null,
                    Pageable.ofSize(20));

            verify(repository).findAll(
                    any(Specification.class), any(Pageable.class));
        }

        @SuppressWarnings("unchecked")
        @Test
        void projectScopeFilterUsesSpecification() {
            when(repository.findAll(any(Specification.class), any(Pageable.class)))
                    .thenReturn(Page.empty());

            service.listFacts(TENANT, USER, null, null, "PROJECT", null,
                    Pageable.ofSize(20));

            verify(repository).findAll(
                    any(Specification.class), any(Pageable.class));
        }

        @SuppressWarnings("unchecked")
        @Test
        void sourceTypeFilterUsesSpecification() {
            when(repository.findAll(any(Specification.class), any(Pageable.class)))
                    .thenReturn(Page.empty());

            service.listFacts(TENANT, USER, null, null, null, "ai",
                    Pageable.ofSize(20));

            verify(repository).findAll(
                    any(Specification.class), any(Pageable.class));
        }

        @SuppressWarnings("unchecked")
        @Test
        void globalScopeWithSourceFilterCombinesViaSpecification() {
            when(repository.findAll(any(Specification.class), any(Pageable.class)))
                    .thenReturn(Page.empty());

            // Previously mutually exclusive — F-04 now composes both predicates
            service.listFacts(TENANT, USER, null, null, "GLOBAL", "user",
                    Pageable.ofSize(20));

            verify(repository).findAll(
                    any(Specification.class), any(Pageable.class));
        }
    }

    // ── Fail-closed identity admission ───────────────────────────────────

    @Nested
    class FailClosedAdmission {

        @Test
        void storeFact_userDirect_rejectsWithoutToken() {
            // The 1-arg overload must reject UserDirect immediately without
            // reaching the management-identity pipeline.
            MemoryOperationResult result = service.storeFact(
                    new StoreFactCommand.UserDirect(TENANT, USER, "fact", "general", null));

            assertThat(result).isInstanceOf(MemoryOperationResult.InvalidInput.class);
            var inv = (MemoryOperationResult.InvalidInput) result;
            assertThat(inv.field()).isEqualTo("operationToken");
        }

        @Test
        void storeFact_toolRemember_rejectsWithoutToolCallId() {
            // ToolRemember with a null toolCallId must be rejected before any
            // ledger or policy interaction.
            MemoryOperationResult result = service.storeFact(
                    new StoreFactCommand.ToolRemember(
                            TENANT, USER, "Likes Python", "preference",
                            "conv1", "proj1", 0.9,
                            OriginAuthor.ASSISTANT, null, null,
                            List.of(), null, "msg-1", null, null, null,
                            Instant.now(), "test-reservation", Instant.now().plusSeconds(300)));

            assertThat(result).isInstanceOf(MemoryOperationResult.InvalidInput.class);
            var inv = (MemoryOperationResult.InvalidInput) result;
            assertThat(inv.field()).isEqualTo("toolCallId");
        }

        @Test
        void forgetByDescriptionV2_rejectsWithoutToolCallId() {
            // A null toolCallId must be rejected before the ledger lookup or
            // policy check are reached.
            MemoryOperationResult result = service.forgetByDescriptionV2(
                    TENANT, USER, null, "some description", null, null, Instant.now(), "test-reservation", Instant.now().plusSeconds(300));

            assertThat(result).isInstanceOf(MemoryOperationResult.InvalidInput.class);
            var inv = (MemoryOperationResult.InvalidInput) result;
            assertThat(inv.field()).isEqualTo("toolCallId");
        }

        @Test
        void updateFactV2_rejectsWithoutToken() {
            // A null token must be denied by resolveManagementIdentity before
            // any fact lookup or ledger interaction occurs.
            MemoryOperationResult result = service.updateFactV2(
                    TENANT, USER, "fact-1", "New content", null,
                    0L, ActorType.USER, null);

            assertThat(result).isInstanceOf(MemoryOperationResult.InvalidInput.class);
            var inv = (MemoryOperationResult.InvalidInput) result;
            assertThat(inv.field()).isEqualTo("operationToken");
        }

        @Test
        void forgetByIdV2_rejectsWithoutToken() {
            // A null token must be denied by resolveManagementIdentity before
            // any fact lookup or ledger interaction occurs.
            MemoryOperationResult result = service.forgetByIdV2(
                    TENANT, USER, "fact-1", null, ActorType.USER, null);

            assertThat(result).isInstanceOf(MemoryOperationResult.InvalidInput.class);
            var inv = (MemoryOperationResult.InvalidInput) result;
            assertThat(inv.field()).isEqualTo("operationToken");
        }
    }

    // ── Violation reproduction (Section 4) ──────────────────────────────

    @Nested
    class IdentityContractViolations {

        /**
         * Verifies that resolveManagementIdentity uses the token's embedded
         * expiresAt rather than recomputing from current config. A config
         * change between issuance and verification must not alter the
         * identity's temporal binding.
         */
        @Test
        void configChangeDoesNotAlterManagementIdentityExpiry() {
            long issuedAt200sAgo = Instant.now().getEpochSecond() - 200;
            long expiresAtFromIssuance = issuedAt200sAgo + 300; // original 300s validity
            String token = "test-token";
            when(tokenService.verifyToken(eq(token), eq(TENANT), eq(USER)))
                    .thenReturn(Optional.of(new MemoryOperationTokenService.VerifiedToken(
                            TOKEN_NONCE, "CREATE", issuedAt200sAgo, expiresAtFromIssuance)));

            // Config: 300s validity
            when(configResolver.resolve(any())).thenReturn(configWithValidity(300));
            var admission1 = service.resolveManagementIdentity(
                    token, TENANT, USER, "CREATE", "payload");
            assertThat(admission1).isInstanceOf(
                    PersonalMemoryService.IdentityAdmission.Admitted.class);
            var id1 = ((PersonalMemoryService.IdentityAdmission.Admitted) admission1)
                    .identity();
            assertThat(id1.isExpiredAt(Instant.now()))
                    .as("Identity should be valid with original config")
                    .isFalse();

            // Config shortened to 100s — identity must keep original expiry
            when(configResolver.resolve(any())).thenReturn(configWithValidity(100));
            var admission2 = service.resolveManagementIdentity(
                    token, TENANT, USER, "CREATE", "payload");
            assertThat(admission2).isInstanceOf(
                    PersonalMemoryService.IdentityAdmission.Admitted.class);
            var id2 = ((PersonalMemoryService.IdentityAdmission.Admitted) admission2)
                    .identity();

            // FIX: same token always produces the same expiry
            assertThat(id1.expiresAt()).isEqualTo(id2.expiresAt());
            assertThat(id2.isExpiredAt(Instant.now()))
                    .as("Identity must remain valid — expiry comes from token, not config")
                    .isFalse();
        }

        /**
         * Verifies that buildToolIdentity produces a correctly structured
         * identity from pre-computed reservationId, issuedAt, and expiresAt,
         * and that admitIdentity accepts it when not expired.
         */
        @Test
        void buildToolIdentityConstructsCorrectIdentityAndAdmitsWhenValid() {
            Instant issuedAt = Instant.now().minusSeconds(60);
            Instant expiresAt = issuedAt.plusSeconds(300);

            VerifiedOperationIdentity identity = service.buildToolIdentity(
                    TENANT, USER, "REMEMBER", "reservation-1",
                    issuedAt, expiresAt, "payload");

            assertThat(identity.hash()).isEqualTo("reservation-1");
            assertThat(identity.issuedAt()).isEqualTo(issuedAt);
            assertThat(identity.expiresAt()).isEqualTo(expiresAt);

            PersonalMemoryService.IdentityAdmission admission =
                    service.admitIdentity(identity);
            assertThat(admission).isInstanceOf(
                    PersonalMemoryService.IdentityAdmission.Admitted.class);
        }

        /**
         * Verifies that changed intent is caught by payload binding
         * verification. The identity hash is a lookup key and doesn't
         * include the payload, but checkPriorOutcome enforces binding:
         * a replay with a different payload is rejected.
         */
        @Test
        void changedIntentRejectedByPayloadBinding() {
            String payloadHashA = MemoryOperationLedger.computePayloadHash("payload-A");
            String payloadHashB = MemoryOperationLedger.computePayloadHash("payload-B");

            var identity = new VerifiedOperationIdentity(
                    "tool-hash", TENANT, USER, "REMEMBER",
                    Instant.now(), Instant.now().plusSeconds(300),
                    payloadHashB,
                    VerifiedOperationIdentity.OriginKind.TOOL_CALL);

            // Ledger has entry bound to payload A
            var prior = new MemoryOperationLedger.PriorOutcome(
                    "STORED", "fact-1",
                    Instant.now().minusSeconds(10),
                    Instant.now().plusSeconds(110),
                    null, payloadHashA,
                    Instant.now().plusSeconds(290));

            when(operationLedger.findPriorOutcome("tool-hash"))
                    .thenReturn(Optional.of(prior));
            when(operationLedger.isExpired(prior)).thenReturn(false);
            when(operationLedger.verifyPayloadBinding(prior, payloadHashB))
                    .thenReturn(Optional.of(
                            "Payload mismatch: operation token was bound to a different request"));

            Optional<MemoryOperationResult> result =
                    service.checkPriorOutcome(identity, TENANT, USER);

            assertThat(result).isPresent();
            assertThat(result.get())
                    .isInstanceOf(MemoryOperationResult.InvalidInput.class);
            var inv = (MemoryOperationResult.InvalidInput) result.get();
            assertThat(inv.reason()).contains("Payload mismatch");
        }

        /**
         * Verifies that after the replay window expires (but within identity
         * validity), only a minimal AlreadyApplied(null) is returned — not
         * the full fact content. This prevents content disclosure after the
         * replay retention period while still blocking re-execution.
         */
        @Test
        void minimalOutcomeAfterReplayWindowExpires() {
            var identity = new VerifiedOperationIdentity(
                    "hash-v4", TENANT, USER, "CREATE",
                    Instant.now().minusSeconds(200),
                    Instant.now().plusSeconds(100),
                    "payload-hash",
                    VerifiedOperationIdentity.OriginKind.MANAGEMENT);

            // Prior: replay window expired 80s ago, identity still valid for 100s
            var prior = new MemoryOperationLedger.PriorOutcome(
                    "STORED", "fact-1",
                    Instant.now().minusSeconds(200),   // created 200s ago
                    Instant.now().minusSeconds(80),    // replay window expired
                    "{\"content\":\"sensitive\"}",
                    "payload-hash",
                    Instant.now().plusSeconds(100));    // identity still valid

            when(operationLedger.findPriorOutcome("hash-v4"))
                    .thenReturn(Optional.of(prior));
            when(operationLedger.isExpired(prior)).thenReturn(false);
            when(operationLedger.verifyPayloadBinding(prior, "payload-hash"))
                    .thenReturn(Optional.empty());

            Optional<MemoryOperationResult> result =
                    service.checkPriorOutcome(identity, TENANT, USER);

            // FIX: minimal result — no content disclosure after replay window
            assertThat(result).isPresent();
            assertThat(result.get())
                    .isInstanceOf(MemoryOperationResult.AlreadyApplied.class);
            var applied = (MemoryOperationResult.AlreadyApplied) result.get();
            assertThat(applied.existing())
                    .as("After replay window, fact content must not be disclosed")
                    .isNull();
        }

        /**
         * Verifies that within the replay window, the full outcome (with
         * content) is returned from checkPriorOutcome.
         */
        @Test
        void fullOutcomeWithinReplayWindow() {
            var identity = new VerifiedOperationIdentity(
                    "hash-v4r", TENANT, USER, "CREATE",
                    Instant.now().minusSeconds(60),
                    Instant.now().plusSeconds(240),
                    "payload-hash",
                    VerifiedOperationIdentity.OriginKind.MANAGEMENT);

            // Prior: replay window still open (60s remaining), identity still valid
            var prior = new MemoryOperationLedger.PriorOutcome(
                    "STORED", "fact-1",
                    Instant.now().minusSeconds(60),
                    Instant.now().plusSeconds(60),    // replay window still open
                    null, "payload-hash",
                    Instant.now().plusSeconds(240));  // identity valid

            when(operationLedger.findPriorOutcome("hash-v4r"))
                    .thenReturn(Optional.of(prior));
            when(operationLedger.isExpired(prior)).thenReturn(false);
            when(operationLedger.verifyPayloadBinding(prior, "payload-hash"))
                    .thenReturn(Optional.empty());

            UserFact fact = new UserFact(TENANT, USER, "fact content",
                    "general", null, null, null);
            try {
                var idField = UserFact.class.getDeclaredField("id");
                idField.setAccessible(true);
                idField.set(fact, "fact-1");
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
            when(repository.findByIdAndTenantIdAndUserId("fact-1", TENANT, USER))
                    .thenReturn(Optional.of(fact));

            Optional<MemoryOperationResult> result =
                    service.checkPriorOutcome(identity, TENANT, USER);

            // Within replay window: full content available
            assertThat(result).isPresent();
            assertThat(result.get())
                    .isInstanceOf(MemoryOperationResult.AlreadyApplied.class);
            var applied = (MemoryOperationResult.AlreadyApplied) result.get();
            assertThat(applied.existing())
                    .as("Within replay window, fact content must be available")
                    .isNotNull();
        }

        /**
         * Verifies that an expired identity is rejected through the admission
         * gate. The dispatcher pre-computes expiresAt; admitIdentity checks
         * the expiry against the current time.
         */
        @Test
        void expiredIdentityRejectedByAdmitIdentity() {
            Instant issuedAt = Instant.now().minusSeconds(400);
            // expiresAt = issuedAt + 300 = now - 100 → expired
            Instant expiresAt = issuedAt.plusSeconds(300);

            VerifiedOperationIdentity identity = service.buildToolIdentity(
                    TENANT, USER, "REMEMBER", "reservation-expired",
                    issuedAt, expiresAt, "payload");

            assertThat(identity.isExpiredAt(Instant.now())).isTrue();

            var admission = service.admitIdentity(identity);

            assertThat(admission)
                    .as("Expired identity must be denied at admission gate")
                    .isInstanceOf(PersonalMemoryService.IdentityAdmission.Denied.class);
            var denied = (PersonalMemoryService.IdentityAdmission.Denied) admission;
            assertThat(denied.error())
                    .isInstanceOf(MemoryOperationResult.ExpiredIdentity.class);
        }

        private static MemoryModuleConfig configWithValidity(long identityValiditySeconds) {
            return new MemoryModuleConfig(
                    MemoryModuleConfig.ConfigState.ACTIVE, true, true, 500, 10, 0.2, 1.5,
                    0.92, 120, 300, identityValiditySeconds, 500, true,
                    "instruction", "opening", "");
        }
    }

}
