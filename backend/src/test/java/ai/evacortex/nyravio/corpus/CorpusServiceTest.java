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
package ai.evacortex.nyravio.corpus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.common.AdvisoryLockService;
import ai.evacortex.nyravio.error.ConflictException;
import ai.evacortex.nyravio.error.EntityNotFoundException;
import ai.evacortex.nyravio.error.ForbiddenOperationException;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.project.ProjectMemberRepository;
import ai.evacortex.nyravio.upload.FileUpload;
import ai.evacortex.nyravio.upload.FileUploadRepository;
import ai.evacortex.nyravio.upload.FileUploadStatus;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CorpusServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String USER_ID = "user-1";
    private static final String OTHER_USER_ID = "user-2";
    private static final String PROJECT_ID = "project-1";

    @Mock private CorpusRepository corpusRepository;
    @Mock private CorpusBindingRepository corpusBindingRepository;
    @Mock private FileUploadRepository fileUploadRepository;
    @Mock private ParseJobRepository parseJobRepository;
    @Mock private IngestJobRepository ingestJobRepository;
    @Mock private DocumentChunkRepository documentChunkRepository;
    @Mock private VectorIndex vectorIndex;
    @Mock private ProjectMemberRepository projectMemberRepository;
    @Mock private ai.evacortex.nyravio.project.ProjectAccessPolicy projectAccessPolicy;
    @Mock private AuditService auditService;
    @Mock private AdvisoryLockService advisoryLockService;

    private CorpusService service;
    private DocumentDeletionService documentDeletion;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.lenient().when(projectAccessPolicy.canAccess(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(inv -> projectMemberRepository.existsByProjectIdAndUserId(
                        inv.getArgument(2), inv.getArgument(1)));
        CorpusAccessPolicy corpusAccessPolicy =
                new CorpusAccessPolicy(projectAccessPolicy);
        documentDeletion = new DocumentDeletionService(fileUploadRepository,
                documentChunkRepository, ingestJobRepository, parseJobRepository, vectorIndex);
        service = new CorpusService(corpusRepository, corpusBindingRepository,
                fileUploadRepository,
                parseJobRepository, ingestJobRepository, documentChunkRepository,
                vectorIndex, projectMemberRepository, projectAccessPolicy,
                corpusAccessPolicy, auditService,
                advisoryLockService, new CorpusProperties(0, 0), documentDeletion);
    }

    @Test
    void createUserPrivateCorpus_success() {
        when(corpusRepository.countByTenantIdAndOwnerIdAndScope(
                TENANT_ID, USER_ID, CorpusScope.USER_PRIVATE)).thenReturn(0L);
        when(corpusRepository.save(any(Corpus.class))).thenAnswer(inv -> inv.getArgument(0));

        var request = new CreateCorpusRequest("My Docs", "Test collection",
                CorpusScope.USER_PRIVATE, null);
        Corpus corpus = service.createCorpus(TENANT_ID, USER_ID, Role.USER, request);

        assertThat(corpus).isNotNull();
        assertThat(corpus.getName()).isEqualTo("My Docs");
        assertThat(corpus.getScope()).isEqualTo(CorpusScope.USER_PRIVATE);
        assertThat(corpus.getOwnerId()).isEqualTo(USER_ID);
        assertThat(corpus.getProjectId()).isNull();
        assertThat(corpus.isEnabled()).isTrue();

        verify(auditService).record(any(AuditEntry.class));
    }

    @Test
    void createTenantSharedCorpus_requiresAdmin() {
        var request = new CreateCorpusRequest("Shared KB", null,
                CorpusScope.TENANT_SHARED, null);

        assertThatThrownBy(() ->
                service.createCorpus(TENANT_ID, USER_ID, Role.USER, request))
                .isInstanceOf(ForbiddenOperationException.class)
                .hasMessageContaining("administrators");
    }

    @Test
    void createTenantSharedCorpus_adminSucceeds() {
        when(corpusRepository.save(any(Corpus.class))).thenAnswer(inv -> inv.getArgument(0));

        var request = new CreateCorpusRequest("Shared KB", null,
                CorpusScope.TENANT_SHARED, null);
        Corpus corpus = service.createCorpus(TENANT_ID, USER_ID, Role.ADMIN, request);

        assertThat(corpus).isNotNull();
        assertThat(corpus.getScope()).isEqualTo(CorpusScope.TENANT_SHARED);
        assertThat(corpus.getOwnerId()).isNull();
    }

    @Test
    void createProjectCorpus_requiresMembership() {
        when(projectMemberRepository.existsByProjectIdAndUserId(PROJECT_ID, USER_ID))
                .thenReturn(false);

        var request = new CreateCorpusRequest("Project Docs", null,
                CorpusScope.PROJECT_PRIVATE, PROJECT_ID);

        assertThatThrownBy(() ->
                service.createCorpus(TENANT_ID, USER_ID, Role.USER, request))
                .isInstanceOf(ForbiddenOperationException.class);
    }

    @Test
    void getCorpus_userPrivate_onlyOwner() {
        Corpus corpus = new Corpus(TENANT_ID, USER_ID, null, "Test", null,
                CorpusScope.USER_PRIVATE);
        when(corpusRepository.findByIdAndTenantId(corpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(corpus));

        assertThat(service.getCorpus(TENANT_ID, USER_ID, Role.USER, corpus.getId()))
                .isNotNull();

        assertThat(service.getCorpus(TENANT_ID, OTHER_USER_ID, Role.USER, corpus.getId()))
                .isNull();
    }

    @Test
    void getCorpus_tenantShared_anyUser() {
        Corpus corpus = new Corpus(TENANT_ID, null, null, "Shared", null,
                CorpusScope.TENANT_SHARED);
        when(corpusRepository.findByIdAndTenantId(corpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(corpus));

        assertThat(service.getCorpus(TENANT_ID, USER_ID, Role.USER, corpus.getId()))
                .isNotNull();
        assertThat(service.getCorpus(TENANT_ID, OTHER_USER_ID, Role.USER, corpus.getId()))
                .isNotNull();
    }

    @Test
    void getCorpus_projectPrivate_memberOnly() {
        Corpus corpus = new Corpus(TENANT_ID, USER_ID, PROJECT_ID, "Proj", null,
                CorpusScope.PROJECT_PRIVATE);
        when(corpusRepository.findByIdAndTenantId(corpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(corpus));
        when(projectMemberRepository.existsByProjectIdAndUserId(PROJECT_ID, USER_ID))
                .thenReturn(true);
        when(projectMemberRepository.existsByProjectIdAndUserId(PROJECT_ID, OTHER_USER_ID))
                .thenReturn(false);

        assertThat(service.getCorpus(TENANT_ID, USER_ID, Role.USER, corpus.getId()))
                .isNotNull();

        assertThat(service.getCorpus(TENANT_ID, OTHER_USER_ID, Role.USER, corpus.getId()))
                .isNull();
    }

    @Test
    void deleteCorpus_auditsAction() {
        Corpus corpus = new Corpus(TENANT_ID, USER_ID, null, "Test", null,
                CorpusScope.USER_PRIVATE);
        when(corpusRepository.findByIdAndTenantId(corpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(corpus));

        boolean deleted = service.deleteCorpus(TENANT_ID, USER_ID, Role.USER, corpus.getId());
        assertThat(deleted).isTrue();

        verify(vectorIndex).afterCorpusChunksDeleted(corpus.getId());
        verify(corpusRepository).delete(corpus);
        verify(auditService).record(any(AuditEntry.class));
    }

    @Test
    void toggleEnabled_updatesFlag() {
        Corpus corpus = new Corpus(TENANT_ID, USER_ID, null, "Test", null,
                CorpusScope.USER_PRIVATE);
        assertThat(corpus.isEnabled()).isTrue();

        when(corpusRepository.findByIdAndTenantId(corpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(corpus));
        when(corpusRepository.save(any(Corpus.class))).thenAnswer(inv -> inv.getArgument(0));

        Corpus result = service.toggleEnabled(
                TENANT_ID, USER_ID, Role.USER, corpus.getId(), false);
        assertThat(result.isEnabled()).isFalse();
    }

    @Test
    void assignFileToCorpus_setsCorpusId() {
        Corpus corpus = new Corpus(TENANT_ID, USER_ID, null, "Test", null,
                CorpusScope.USER_PRIVATE);
        FileUpload file = new FileUpload("file-1", TENANT_ID, USER_ID, "doc.txt",
                "/path/doc.txt", 100L, "text/plain");

        when(corpusRepository.findByIdAndTenantId(corpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(corpus));
        when(fileUploadRepository.findByIdAndTenantIdForUpdate("file-1", TENANT_ID))
                .thenReturn(Optional.of(file));
        when(fileUploadRepository.save(any(FileUpload.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(parseJobRepository.findByFileId("file-1")).thenReturn(Optional.empty());
        when(parseJobRepository.save(any(ParseJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        FileUpload result = service.assignFileToCorpus(
                TENANT_ID, USER_ID, Role.USER, "file-1", corpus.getId());

        assertThat(result.getCorpusId()).isEqualTo(corpus.getId());
        verify(parseJobRepository).save(any(ParseJob.class));
        verify(auditService).record(any(AuditEntry.class));
    }

    @Test
    void assignFileToCorpus_doesNotDuplicateParseJob() {
        Corpus corpus = new Corpus(TENANT_ID, USER_ID, null, "Test", null,
                CorpusScope.USER_PRIVATE);
        FileUpload file = new FileUpload("file-1", TENANT_ID, USER_ID, "doc.txt",
                "/path/doc.txt", 100L, "text/plain");

        when(corpusRepository.findByIdAndTenantId(corpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(corpus));
        when(fileUploadRepository.findByIdAndTenantIdForUpdate("file-1", TENANT_ID))
                .thenReturn(Optional.of(file));
        when(fileUploadRepository.save(any(FileUpload.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(parseJobRepository.findByFileId("file-1"))
                .thenReturn(Optional.of(new ParseJob(TENANT_ID, "file-1")));

        service.assignFileToCorpus(
                TENANT_ID, USER_ID, Role.USER, "file-1", corpus.getId());

        verify(parseJobRepository, never()).save(any(ParseJob.class));
    }

    @Test
    void reingestFile_resetsJobsAndDeletesChunks() {
        Corpus corpus = new Corpus(TENANT_ID, USER_ID, null,
                "My Corpus", null, CorpusScope.USER_PRIVATE);
        FileUpload file = new FileUpload("file-1", TENANT_ID, USER_ID,
                "doc.txt", "/path/doc.txt", 100L, "text/plain");
        file.assignToCorpus(corpus.getId());

        ParseJob parseJob = new ParseJob(TENANT_ID, "file-1");
        parseJob.markCompleted("old text");
        IngestJob ingestJob = new IngestJob(TENANT_ID, "file-1", corpus.getId());

        when(corpusRepository.findByIdAndTenantId(corpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(corpus));
        when(fileUploadRepository.findByIdAndTenantIdForUpdate("file-1", TENANT_ID))
                .thenReturn(Optional.of(file));
        when(parseJobRepository.findByFileId("file-1"))
                .thenReturn(Optional.of(parseJob));
        when(ingestJobRepository.findByFileId("file-1"))
                .thenReturn(Optional.of(ingestJob));
        when(parseJobRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(fileUploadRepository.resetIngestionStatusForReingestion("file-1", TENANT_ID))
                .thenReturn(1);

        service.reingestFile(TENANT_ID, USER_ID, Role.USER,
                corpus.getId(), "file-1");

        verify(documentChunkRepository).deleteAllByFileId("file-1", TENANT_ID);
        verify(vectorIndex).afterFileChunksDeleted("file-1");
        verify(ingestJobRepository).delete(ingestJob);
        verify(fileUploadRepository).resetIngestionStatusForReingestion("file-1", TENANT_ID);
        verify(auditService).record(any(AuditEntry.class));
    }

    @Test
    void reingestFile_throwsWhenCorpusNotFound() {
        when(corpusRepository.findByIdAndTenantId("bad-id", TENANT_ID))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() ->
                service.reingestFile(TENANT_ID, USER_ID, Role.USER, "bad-id", "file-1"))
                .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void reingestFile_throwsWhenAccessDenied() {
        Corpus corpus = new Corpus(TENANT_ID, OTHER_USER_ID, null,
                "Other Corpus", null, CorpusScope.USER_PRIVATE);
        when(corpusRepository.findByIdAndTenantId(corpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(corpus));

        assertThatThrownBy(() ->
                service.reingestFile(TENANT_ID, USER_ID, Role.USER,
                        corpus.getId(), "file-1"))
                .isInstanceOf(ForbiddenOperationException.class);
    }

    @Test
    void deleteFileFromCorpus_deletesChunksJobsAndSoftDeletesFile() {
        Corpus corpus = new Corpus(TENANT_ID, USER_ID, null,
                "My Corpus", null, CorpusScope.USER_PRIVATE);
        FileUpload file = new FileUpload("file-1", TENANT_ID, USER_ID,
                "doc.txt", "/path/doc.txt", 100L, "text/plain");
        file.assignToCorpus(corpus.getId());

        when(corpusRepository.findByIdAndTenantId(corpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(corpus));
        when(fileUploadRepository.findByIdAndTenantIdForUpdate("file-1", TENANT_ID))
                .thenReturn(Optional.of(file));
        when(fileUploadRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.deleteFileFromCorpus(TENANT_ID, USER_ID, Role.USER,
                corpus.getId(), "file-1");

        verify(vectorIndex).afterFileChunksDeleted("file-1");
        verify(documentChunkRepository).deleteAllByFileId("file-1", TENANT_ID);
        verify(ingestJobRepository).deleteByFileAndTenant("file-1", TENANT_ID);
        verify(parseJobRepository).deleteByFileAndTenant("file-1", TENANT_ID);
        assertThat(file.getCorpusId()).isNull();
        assertThat(file.getStatus()).isEqualTo(FileUploadStatus.DELETED);
        assertThat(file.getDeletedAt()).isNotNull();
        verify(auditService).record(any(AuditEntry.class));
    }

    @Test
    void deleteFileFromCorpus_throwsWhenCorpusNotFound() {
        when(corpusRepository.findByIdAndTenantId("bad-id", TENANT_ID))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() ->
                service.deleteFileFromCorpus(TENANT_ID, USER_ID, Role.USER,
                        "bad-id", "file-1"))
                .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void deleteFileFromCorpus_throwsWhenAccessDenied() {
        Corpus corpus = new Corpus(TENANT_ID, OTHER_USER_ID, null,
                "Other Corpus", null, CorpusScope.USER_PRIVATE);
        when(corpusRepository.findByIdAndTenantId(corpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(corpus));

        assertThatThrownBy(() ->
                service.deleteFileFromCorpus(TENANT_ID, USER_ID, Role.USER,
                        corpus.getId(), "file-1"))
                .isInstanceOf(ForbiddenOperationException.class);
    }

    @Test
    void maxUserCorpora_fromProperties() {
        CorpusProperties customProps = new CorpusProperties(5, 0);
        CorpusService customService = new CorpusService(
                corpusRepository, corpusBindingRepository, fileUploadRepository,
                parseJobRepository, ingestJobRepository, documentChunkRepository,
                vectorIndex, projectMemberRepository, projectAccessPolicy,
                new CorpusAccessPolicy(projectAccessPolicy), auditService,
                advisoryLockService, customProps, documentDeletion);

        when(corpusRepository.countByTenantIdAndOwnerIdAndScope(
                TENANT_ID, USER_ID, CorpusScope.USER_PRIVATE)).thenReturn(5L);

        var request = new CreateCorpusRequest("Too Many", null,
                CorpusScope.USER_PRIVATE, null);

        assertThatThrownBy(() ->
                customService.createCorpus(TENANT_ID, USER_ID, Role.USER, request))
                .hasMessageContaining("5");
    }

    // --- Stats tests ---

    @Test
    void getCorpusWithStats_returnsAllStats() {
        Corpus corpus = new Corpus(TENANT_ID, USER_ID, null,
                "My Corpus", null, CorpusScope.USER_PRIVATE);
        when(corpusRepository.findByIdAndTenantId(corpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(corpus));
        when(fileUploadRepository.countByCorpusIdAndTenantId(corpus.getId(), TENANT_ID))
                .thenReturn(3L);
        when(fileUploadRepository.sumFileSizeByCorpusId(corpus.getId(), TENANT_ID))
                .thenReturn(15000L);
        when(documentChunkRepository.countByCorpusIdAndTenantId(corpus.getId(), TENANT_ID))
                .thenReturn(42L);

        CorpusResponse response = service.getCorpusWithStats(
                TENANT_ID, USER_ID, Role.USER, corpus.getId());

        assertThat(response).isNotNull();
        assertThat(response.fileCount()).isEqualTo(3L);
        assertThat(response.totalSizeBytes()).isEqualTo(15000L);
        assertThat(response.chunkCount()).isEqualTo(42L);
    }

    @Test
    void getCorpusWithStats_returnsNullWhenNotFound() {
        when(corpusRepository.findByIdAndTenantId("bad-id", TENANT_ID))
                .thenReturn(Optional.empty());

        CorpusResponse response = service.getCorpusWithStats(
                TENANT_ID, USER_ID, Role.USER, "bad-id");

        assertThat(response).isNull();
    }

    @Test
    void listUserCorpora_enrichesWithAllStats() {
        Corpus corpus = new Corpus(TENANT_ID, USER_ID, null,
                "Test", null, CorpusScope.USER_PRIVATE);
        Page<Corpus> page = new PageImpl<>(List.of(corpus));
        when(corpusRepository.findAllByTenantIdAndOwnerIdAndScopeOrderByCreatedAtDesc(
                eq(TENANT_ID), eq(USER_ID), eq(CorpusScope.USER_PRIVATE), any()))
                .thenReturn(page);
        when(fileUploadRepository.countFilesByCorpusIds(any(), eq(TENANT_ID)))
                .thenReturn(List.<Object[]>of(new Object[]{corpus.getId(), 5L}));
        when(fileUploadRepository.sumFileSizesByCorpusIds(any(), eq(TENANT_ID)))
                .thenReturn(List.<Object[]>of(new Object[]{corpus.getId(), 25000L}));
        when(documentChunkRepository.countChunksByCorpusIds(any(), eq(TENANT_ID)))
                .thenReturn(List.<Object[]>of(new Object[]{corpus.getId(), 100L}));

        Page<CorpusResponse> result = service.listUserCorpora(
                TENANT_ID, USER_ID, null, PageRequest.of(0, 20));

        CorpusResponse response = result.getContent().get(0);
        assertThat(response.fileCount()).isEqualTo(5L);
        assertThat(response.totalSizeBytes()).isEqualTo(25000L);
        assertThat(response.chunkCount()).isEqualTo(100L);
    }

    // --- Cross-scope binding tests ---

    @Test
    void createBinding_success() {
        Corpus corpus = new Corpus(TENANT_ID, USER_ID, null,
                "External KB", null, CorpusScope.USER_PRIVATE);
        when(projectMemberRepository.existsByProjectIdAndUserId(PROJECT_ID, USER_ID))
                .thenReturn(true);
        when(corpusRepository.findByIdAndTenantId(corpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(corpus));
        when(corpusBindingRepository.findByProjectIdAndCorpusIdAndTenantId(PROJECT_ID, corpus.getId(), TENANT_ID))
                .thenReturn(Optional.empty());
        when(corpusBindingRepository.save(any(CorpusBinding.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        CorpusBinding binding = service.createBinding(
                TENANT_ID, USER_ID, Role.USER, PROJECT_ID, corpus.getId());

        assertThat(binding).isNotNull();
        assertThat(binding.getProjectId()).isEqualTo(PROJECT_ID);
        assertThat(binding.getCorpusId()).isEqualTo(corpus.getId());
        verify(auditService).record(any(AuditEntry.class));
    }

    @Test
    void createBinding_rejectsOtherUsersPrivateCollection() {
        Corpus corpus = new Corpus(TENANT_ID, OTHER_USER_ID, null,
                "Secret", null, CorpusScope.USER_PRIVATE);
        when(projectMemberRepository.existsByProjectIdAndUserId(PROJECT_ID, USER_ID))
                .thenReturn(true);
        when(corpusRepository.findByIdAndTenantId(corpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(corpus));
        assertThatThrownBy(() -> service.createBinding(
                TENANT_ID, USER_ID, Role.USER, PROJECT_ID, corpus.getId()))
                .isInstanceOf(ForbiddenOperationException.class);
        verify(corpusBindingRepository, never()).save(any(CorpusBinding.class));
    }

    @Test
    void createBinding_rejectsNonMember() {
        when(projectMemberRepository.existsByProjectIdAndUserId(PROJECT_ID, USER_ID))
                .thenReturn(false);

        assertThatThrownBy(() ->
                service.createBinding(TENANT_ID, USER_ID, Role.USER,
                        PROJECT_ID, "corpus-x"))
                .isInstanceOf(ForbiddenOperationException.class);
    }

    @Test
    void createBinding_rejectsSelfBinding() {
        Corpus projectCorpus = new Corpus(TENANT_ID, USER_ID, PROJECT_ID,
                "Project Docs", null, CorpusScope.PROJECT_PRIVATE);
        when(projectMemberRepository.existsByProjectIdAndUserId(PROJECT_ID, USER_ID))
                .thenReturn(true);
        when(corpusRepository.findByIdAndTenantId(projectCorpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(projectCorpus));

        assertThatThrownBy(() ->
                service.createBinding(TENANT_ID, USER_ID, Role.USER,
                        PROJECT_ID, projectCorpus.getId()))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("already accessible");
    }

    @Test
    void createBinding_preservesExistingGrantOnDuplicate() {
        Corpus corpus = new Corpus(TENANT_ID, null, null,
                "Shared", null, CorpusScope.TENANT_SHARED);
        when(projectMemberRepository.existsByProjectIdAndUserId(PROJECT_ID, USER_ID))
                .thenReturn(true);
        when(corpusRepository.findByIdAndTenantId(corpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(corpus));
        when(corpusBindingRepository.findByProjectIdAndCorpusIdAndTenantId(PROJECT_ID, corpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(new CorpusBinding(
                        TENANT_ID, PROJECT_ID, corpus.getId(), USER_ID)));

        assertThat(service.createBinding(TENANT_ID, USER_ID, Role.USER, PROJECT_ID, corpus.getId())
                .getCorpusId()).isEqualTo(corpus.getId());
        verify(corpusBindingRepository, never()).save(any());
        verify(auditService, never()).record(any(AuditEntry.class));
    }

    @Test
    void deleteBinding_success() {
        Corpus corpus = new Corpus(TENANT_ID, null, null,
                "Shared", null, CorpusScope.TENANT_SHARED);
        CorpusBinding binding = new CorpusBinding(
                TENANT_ID, PROJECT_ID, corpus.getId(), USER_ID);
        when(projectMemberRepository.existsByProjectIdAndUserId(PROJECT_ID, USER_ID))
                .thenReturn(true);
        when(corpusBindingRepository.findByProjectIdAndCorpusIdAndTenantId(PROJECT_ID, corpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(binding));

        service.deleteBinding(TENANT_ID, USER_ID, Role.USER,
                PROJECT_ID, corpus.getId());

        verify(corpusBindingRepository).delete(binding);
        verify(auditService).record(any(AuditEntry.class));
    }

    // --- listFileChunks tests ---

    @Test
    void listFileChunks_returnsChunks() {
        Corpus corpus = new Corpus(TENANT_ID, USER_ID, null, "Test", null,
                CorpusScope.USER_PRIVATE);
        FileUpload file = new FileUpload("file-1", TENANT_ID, USER_ID, "doc.txt",
                "/path/doc.txt", 100L, "text/plain");
        file.assignToCorpus(corpus.getId());

        when(corpusRepository.findByIdAndTenantId(corpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(corpus));
        when(fileUploadRepository.findById("file-1")).thenReturn(Optional.of(file));

        DocumentChunk chunk = new DocumentChunk(
                TENANT_ID, "file-1", corpus.getId(), "job-1",
                0, "Hello world", 0, 11);
        PageImpl<DocumentChunk> chunkPage = new PageImpl<>(List.of(chunk));
        when(documentChunkRepository.findAllByFileIdAndCorpusIdOrderByChunkIndexAsc(
                eq("file-1"), eq(corpus.getId()), any()))
                .thenReturn(chunkPage);

        Page<DocumentChunk> result = service.listFileChunks(
                TENANT_ID, USER_ID, Role.USER,
                corpus.getId(), "file-1", PageRequest.of(0, 20));

        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().get(0).getTextContent()).isEqualTo("Hello world");
    }

    @Test
    void listFileChunks_throwsWhenCorpusNotFound() {
        when(corpusRepository.findByIdAndTenantId("bad-id", TENANT_ID))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() ->
                service.listFileChunks(TENANT_ID, USER_ID, Role.USER,
                        "bad-id", "file-1", PageRequest.of(0, 20)))
                .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void listFileChunks_throwsWhenAccessDenied() {
        Corpus corpus = new Corpus(TENANT_ID, OTHER_USER_ID, null,
                "Other Corpus", null, CorpusScope.USER_PRIVATE);
        when(corpusRepository.findByIdAndTenantId(corpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(corpus));

        assertThatThrownBy(() ->
                service.listFileChunks(TENANT_ID, USER_ID, Role.USER,
                        corpus.getId(), "file-1", PageRequest.of(0, 20)))
                .isInstanceOf(ForbiddenOperationException.class);
    }

    @Test
    void listFileChunks_throwsWhenFileNotInCorpus() {
        Corpus corpus = new Corpus(TENANT_ID, USER_ID, null, "Test", null,
                CorpusScope.USER_PRIVATE);
        FileUpload file = new FileUpload("file-1", TENANT_ID, USER_ID, "doc.txt",
                "/path/doc.txt", 100L, "text/plain");
        file.assignToCorpus("other-corpus-id");

        when(corpusRepository.findByIdAndTenantId(corpus.getId(), TENANT_ID))
                .thenReturn(Optional.of(corpus));
        when(fileUploadRepository.findById("file-1")).thenReturn(Optional.of(file));

        assertThatThrownBy(() ->
                service.listFileChunks(TENANT_ID, USER_ID, Role.USER,
                        corpus.getId(), "file-1", PageRequest.of(0, 20)))
                .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void listBindings_returnsProjectBindings() {
        when(projectMemberRepository.existsByProjectIdAndUserId(PROJECT_ID, USER_ID))
                .thenReturn(true);
        var first = new Corpus(TENANT_ID, USER_ID, null, "Personal", null, CorpusScope.USER_PRIVATE);
        var second = new Corpus(TENANT_ID, null, null, "Shared", null, CorpusScope.TENANT_SHARED);
        CorpusBinding b1 = new CorpusBinding(TENANT_ID, PROJECT_ID, first.getId(), USER_ID);
        CorpusBinding b2 = new CorpusBinding(TENANT_ID, PROJECT_ID, second.getId(), USER_ID);
        when(corpusRepository.findAllByTenantIdAndEnabledTrueAndIdIn(TENANT_ID,
                List.of(first.getId(), second.getId()))).thenReturn(List.of(first, second));
        when(corpusBindingRepository.findAllByProjectIdAndTenantId(PROJECT_ID, TENANT_ID))
                .thenReturn(List.of(b1, b2));

        var bindings = service.listBindings(
                TENANT_ID, USER_ID, Role.USER, PROJECT_ID);

        assertThat(bindings).hasSize(2);
    }
}
