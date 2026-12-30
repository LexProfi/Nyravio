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
package ai.evacortex.nyravio.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@ExtendWith(MockitoExtension.class)
class ProjectServiceTest {

    @Mock private ProjectRepository projectRepository;
    @Mock private ProjectMemberRepository memberRepository;
    @Mock private UserRepository userRepository;
    @Mock private ProjectReferenceCleanup references;
    @Mock private AuditService auditService;

    private ProjectService service;

    private static final String TENANT = "t1";
    private static final String OWNER = "owner-1";
    private static final String MEMBER = "member-1";
    private static final String OUTSIDER = "outsider-1";

    @BeforeEach
    void setUp() {
        service = new ProjectService(projectRepository, memberRepository,
                userRepository, references, auditService);
    }

    private Project makeProject(String name) {
        return new Project(TENANT, OWNER, name, null);
    }

    private User makeUser(String id, String tenantId) {
        User user = new User(tenantId, id + "@test.com", "Test", "hash", Role.USER);
        try {
            var field = User.class.getDeclaredField("id");
            field.setAccessible(true);
            field.set(user, id);
            var tenantField = User.class.getDeclaredField("tenantId");
            tenantField.setAccessible(true);
            tenantField.set(user, tenantId);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return user;
    }

    @Nested
    class CreateProject {

        @Test
        void createsProjectWithCorrectFields() {
            when(projectRepository.save(any(Project.class))).thenAnswer(inv -> inv.getArgument(0));

            Project result = service.createProject(TENANT, OWNER, "Alpha", "Desc", null);

            assertThat(result.getTenantId()).isEqualTo(TENANT);
            assertThat(result.getOwnerId()).isEqualTo(OWNER);
            assertThat(result.getName()).isEqualTo("Alpha");
            assertThat(result.getDescription()).isEqualTo("Desc");
            assertThat(result.isArchived()).isFalse();
            assertThat(result.getId()).isNotBlank();
        }

        @Test
        void recordsAuditEvent() {
            when(projectRepository.save(any(Project.class))).thenAnswer(inv -> inv.getArgument(0));

            Project created = service.createProject(TENANT, OWNER, "Audit", null, null);

            ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
            verify(auditService).record(captor.capture());
            AuditEntry entry = captor.getValue();
            assertThat(entry.getTenantId()).isEqualTo(TENANT);
            assertThat(entry.getActorId()).isEqualTo(OWNER);
            assertThat(entry.getResourceId()).isEqualTo(created.getId());
            assertThat(entry.getAction()).isEqualTo(AuditAction.CREATED);
            assertThat(entry.getResourceType()).isEqualTo(AuditResourceType.PROJECT);
            assertThat(entry.getDetails()).contains("Audit");
        }

        @Test
        void systemPromptSetWhenProvided() {
            when(projectRepository.save(any(Project.class))).thenAnswer(inv -> inv.getArgument(0));

            Project result = service.createProject(TENANT, OWNER, "SP", null, "Be concise.");

            assertThat(result.getSystemPrompt()).isEqualTo("Be concise.");
        }

        @Test
        void blankSystemPromptNormalizedToNull() {
            when(projectRepository.save(any(Project.class))).thenAnswer(inv -> inv.getArgument(0));

            Project result = service.createProject(TENANT, OWNER, "SP", null, "   ");

            assertThat(result.getSystemPrompt()).isNull();
        }

        @Test
        void nullSystemPromptRemainsNull() {
            when(projectRepository.save(any(Project.class))).thenAnswer(inv -> inv.getArgument(0));

            Project result = service.createProject(TENANT, OWNER, "SP", null, null);

            assertThat(result.getSystemPrompt()).isNull();
        }
    }

    @Nested
    class GetProject {

        @Test
        void ownerCanAccess() {
            Project project = makeProject("P1");
            when(projectRepository.findByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));

            Project result = service.getProject(project.getId(), TENANT, OWNER, Role.USER);

            assertThat(result.getName()).isEqualTo("P1");
        }

        @Test
        void memberCanAccess() {
            Project project = makeProject("P1");
            when(projectRepository.findByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            when(memberRepository.existsByProjectIdAndUserId(project.getId(), MEMBER))
                    .thenReturn(true);

            Project result = service.getProject(project.getId(), TENANT, MEMBER, Role.USER);

            assertThat(result.getName()).isEqualTo("P1");
        }

        @Test
        void adminCanAccess() {
            Project project = makeProject("P1");
            when(projectRepository.findByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));

            Project result = service.getProject(project.getId(), TENANT, OUTSIDER, Role.ADMIN);

            assertThat(result.getName()).isEqualTo("P1");
        }

        @Test
        void systemAdminCanAccess() {
            Project project = makeProject("P1");
            when(projectRepository.findByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));

            Project result = service.getProject(project.getId(), TENANT, OUTSIDER, Role.SYSTEM_ADMIN);

            assertThat(result.getName()).isEqualTo("P1");
        }

