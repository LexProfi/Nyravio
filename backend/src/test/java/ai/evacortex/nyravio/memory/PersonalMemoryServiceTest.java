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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class PersonalMemoryServiceTest {

    private static final String TENANT = "t1";
    private static final String USER = "u1";

    private UserFactRepository repository;
    private AuditService auditService;
    private PersonalMemoryService service;

    @BeforeEach
    void setUp() {
        repository = mock(UserFactRepository.class);
        auditService = mock(AuditService.class);
        service = new PersonalMemoryService(repository, auditService);
    }

    @Test
    void storeFactCreatesAndPersists() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        UserFact result = service.storeFact(
                TENANT, USER, "Likes Python", "preference",
                "conv1", "proj1", 0.9);

        assertThat(result).isNotNull();
        assertThat(result.getContent()).isEqualTo("Likes Python");
        assertThat(result.getCategory()).isEqualTo("preference");
        assertThat(result.getTenantId()).isEqualTo(TENANT);
        assertThat(result.getUserId()).isEqualTo(USER);
        verify(repository).save(result);
    }

    @Test
    void storeFactAuditsFactStored() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        service.storeFact(TENANT, USER, "fact", "general", null, null, null);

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
        assertThat(service.storeFact(TENANT, USER, "", "general", null, null, null))
                .isNull();
        assertThat(service.storeFact(TENANT, USER, "  ", "general", null, null, null))
                .isNull();
        assertThat(service.storeFact(TENANT, USER, null, "general", null, null, null))
                .isNull();

        verify(repository, never()).save(any());
    }

    @Test
    void storeFactReturnsNullAtCapacity() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn((long) PersonalMemoryService.MAX_FACTS_PER_USER);

        UserFact result = service.storeFact(
                TENANT, USER, "fact", "general", null, null, null);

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
                TENANT, USER, "fact", "UNKNOWN_CAT", null, null, null);

        assertThat(result.getCategory()).isEqualTo("general");
    }

    @Test
    void storeFactNormalizesNullCategory() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        UserFact result = service.storeFact(
                TENANT, USER, "fact", null, null, null, null);

        assertThat(result.getCategory()).isEqualTo("uncategorized");
    }

    @Test
    void storeFactNormalizesBlankCategory() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        UserFact result = service.storeFact(
                TENANT, USER, "fact", "  ", null, null, null);

        assertThat(result.getCategory()).isEqualTo("uncategorized");
    }

    @Test
    void storeFactAcceptsCaseInsensitiveCategory() {
        when(repository.countByTenantIdAndUserIdAndForgottenFalse(TENANT, USER))
                .thenReturn(0L);
        when(repository.save(any(UserFact.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        UserFact result = service.storeFact(
                TENANT, USER, "fact", "PREFERENCE", null, null, null);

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

        when(repository.findAllByTenantIdAndUserIdAndForgottenFalseOrderByCreatedAtDesc(
                TENANT, USER))
                .thenReturn(List.of(match, noMatch));

        int count = service.forgetByDescription(TENANT, USER, "Python");

        assertThat(count).isEqualTo(1);
        assertThat(match.isForgotten()).isTrue();
        assertThat(match.getForgottenAt()).isNotNull();
        assertThat(noMatch.isForgotten()).isFalse();
        verify(repository).saveAll(List.of(match));
    }

    @Test
    void forgetByDescriptionAuditsEachForgotten() {
        UserFact a = new UserFact(TENANT, USER, "Java dev", "profession", null, null, null);
        UserFact b = new UserFact(TENANT, USER, "Java lover", "preference", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndForgottenFalseOrderByCreatedAtDesc(
                TENANT, USER))
                .thenReturn(List.of(a, b));

        service.forgetByDescription(TENANT, USER, "Java");

        verify(auditService, times(2)).record(
                argThat(entry -> entry.getAction() == AuditAction.FACT_FORGOTTEN));
    }

    @Test
    void forgetByDescriptionReturnsZeroOnNoMatches() {
        UserFact fact = new UserFact(
                TENANT, USER, "Likes Rust", "preference", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndForgottenFalseOrderByCreatedAtDesc(
                TENANT, USER))
                .thenReturn(List.of(fact));

        int count = service.forgetByDescription(TENANT, USER, "Python");

        assertThat(count).isZero();
        assertThat(fact.isForgotten()).isFalse();
    }

    @Test
    void forgetByDescriptionReturnsZeroOnBlankDescription() {
        assertThat(service.forgetByDescription(TENANT, USER, "")).isZero();
        assertThat(service.forgetByDescription(TENANT, USER, null)).isZero();
    }

    @Test
    void forgetByDescriptionIsCaseInsensitive() {
        UserFact fact = new UserFact(
                TENANT, USER, "Likes PYTHON", "preference", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndForgottenFalseOrderByCreatedAtDesc(
                TENANT, USER))
                .thenReturn(List.of(fact));

        int count = service.forgetByDescription(TENANT, USER, "python");

        assertThat(count).isEqualTo(1);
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

        when(repository.findAllByTenantIdAndUserIdAndForgottenFalseOrderByCreatedAtDesc(
                TENANT, USER))
                .thenReturn(List.of(b, a));

        List<UserFact> result = service.retrieveForContext(TENANT, USER, null, 10);

        assertThat(result).containsExactly(b, a);
    }

    @Test
    void retrieveForContextRespectsTopK() {
        UserFact a = new UserFact(TENANT, USER, "fact a", "general", null, null, null);
        UserFact b = new UserFact(TENANT, USER, "fact b", "general", null, null, null);
        UserFact c = new UserFact(TENANT, USER, "fact c", "general", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndForgottenFalseOrderByCreatedAtDesc(
                TENANT, USER))
                .thenReturn(List.of(c, b, a));

        List<UserFact> result = service.retrieveForContext(TENANT, USER, null, 2);

        assertThat(result).hasSize(2);
        assertThat(result).containsExactly(c, b);
    }

    @Test
    void retrieveForContextRanksByKeywordOverlap() {
        UserFact low = new UserFact(TENANT, USER, "Likes cats", "preference", null, null, null);
        UserFact high = new UserFact(
                TENANT, USER, "Java and Python developer", "profession", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndForgottenFalseOrderByCreatedAtDesc(
                TENANT, USER))
                .thenReturn(List.of(low, high));

        List<UserFact> result = service.retrieveForContext(
                TENANT, USER, "Java Python", 10);

        assertThat(result.get(0)).isSameAs(high);
    }

    @Test
    void retrieveForContextReturnsEmptyForNoFacts() {
        when(repository.findAllByTenantIdAndUserIdAndForgottenFalseOrderByCreatedAtDesc(
                TENANT, USER))
                .thenReturn(List.of());

        List<UserFact> result = service.retrieveForContext(TENANT, USER, "query", 10);

        assertThat(result).isEmpty();
    }

    @Test
    void retrieveForContextWithBlankQueryUsesRecency() {
        UserFact a = new UserFact(TENANT, USER, "fact a", "general", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndForgottenFalseOrderByCreatedAtDesc(
                TENANT, USER))
                .thenReturn(List.of(a));

        List<UserFact> result = service.retrieveForContext(TENANT, USER, "  ", 10);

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
            assertThat(service.normalizeCategory(cat)).isEqualTo(cat);
        }
    }

    @Test
    void normalizeCategoryHandlesCaseAndWhitespace() {
        assertThat(service.normalizeCategory("  IDENTITY  ")).isEqualTo("identity");
        assertThat(service.normalizeCategory("Preference")).isEqualTo("preference");
    }

    @Test
    void normalizeCategoryFallsBackToGeneral() {
        assertThat(service.normalizeCategory("nonexistent")).isEqualTo("general");
    }

    @Test
    void normalizeCategoryHandlesNullAndBlank() {
        assertThat(service.normalizeCategory(null)).isEqualTo("uncategorized");
        assertThat(service.normalizeCategory("")).isEqualTo("uncategorized");
        assertThat(service.normalizeCategory("   ")).isEqualTo("uncategorized");
    }

    @Test
    void storeFactReturnsNullWhenContentTooLong() {
        String longContent = "x".repeat(PersonalMemoryService.MAX_CONTENT_LENGTH + 1);

        assertThat(service.storeFact(TENANT, USER, longContent, "general", null, null, null))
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
                TENANT, USER, maxContent, "general", null, null, null);

        assertThat(result).isNotNull();
    }

    @Test
    void forgetByDescriptionRequiresAllKeywords() {
        UserFact partial = new UserFact(
                TENANT, USER, "Likes Python", "preference", null, null, null);
        UserFact full = new UserFact(
                TENANT, USER, "Likes Python programming language", "preference",
                null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndForgottenFalseOrderByCreatedAtDesc(
                TENANT, USER))
                .thenReturn(List.of(partial, full));

        int count = service.forgetByDescription(TENANT, USER, "Python programming");

        assertThat(count).isEqualTo(1);
        assertThat(partial.isForgotten()).isFalse();
        assertThat(full.isForgotten()).isTrue();
    }

    @Test
    void retrieveForContextFiltersZeroScoreFacts() {
        UserFact irrelevant = new UserFact(
                TENANT, USER, "Lives in Berlin", "location", null, null, null);
        UserFact relevant = new UserFact(
                TENANT, USER, "Likes Java", "preference", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndForgottenFalseOrderByCreatedAtDesc(
                TENANT, USER))
                .thenReturn(List.of(irrelevant, relevant));

        List<UserFact> result = service.retrieveForContext(
                TENANT, USER, "Java", 10);

        assertThat(result).containsExactly(relevant);
        assertThat(result).doesNotContain(irrelevant);
    }

    @Test
    void retrieveForContextReturnsEmptyWhenNoKeywordsMatch() {
        UserFact fact = new UserFact(
                TENANT, USER, "Lives in Berlin", "location", null, null, null);

        when(repository.findAllByTenantIdAndUserIdAndForgottenFalseOrderByCreatedAtDesc(
                TENANT, USER))
                .thenReturn(List.of(fact));

        List<UserFact> result = service.retrieveForContext(
                TENANT, USER, "unrelated query", 10);

        assertThat(result).isEmpty();
    }
}
