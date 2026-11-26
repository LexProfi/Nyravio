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
package ai.evacortex.nyravio.prompt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.common.AdvisoryLockService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.project.ProjectMemberRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
class PromptLibraryServiceTest {

    private static final String TENANT = "t1";
    private static final String USER = "u1";
    private static final String PROJECT = "proj-a";

    @Mock private PromptTemplateRepository repository;
    @Mock private ProjectMemberRepository memberRepository;
    @Mock private AuditService auditService;
    @Mock private AdvisoryLockService advisoryLockService;

    private ObjectMapper realMapper;
    private PromptLibraryService service;

    @BeforeEach
    void setUp() {
        realMapper = JsonMapper.builder().build();
        service = new PromptLibraryService(repository, memberRepository, auditService, advisoryLockService, realMapper);
    }

    private PromptTemplate tenantPrompt(String id) {
        PromptTemplate p = new PromptTemplate(TENANT, USER, "Tenant Prompt",
                "system", null, null, PromptVisibility.TENANT, null);
        setId(p, id);
        return p;
    }

    private PromptTemplate privatePrompt(String ownerId) {
        return new PromptTemplate(TENANT, ownerId, "Private Prompt",
                null, "user body", "cat", PromptVisibility.PRIVATE, null);
    }

    private static void setId(PromptTemplate p, String id) {
        try {
            var field = PromptTemplate.class.getDeclaredField("id");
            field.setAccessible(true);
            field.set(p, id);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Nested
    class Create {

        @Test
        void createPromptSucceedsWithUserComponentOnly() {
            when(repository.countByTenantIdAndOwnerIdAndVisibility(TENANT, USER, PromptVisibility.PRIVATE))
                    .thenReturn(0L);

            CreatePromptRequest req = new CreatePromptRequest(
                    "Title", null, null, "Hello {{name}}", null, null, null, null);

            PromptTemplate result = service.createPrompt(TENANT, USER, req);

            assertThat(result).isNotNull();
            assertThat(result.getTitle()).isEqualTo("Title");
            assertThat(result.getUserComponent()).isEqualTo("Hello {{name}}");
            assertThat(result.getSystemComponent()).isNull();
            assertThat(result.getVisibility()).isEqualTo(PromptVisibility.PRIVATE);
            verify(repository).save(any(PromptTemplate.class));
            verify(auditService).record(any(AuditEntry.class));
        }

        @Test
        void createPromptSucceedsWithSystemComponentOnly() {
            when(repository.countByTenantIdAndOwnerIdAndVisibility(TENANT, USER, PromptVisibility.PRIVATE))
                    .thenReturn(0L);

            CreatePromptRequest req = new CreatePromptRequest(
                    "Title", null, "You are a bot", null, null, null, null, null);

            PromptTemplate result = service.createPrompt(TENANT, USER, req);

            assertThat(result).isNotNull();
            assertThat(result.getSystemComponent()).isEqualTo("You are a bot");
            assertThat(result.getUserComponent()).isNull();
            verify(repository).save(any(PromptTemplate.class));
        }

        @Test
        void createPromptSucceedsWithBothComponents() {
            when(repository.countByTenantIdAndOwnerIdAndVisibility(TENANT, USER, PromptVisibility.PRIVATE))
                    .thenReturn(0L);

            CreatePromptRequest req = new CreatePromptRequest(
                    "Both", "desc", "system part", "user part", "coding", null, null, null);

            PromptTemplate result = service.createPrompt(TENANT, USER, req);

            assertThat(result.getSystemComponent()).isEqualTo("system part");
            assertThat(result.getUserComponent()).isEqualTo("user part");
            assertThat(result.getCategory()).isEqualTo("coding");
            assertThat(result.getDescription()).isEqualTo("desc");
        }

        @Test
        void createPromptRejectsBothBlank() {
            CreatePromptRequest req = new CreatePromptRequest(
                    "Title", null, "", "  ", null, null, null, null);

            assertThatThrownBy(() -> service.createPrompt(TENANT, USER, req))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("systemComponent or userComponent");
        }

        @Test
        void createPromptRejectsTooLargeBody() {
            String large = "x".repeat(50_001);
            CreatePromptRequest req = new CreatePromptRequest(
                    "Title", null, large, null, null, null, null, null);

            assertThatThrownBy(() -> service.createPrompt(TENANT, USER, req))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("50000");
        }

        @Test
        void createPromptExtractsVariables() {
            when(repository.countByTenantIdAndOwnerIdAndVisibility(TENANT, USER, PromptVisibility.PRIVATE))
                    .thenReturn(0L);

            CreatePromptRequest req = new CreatePromptRequest(
                    "Title", null, null, "Hello {{name}}, your role is {{role}}", null, null, null, null);

            PromptTemplate result = service.createPrompt(TENANT, USER, req);

            assertThat(result.getVariables()).contains("name").contains("role");
        }

        @Test
        void createPromptEnforcesPrivateLimit() {
            when(repository.countByTenantIdAndOwnerIdAndVisibility(TENANT, USER, PromptVisibility.PRIVATE))
                    .thenReturn(500L);

            CreatePromptRequest req = new CreatePromptRequest(
                    "Title", null, "system", null, null, null, null, null);

            assertThatThrownBy(() -> service.createPrompt(TENANT, USER, req))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("500");
        }

        @Test
        void createPromptRequiresProjectIdForProjectVisibility() {
            CreatePromptRequest req = new CreatePromptRequest(
                    "Title", null, "system", null, null, "PROJECT", null, null);

            assertThatThrownBy(() -> service.createPrompt(TENANT, USER, req))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("projectId");
        }

        @Test
        void createPromptDefaultsToPrivateVisibility() {
            when(repository.countByTenantIdAndOwnerIdAndVisibility(TENANT, USER, PromptVisibility.PRIVATE))
                    .thenReturn(0L);

            CreatePromptRequest req = new CreatePromptRequest(
                    "Title", null, "system", null, null, null, null, null);

            PromptTemplate result = service.createPrompt(TENANT, USER, req);

            assertThat(result.getVisibility()).isEqualTo(PromptVisibility.PRIVATE);
        }
    }

    @Nested
    class Update {

        @Test
        void updatePromptSucceeds() {
            PromptTemplate existing = privatePrompt(USER);
            setId(existing, "p-1");
            when(repository.findByIdAndTenantId("p-1", TENANT)).thenReturn(Optional.of(existing));

            UpdatePromptRequest req = new UpdatePromptRequest(
                    "Updated Title", "new desc", "new system", null, "newcat", "PRIVATE", null, null);

            PromptTemplate result = service.updatePrompt(TENANT, USER, "p-1", req);

            assertThat(result).isNotNull();
            assertThat(result.getTitle()).isEqualTo("Updated Title");
            assertThat(result.getDescription()).isEqualTo("new desc");
            assertThat(result.getSystemComponent()).isEqualTo("new system");
            assertThat(result.getCategory()).isEqualTo("newcat");
            verify(repository).save(existing);
            verify(auditService).record(any(AuditEntry.class));
        }

        @Test
        void updatePromptReturnsNullForNotFound() {
            when(repository.findByIdAndTenantId("missing", TENANT)).thenReturn(Optional.empty());

            UpdatePromptRequest req = new UpdatePromptRequest(
                    "Title", null, "sys", null, null, null, null, null);

            PromptTemplate result = service.updatePrompt(TENANT, USER, "missing", req);

            assertThat(result).isNull();
            verify(repository, never()).save(any());
        }

        @Test
        void updatePromptReturnsNullForNonOwner() {
            PromptTemplate existing = privatePrompt("other-user");
            setId(existing, "p-2");
            when(repository.findByIdAndTenantId("p-2", TENANT)).thenReturn(Optional.of(existing));

            UpdatePromptRequest req = new UpdatePromptRequest(
                    "Title", null, "sys", null, null, null, null, null);

            PromptTemplate result = service.updatePrompt(TENANT, USER, "p-2", req);

            assertThat(result).isNull();
            verify(repository, never()).save(any());
        }

        @Test
        void updatePromptRejectsTenantEscalation() {
            PromptTemplate existing = privatePrompt(USER);
            setId(existing, "p-3");
            when(repository.findByIdAndTenantId("p-3", TENANT)).thenReturn(Optional.of(existing));

            UpdatePromptRequest req = new UpdatePromptRequest(
                    "Title", null, "sys", null, null, "TENANT", null, null);

            assertThatThrownBy(() -> service.updatePrompt(TENANT, USER, "p-3", req))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("TENANT");
        }
    }

    @Nested
    class Delete {

        @Test
        void deletePromptSucceedsForOwner() {
            PromptTemplate existing = privatePrompt(USER);
            setId(existing, "p-del");
            when(repository.findByIdAndTenantId("p-del", TENANT)).thenReturn(Optional.of(existing));

            boolean result = service.deletePrompt(TENANT, USER, "p-del");

            assertThat(result).isTrue();
            verify(repository).delete(existing);
            verify(auditService).record(any(AuditEntry.class));
        }

        @Test
        void deletePromptReturnsFalseForNonOwner() {
            PromptTemplate existing = privatePrompt("other-user");
            setId(existing, "p-del2");
            when(repository.findByIdAndTenantId("p-del2", TENANT)).thenReturn(Optional.of(existing));

            boolean result = service.deletePrompt(TENANT, USER, "p-del2");

            assertThat(result).isFalse();
            verify(repository, never()).delete(any());
        }

        @Test
        void deletePromptReturnsFalseForNotFound() {
            when(repository.findByIdAndTenantId("nope", TENANT)).thenReturn(Optional.empty());

            boolean result = service.deletePrompt(TENANT, USER, "nope");

            assertThat(result).isFalse();
            verify(repository, never()).delete(any());
        }
    }

    @Nested
    class Duplicate {

        @Test
        void duplicatePromptCreatesPrivateCopy() {
            PromptTemplate source = tenantPrompt("src-1");
            source.setDescription("original desc");
            source.setVariables("[{\"name\":\"x\"}]");
            when(repository.findByIdAndTenantId("src-1", TENANT)).thenReturn(Optional.of(source));
            when(repository.countByTenantIdAndOwnerIdAndVisibility(TENANT, USER, PromptVisibility.PRIVATE))
                    .thenReturn(0L);

            PromptTemplate result = service.duplicatePrompt(TENANT, USER, "src-1");

            assertThat(result).isNotNull();
            assertThat(result.getVisibility()).isEqualTo(PromptVisibility.PRIVATE);
            assertThat(result.getOwnerId()).isEqualTo(USER);
            assertThat(result.getTitle()).isEqualTo(source.getTitle());
            assertThat(result.getDescription()).isEqualTo("original desc");
            assertThat(result.getVariables()).isEqualTo("[{\"name\":\"x\"}]");
            assertThat(result.getId()).isNotEqualTo(source.getId());
            verify(repository).save(any(PromptTemplate.class));
            verify(auditService).record(any(AuditEntry.class));
        }

        @Test
        void duplicatePromptReturnsNullForNotFound() {
            when(repository.findByIdAndTenantId("missing", TENANT)).thenReturn(Optional.empty());

            PromptTemplate result = service.duplicatePrompt(TENANT, USER, "missing");

            assertThat(result).isNull();
            verify(repository, never()).save(any());
        }

        @Test
        void duplicatePromptReturnsNullWhenUserCannotView() {
            PromptTemplate source = privatePrompt("other-user");
            setId(source, "priv-1");
            when(repository.findByIdAndTenantId("priv-1", TENANT)).thenReturn(Optional.of(source));

            PromptTemplate result = service.duplicatePrompt(TENANT, USER, "priv-1");

            assertThat(result).isNull();
            verify(repository, never()).save(any());
        }
    }

    @Nested
    class GetAndList {

        @Test
        void getPromptReturnsForOwner() {
            PromptTemplate prompt = privatePrompt(USER);
            setId(prompt, "p-get");
            when(repository.findByIdAndTenantId("p-get", TENANT)).thenReturn(Optional.of(prompt));

            PromptTemplate result = service.getPrompt(TENANT, USER, "p-get");

            assertThat(result).isSameAs(prompt);
        }

        @Test
        void getPromptReturnsNullForNonOwner() {
            PromptTemplate prompt = privatePrompt("other-user");
            setId(prompt, "p-get2");
            when(repository.findByIdAndTenantId("p-get2", TENANT)).thenReturn(Optional.of(prompt));

            PromptTemplate result = service.getPrompt(TENANT, USER, "p-get2");

            assertThat(result).isNull();
        }

        @Test
        void getPromptReturnsTenantPromptForAnyUser() {
            PromptTemplate prompt = tenantPrompt("t-1");
            when(repository.findByIdAndTenantId("t-1", TENANT)).thenReturn(Optional.of(prompt));

            PromptTemplate result = service.getPrompt(TENANT, "random-user", "t-1");

            assertThat(result).isSameAs(prompt);
        }

        @Test
        void listAccessiblePromptsCallsRepository() {
            Pageable pageable = PageRequest.of(0, 20);
            List<String> projectIds = List.of("proj-x");
            when(memberRepository.findProjectIdsByUserIdAndTenantId(USER, TENANT)).thenReturn(projectIds);
            Page<PromptTemplate> page = new PageImpl<>(List.of());
            when(repository.findAllAccessible(TENANT, USER, projectIds, pageable)).thenReturn(page);

            Page<PromptTemplate> result = service.listAccessiblePrompts(TENANT, USER, null, null, pageable);

            assertThat(result).isSameAs(page);
            verify(repository).findAllAccessible(TENANT, USER, projectIds, pageable);
        }
    }

    @Nested
    class Categories {

        @Test
        void listCategoriesReturnsDistinctCategories() {
            List<String> projectIds = List.of("p1");
            when(memberRepository.findProjectIdsByUserIdAndTenantId(USER, TENANT)).thenReturn(projectIds);
            when(repository.findDistinctCategories(TENANT, USER, projectIds))
                    .thenReturn(List.of("coding", "writing"));

            List<String> result = service.listCategories(TENANT, USER);

            assertThat(result).containsExactly("coding", "writing");
        }
    }

    @Nested
    class Featured {

        @Test
        void setFeaturedSucceedsForTenantPrompt() {
            PromptTemplate prompt = tenantPrompt("ft-1");
            when(repository.findByIdAndTenantId("ft-1", TENANT)).thenReturn(Optional.of(prompt));
            when(repository.countByTenantIdAndFeaturedTrue(TENANT)).thenReturn(3L);

            boolean result = service.setFeatured(TENANT, USER, Role.ADMIN, "ft-1", true);

            assertThat(result).isTrue();
            assertThat(prompt.isFeatured()).isTrue();
            assertThat(prompt.getFeaturedPosition()).isEqualTo(3);
            verify(repository).save(prompt);
            verify(auditService).record(any(AuditEntry.class));
        }

        @Test
        void setFeaturedFailsForNonTenantPrompt() {
            PromptTemplate prompt = privatePrompt(USER);
            setId(prompt, "ft-2");
            when(repository.findByIdAndTenantId("ft-2", TENANT)).thenReturn(Optional.of(prompt));

            boolean result = service.setFeatured(TENANT, USER, Role.ADMIN, "ft-2", true);

            assertThat(result).isFalse();
            verify(repository, never()).save(any());
        }

        @Test
        void setFeaturedEnforcesLimit() {
            PromptTemplate prompt = tenantPrompt("ft-3");
            when(repository.findByIdAndTenantId("ft-3", TENANT)).thenReturn(Optional.of(prompt));
            when(repository.countByTenantIdAndFeaturedTrue(TENANT)).thenReturn(10L);

            assertThatThrownBy(() -> service.setFeatured(TENANT, USER, Role.ADMIN, "ft-3", true))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("10");
        }

        @Test
        void unfeaturedSucceeds() {
            PromptTemplate prompt = tenantPrompt("ft-4");
            prompt.setFeatured(true);
            prompt.setFeaturedPosition(2);
            when(repository.findByIdAndTenantId("ft-4", TENANT)).thenReturn(Optional.of(prompt));

            boolean result = service.setFeatured(TENANT, USER, Role.ADMIN, "ft-4", false);

            assertThat(result).isTrue();
            assertThat(prompt.isFeatured()).isFalse();
            assertThat(prompt.getFeaturedPosition()).isNull();
            verify(repository).save(prompt);
        }

        @Test
        void setFeaturedRejectsNonAdminUser() {
            assertThatThrownBy(() -> service.setFeatured(TENANT, USER, Role.USER, "ft-5", true))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("administrators");
        }
    }

    @Nested
    class VariableExtraction {

        @Test
        void extractVariableNamesFindsTokensInBothComponents() {
            List<String> names = service.extractVariableNames("Hello {{name}}", "Role: {{role}}");

            assertThat(names).containsExactly("name", "role");
        }

        @Test
        void extractVariableNamesDeduplicates() {
            List<String> names = service.extractVariableNames(
                    "{{name}} and {{name}}", "{{NAME}} and {{other}}");

            assertThat(names).containsExactly("name", "other");
        }

        @Test
        void resolveVariablesMergesProvidedAnnotations() {
            List<PromptVariableDefinition> provided = List.of(
                    new PromptVariableDefinition("name", "Full Name", "Enter your name", "Alice"));

            List<PromptVariableDefinition> resolved = service.resolveVariables(
                    "{{name}} {{age}}", null, provided);

            assertThat(resolved).hasSize(2);

            PromptVariableDefinition nameVar = resolved.stream()
                    .filter(v -> v.name().equals("name")).findFirst().orElseThrow();
            assertThat(nameVar.label()).isEqualTo("Full Name");
            assertThat(nameVar.description()).isEqualTo("Enter your name");
            assertThat(nameVar.defaultValue()).isEqualTo("Alice");

            PromptVariableDefinition ageVar = resolved.stream()
                    .filter(v -> v.name().equals("age")).findFirst().orElseThrow();
            assertThat(ageVar.label()).isNull();
            assertThat(ageVar.defaultValue()).isNull();
        }

        @Test
        void resolveVariablesRejectsOverLimit() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 21; i++) {
                sb.append("{{var").append(i).append("}} ");
            }

            assertThatThrownBy(() -> service.resolveVariables(sb.toString(), null, null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("20");
        }
    }
}