        @Test
        void nonMemberThrows404() {
            Project project = makeProject("P1");
            when(projectRepository.findByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            when(memberRepository.existsByProjectIdAndUserId(project.getId(), OUTSIDER))
                    .thenReturn(false);

            assertThatThrownBy(() ->
                    service.getProject(project.getId(), TENANT, OUTSIDER, Role.USER))
                    .isInstanceOf(ProjectNotFoundException.class);
        }

        @Test
        void nonExistentProjectThrows404() {
            when(projectRepository.findByIdAndTenantId("no-id", TENANT))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() ->
                    service.getProject("no-id", TENANT, OWNER, Role.USER))
                    .isInstanceOf(ProjectNotFoundException.class);
        }

        @Test
        void differentTenantThrows404() {
            when(projectRepository.findByIdAndTenantId("some-id", "other-tenant"))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() ->
                    service.getProject("some-id", "other-tenant", OWNER, Role.USER))
                    .isInstanceOf(ProjectNotFoundException.class);
        }
    }

    @Nested
    class UpdateProject {

        @Test
        void ownerCanUpdate() {
            Project project = makeProject("Old");
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            when(projectRepository.save(any(Project.class))).thenAnswer(inv -> inv.getArgument(0));

            Project result = service.updateProject(project.getId(), TENANT, OWNER,
                    "New", "Desc", null, null);

            assertThat(result.getName()).isEqualTo("New");
            assertThat(result.getDescription()).isEqualTo("Desc");
        }

        @Test
        void nonOwnerCannotUpdate() {
            Project project = makeProject("P1");
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));

            assertThatThrownBy(() ->
                    service.updateProject(project.getId(), TENANT, MEMBER, "Hack", null, null, null))
                    .isInstanceOf(ProjectNotFoundException.class);
        }

        @Test
        void adminCannotUpdate() {
            Project project = makeProject("P1");
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));

            assertThatThrownBy(() ->
                    service.updateProject(project.getId(), TENANT, "admin-1", "Hack", null, null, null))
                    .isInstanceOf(ProjectNotFoundException.class);
        }

        @Test
        void nullFieldsPreserveExisting() {
            Project project = makeProject("Keep");
            project.setDescription("Original");
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            when(projectRepository.save(any(Project.class))).thenAnswer(inv -> inv.getArgument(0));

            Project result = service.updateProject(project.getId(), TENANT, OWNER,
                    null, null, null, null);

            assertThat(result.getName()).isEqualTo("Keep");
            assertThat(result.getDescription()).isEqualTo("Original");
        }

        @Test
        void blankNamePreservesExisting() {
            Project project = makeProject("Keep");
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            when(projectRepository.save(any(Project.class))).thenAnswer(inv -> inv.getArgument(0));

            Project result = service.updateProject(project.getId(), TENANT, OWNER,
                    "  ", null, null, null);

            assertThat(result.getName()).isEqualTo("Keep");
        }

        @Test
        void recordsAuditEvent() {
            Project project = makeProject("P1");
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            when(projectRepository.save(any(Project.class))).thenAnswer(inv -> inv.getArgument(0));

            service.updateProject(project.getId(), TENANT, OWNER, "New", null, null, null);

            ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
            verify(auditService).record(captor.capture());
            AuditEntry entry = captor.getValue();
            assertThat(entry.getAction()).isEqualTo(AuditAction.UPDATED);
            assertThat(entry.getResourceType()).isEqualTo(AuditResourceType.PROJECT);
            assertThat(entry.getActorId()).isEqualTo(OWNER);
            assertThat(entry.getResourceId()).isEqualTo(project.getId());
        }

        @Test
        void settingsFieldPreserved() {
            Project project = makeProject("Config");
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            when(projectRepository.save(any(Project.class))).thenAnswer(inv -> inv.getArgument(0));

            Project result = service.updateProject(project.getId(), TENANT, OWNER,
                    null, null, "{\"model\":\"gpt-4\"}", null);

            assertThat(result.getSettings()).isEqualTo("{\"model\":\"gpt-4\"}");
        }

        @Test
        void systemPromptSetWhenProvided() {
            Project project = makeProject("SP");
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            when(projectRepository.save(any(Project.class))).thenAnswer(inv -> inv.getArgument(0));

            Project result = service.updateProject(project.getId(), TENANT, OWNER,
                    null, null, null, "Focus on billing.");

            assertThat(result.getSystemPrompt()).isEqualTo("Focus on billing.");
        }

        @Test
        void blankSystemPromptNormalizedToNull() {
            Project project = makeProject("SP");
            project.setSystemPrompt("Old prompt");
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            when(projectRepository.save(any(Project.class))).thenAnswer(inv -> inv.getArgument(0));

            Project result = service.updateProject(project.getId(), TENANT, OWNER,
                    null, null, null, "   ");

            assertThat(result.getSystemPrompt()).isNull();
        }

        @Test
        void emptySystemPromptClearsExisting() {
            Project project = makeProject("SP");
            project.setSystemPrompt("Old prompt");
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            when(projectRepository.save(any(Project.class))).thenAnswer(inv -> inv.getArgument(0));

            Project result = service.updateProject(project.getId(), TENANT, OWNER,
                    null, null, null, "");

            assertThat(result.getSystemPrompt()).isNull();
        }

        @Test
        void nullSystemPromptPreservesExisting() {
            Project project = makeProject("SP");
            project.setSystemPrompt("Keep this");
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            when(projectRepository.save(any(Project.class))).thenAnswer(inv -> inv.getArgument(0));

            Project result = service.updateProject(project.getId(), TENANT, OWNER,
                    null, null, null, null);

            assertThat(result.getSystemPrompt()).isEqualTo("Keep this");
        }
    }

    @Nested
    class ArchiveProject {

        @Test
        void ownerCanArchive() {
            Project project = makeProject("P1");
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            when(projectRepository.save(any(Project.class))).thenAnswer(inv -> inv.getArgument(0));

            Project result = service.archiveProject(project.getId(), TENANT, OWNER);

            assertThat(result.isArchived()).isTrue();
        }

        @Test
        void alreadyArchivedIsNoOp() {
            Project project = makeProject("P1");
            project.setArchived(true);
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));

            Project result = service.archiveProject(project.getId(), TENANT, OWNER);

            assertThat(result.isArchived()).isTrue();
            verify(projectRepository, never()).save(any());
            verify(auditService, never()).record(any());
        }

        @Test
        void recordsAuditEvent() {
            Project project = makeProject("P1");
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            when(projectRepository.save(any(Project.class))).thenAnswer(inv -> inv.getArgument(0));

            service.archiveProject(project.getId(), TENANT, OWNER);

            ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
            verify(auditService).record(captor.capture());
            AuditEntry entry = captor.getValue();
            assertThat(entry.getAction()).isEqualTo(AuditAction.ARCHIVED);
            assertThat(entry.getResourceType()).isEqualTo(AuditResourceType.PROJECT);
            assertThat(entry.getActorId()).isEqualTo(OWNER);
            assertThat(entry.getResourceId()).isEqualTo(project.getId());
        }

        @Test
        void nonOwnerCannotArchive() {
            Project project = makeProject("P1");
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));

            assertThatThrownBy(() ->
                    service.archiveProject(project.getId(), TENANT, MEMBER))
                    .isInstanceOf(ProjectNotFoundException.class);
        }

        @Test
        void adminCannotArchive() {
            Project project = makeProject("P1");
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));

            assertThatThrownBy(() ->
                    service.archiveProject(project.getId(), TENANT, "admin-1"))
                    .isInstanceOf(ProjectNotFoundException.class);
        }
    }

    @Nested
    class DeleteProject {

        @Test
        void adminDeletesProjectAndMembersInOrder() {
            Project project = makeProject("P1");
            project.setArchived(true);
            project.setDeletionRequested(true);
            var admin = org.mockito.Mockito.mock(ai.evacortex.nyravio.identity.User.class);
            when(admin.getRole()).thenReturn(Role.ADMIN);
            when(admin.getTenantId()).thenReturn(TENANT);
            when(admin.isEnabled()).thenReturn(true);
            when(userRepository.findById("admin-1")).thenReturn(Optional.of(admin));
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));

            service.deleteProject(project.getId(), TENANT, "admin-1", Role.SYSTEM_ADMIN);

            InOrder order = inOrder(references, memberRepository, projectRepository);
            order.verify(references).release(project);
            order.verify(memberRepository).deleteAllByProjectId(project.getId());
            order.verify(projectRepository).delete(project);
        }

        @Test
        void recordsAuditEvent() {
            Project project = makeProject("P1");
            project.setArchived(true);
            project.setDeletionRequested(true);
            var admin = org.mockito.Mockito.mock(ai.evacortex.nyravio.identity.User.class);
            when(admin.getRole()).thenReturn(Role.ADMIN);
            when(admin.getTenantId()).thenReturn(TENANT);
            when(admin.isEnabled()).thenReturn(true);
            when(userRepository.findById("admin-1")).thenReturn(Optional.of(admin));
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));

            service.deleteProject(project.getId(), TENANT, "admin-1", Role.SYSTEM_ADMIN);

            ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
            verify(auditService).record(captor.capture());
            AuditEntry entry = captor.getValue();
            assertThat(entry.getAction()).isEqualTo(AuditAction.DELETED);
            assertThat(entry.getResourceType()).isEqualTo(AuditResourceType.PROJECT);
            assertThat(entry.getActorId()).isEqualTo("admin-1");
            assertThat(entry.getResourceId()).isEqualTo(project.getId());
            assertThat(entry.getDetails()).contains(project.getName());
        }

        @Test
        void nonAdminThrows404() {
            Project project = makeProject("P1");
            assertThatThrownBy(() ->
                    service.deleteProject(project.getId(), TENANT, OWNER, Role.USER))
                    .isInstanceOf(ProjectNotFoundException.class);
            verify(references, never()).release(any());
        }

        @Test
        void adminRoleCanDelete() {
            Project project = makeProject("P1");
            project.setArchived(true);
            project.setDeletionRequested(true);
            var admin = org.mockito.Mockito.mock(ai.evacortex.nyravio.identity.User.class);
            when(admin.getRole()).thenReturn(Role.ADMIN);
            when(admin.getTenantId()).thenReturn(TENANT);
            when(admin.isEnabled()).thenReturn(true);
            when(userRepository.findById("admin-1")).thenReturn(Optional.of(admin));
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));

            service.deleteProject(project.getId(), TENANT, "admin-1", Role.ADMIN);

            verify(projectRepository).delete(project);
        }
    }

    @Nested
    class AddMember {
        @BeforeEach
        void begin() {
            TransactionSynchronizationManager.initSynchronization();
        }

        @AfterEach
        void cleanup() {
            TransactionSynchronizationManager.clearSynchronization();
        }


        @Test
        void ownerCanAddMember() {
            Project project = makeProject("P1");
            when(projectRepository.findByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            when(userRepository.findById(MEMBER))
                    .thenReturn(Optional.of(makeUser(MEMBER, TENANT)));
            when(memberRepository.insertIfAbsent(any(ProjectMember.class))).thenReturn(1);

            ProjectMember result = service.addMember(project.getId(), TENANT, OWNER, MEMBER);

            assertThat(result.getUserId()).isEqualTo(MEMBER);
            assertThat(result.getRoleLabel()).isEqualTo("member");
        }

        @Test
        void nonOwnerCannotAddMember() {
            Project project = makeProject("P1");
            when(projectRepository.findByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));

            assertThatThrownBy(() ->
                    service.addMember(project.getId(), TENANT, MEMBER, OUTSIDER))
                    .isInstanceOf(ProjectNotFoundException.class);
        }

        @Test
        void cannotAddOwnerAsMember() {
            Project project = makeProject("P1");
            when(projectRepository.findByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));

            assertThatThrownBy(() ->
                    service.addMember(project.getId(), TENANT, OWNER, OWNER))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("implicit member");
        }

        @Test
        void cannotAddUserFromDifferentTenant() {
            Project project = makeProject("P1");
            when(projectRepository.findByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            when(userRepository.findById("cross-tenant-user"))
                    .thenReturn(Optional.of(makeUser("cross-tenant-user", "other-tenant")));

            assertThatThrownBy(() ->
                    service.addMember(project.getId(), TENANT, OWNER, "cross-tenant-user"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("User not found");
        }

        @Test
        void recordsAuditEvent() {
            Project project = makeProject("P1");
            when(projectRepository.findByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            when(userRepository.findById(MEMBER))
                    .thenReturn(Optional.of(makeUser(MEMBER, TENANT)));
            when(memberRepository.insertIfAbsent(any(ProjectMember.class))).thenReturn(1);

            service.addMember(project.getId(), TENANT, OWNER, MEMBER);

            verify(auditService, never()).record(any());
            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
            ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
            verify(auditService).record(captor.capture());
            AuditEntry entry = captor.getValue();
            assertThat(entry.getAction()).isEqualTo(AuditAction.ASSIGNED);
            assertThat(entry.getResourceType()).isEqualTo(AuditResourceType.PROJECT);
            assertThat(entry.getActorId()).isEqualTo(OWNER);
            assertThat(entry.getResourceId()).isEqualTo(project.getId());
            assertThat(entry.getDetails()).contains(MEMBER);
        }

        @Test
        void duplicateMemberIsIdempotent() {
            Project project = makeProject("P1");
            when(projectRepository.findByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            when(userRepository.findById(MEMBER))
                    .thenReturn(Optional.of(makeUser(MEMBER, TENANT)));
            when(memberRepository.insertIfAbsent(any(ProjectMember.class))).thenReturn(0);
            var existing = new ProjectMember(project.getId(), MEMBER);
            when(memberRepository.findByProjectIdAndUserId(project.getId(), MEMBER))
                    .thenReturn(Optional.of(existing));

            ProjectMember result = service.addMember(project.getId(), TENANT, OWNER, MEMBER);

            assertThat(result).isSameAs(existing);
            verify(memberRepository, never()).save(any());
        }

        @Test
        void duplicateMemberDoesNotRecordAudit() {
            Project project = makeProject("P1");
            when(projectRepository.findByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            when(userRepository.findById(MEMBER))
                    .thenReturn(Optional.of(makeUser(MEMBER, TENANT)));
            when(memberRepository.insertIfAbsent(any(ProjectMember.class))).thenReturn(0);
            var existing = new ProjectMember(project.getId(), MEMBER);
            when(memberRepository.findByProjectIdAndUserId(project.getId(), MEMBER))
                    .thenReturn(Optional.of(existing));

            service.addMember(project.getId(), TENANT, OWNER, MEMBER);

            assertThat(TransactionSynchronizationManager.getSynchronizations()).isEmpty();
            verify(auditService, never()).record(any());
        }
    }

    @Nested
    class RemoveMember {

        @Test
        void ownerCanRemoveMember() {
            Project project = makeProject("P1");
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            var member = new ProjectMember(project.getId(), MEMBER);
            when(memberRepository.findByProjectIdAndUserId(project.getId(), MEMBER))
                    .thenReturn(Optional.of(member));

            service.removeMember(project.getId(), TENANT, OWNER, MEMBER);

            verify(memberRepository).delete(member);
        }

        @Test
        void memberCanRemoveSelf() {
            Project project = makeProject("P1");
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            var member = new ProjectMember(project.getId(), MEMBER);
            when(memberRepository.findByProjectIdAndUserId(project.getId(), MEMBER))
                    .thenReturn(Optional.of(member));

            service.removeMember(project.getId(), TENANT, MEMBER, MEMBER);

            verify(memberRepository).delete(member);
        }

        @Test
        void cannotRemoveOwner() {
            Project project = makeProject("P1");
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));

            assertThatThrownBy(() ->
                    service.removeMember(project.getId(), TENANT, OWNER, OWNER))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("owner");
        }

        @Test
        void selfRemoveNonMemberThrows404() {
            Project project = makeProject("P1");
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            when(memberRepository.findByProjectIdAndUserId(project.getId(), OUTSIDER))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() ->
                    service.removeMember(project.getId(), TENANT, OUTSIDER, OUTSIDER))
                    .isInstanceOf(ProjectNotFoundException.class);
        }

        @Test
        void recordsAuditEvent() {
            Project project = makeProject("P1");
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            var member = new ProjectMember(project.getId(), MEMBER);
            when(memberRepository.findByProjectIdAndUserId(project.getId(), MEMBER))
                    .thenReturn(Optional.of(member));

            service.removeMember(project.getId(), TENANT, OWNER, MEMBER);

            ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
            verify(auditService).record(captor.capture());
            AuditEntry entry = captor.getValue();
            assertThat(entry.getAction()).isEqualTo(AuditAction.REVOKED);
            assertThat(entry.getResourceType()).isEqualTo(AuditResourceType.PROJECT);
            assertThat(entry.getActorId()).isEqualTo(OWNER);
            assertThat(entry.getResourceId()).isEqualTo(project.getId());
            assertThat(entry.getDetails()).contains(MEMBER);
        }

        @Test
        void ownerRemovingNonExistentMemberThrows404() {
            Project project = makeProject("P1");
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            when(memberRepository.findByProjectIdAndUserId(project.getId(), OUTSIDER))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() ->
                    service.removeMember(project.getId(), TENANT, OWNER, OUTSIDER))
                    .isInstanceOf(ProjectNotFoundException.class);
        }

        @Test
        void nonOwnerNonSelfCannotRemove() {
            Project project = makeProject("P1");
            when(projectRepository.findForUpdateByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));

            assertThatThrownBy(() ->
                    service.removeMember(project.getId(), TENANT, OUTSIDER, MEMBER))
                    .isInstanceOf(ProjectNotFoundException.class);
        }
    }

    @Nested
    class ListMembers {

        @Test
        void ownerCanList() {
            Project project = makeProject("P1");
            when(projectRepository.findByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            var m1 = new ProjectMember(project.getId(), MEMBER);
            when(memberRepository.findAllByProjectId(eq(project.getId()), any(Pageable.class)))
                    .thenReturn(List.of(m1));

            List<ProjectMember> result = service.listMembers(
                    project.getId(), TENANT, OWNER, Role.USER);

            assertThat(result).hasSize(1);
        }

        @Test
        void memberCanList() {
            Project project = makeProject("P1");
            when(projectRepository.findByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            when(memberRepository.existsByProjectIdAndUserId(project.getId(), MEMBER))
                    .thenReturn(true);
            when(memberRepository.findAllByProjectId(eq(project.getId()), any(Pageable.class)))
                    .thenReturn(List.of());

            List<ProjectMember> result = service.listMembers(
                    project.getId(), TENANT, MEMBER, Role.USER);

            assertThat(result).isEmpty();
        }

        @Test
        void nonMemberCannotList() {
            Project project = makeProject("P1");
            when(projectRepository.findByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            when(memberRepository.existsByProjectIdAndUserId(project.getId(), OUTSIDER))
                    .thenReturn(false);

            assertThatThrownBy(() ->
                    service.listMembers(project.getId(), TENANT, OUTSIDER, Role.USER))
                    .isInstanceOf(ProjectNotFoundException.class);
        }

        @Test
        void adminCanList() {
            Project project = makeProject("P1");
            when(projectRepository.findByIdAndTenantId(project.getId(), TENANT))
                    .thenReturn(Optional.of(project));
            when(memberRepository.findAllByProjectId(eq(project.getId()), any(Pageable.class)))
                    .thenReturn(List.of());

            List<ProjectMember> result = service.listMembers(
                    project.getId(), TENANT, OUTSIDER, Role.ADMIN);

            assertThat(result).isEmpty();
        }
    }

    @Nested
    class ListProjects {

        @Test
        void delegatesToRepository() {
            var project = makeProject("P1");
            Page<Project> page = new PageImpl<>(List.of(project));
            when(projectRepository.findAccessibleProjects(
                    eq(TENANT), eq(OWNER), any(Pageable.class)))
                    .thenReturn(page);

            Page<Project> result = service.listProjects(
                    TENANT, OWNER, PageRequest.of(0, 20));

            assertThat(result.getContent()).containsExactly(project);
        }

        @Test
        void capsOversizedPageToMax() {
            Page<Project> page = new PageImpl<>(List.of());
            ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
            when(projectRepository.findAccessibleProjects(
                    eq(TENANT), eq(OWNER), captor.capture()))
                    .thenReturn(page);

            service.listProjects(TENANT, OWNER, PageRequest.of(0, 500));

            assertThat(captor.getValue().getPageSize()).isEqualTo(100);
        }

        @Test
        void preservesSortFromPageable() {
            Page<Project> page = new PageImpl<>(List.of());
            ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
            when(projectRepository.findAccessibleProjects(
                    eq(TENANT), eq(OWNER), captor.capture()))
                    .thenReturn(page);

            var sorted = PageRequest.of(0, 20,
                    org.springframework.data.domain.Sort.by("name"));
            service.listProjects(TENANT, OWNER, sorted);

            assertThat(captor.getValue().getSort().getOrderFor("name")).isNotNull();
        }
    }

    @Nested
    class CountMembers {

        @Test
        void delegatesToRepository() {
            when(memberRepository.countByProjectId("proj-1")).thenReturn(3L);

            long count = service.countMembers("proj-1");

            assertThat(count).isEqualTo(3);
        }
    }
}
