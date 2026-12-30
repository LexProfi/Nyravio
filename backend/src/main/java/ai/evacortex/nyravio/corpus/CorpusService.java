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

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.common.AdvisoryLockService;
import ai.evacortex.nyravio.error.ConflictException;
import ai.evacortex.nyravio.error.EntityNotFoundException;
import ai.evacortex.nyravio.error.ForbiddenOperationException;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.project.ProjectMemberRepository;
import ai.evacortex.nyravio.project.ProjectAccessPolicy;
import ai.evacortex.nyravio.upload.FileIngestionStatus;
import ai.evacortex.nyravio.upload.FileUpload;
import ai.evacortex.nyravio.upload.FileUploadRepository;
import ai.evacortex.nyravio.upload.FileUploadStatus;
import ai.evacortex.nyravio.upload.UploadDeletion;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CorpusService {

    private static final Logger log = LoggerFactory.getLogger(CorpusService.class);
    private static final int MAX_PAGE_SIZE = 100;
    private static final int DEFAULT_PAGE_SIZE = 20;

    private final CorpusRepository corpusRepository;
    private final CorpusBindingRepository corpusBindingRepository;
    private final FileUploadRepository fileUploadRepository;
    private final ParseJobRepository parseJobRepository;
    private final IngestJobRepository ingestJobRepository;
    private final DocumentChunkRepository documentChunkRepository;
    private final VectorIndex vectorIndex;
    private final ProjectMemberRepository projectMemberRepository;
    private final ProjectAccessPolicy projectAccessPolicy;
    private final CorpusAccessPolicy corpusAccessPolicy;
    private final AuditService auditService;
    private final AdvisoryLockService advisoryLockService;
    private final CorpusProperties corpusProperties;
    private final UploadDeletion documentDeletion;

    public CorpusService(CorpusRepository corpusRepository,
                         CorpusBindingRepository corpusBindingRepository,
                         FileUploadRepository fileUploadRepository,
                         ParseJobRepository parseJobRepository,
                         IngestJobRepository ingestJobRepository,
                         DocumentChunkRepository documentChunkRepository,
                         VectorIndex vectorIndex,
                         ProjectMemberRepository projectMemberRepository,
                         ProjectAccessPolicy projectAccessPolicy,
                         CorpusAccessPolicy corpusAccessPolicy,
                         AuditService auditService,
                         AdvisoryLockService advisoryLockService,
                         CorpusProperties corpusProperties,
                         UploadDeletion documentDeletion) {
        this.corpusRepository = corpusRepository;
        this.corpusBindingRepository = corpusBindingRepository;
        this.fileUploadRepository = fileUploadRepository;
        this.parseJobRepository = parseJobRepository;
        this.ingestJobRepository = ingestJobRepository;
        this.documentChunkRepository = documentChunkRepository;
        this.vectorIndex = vectorIndex;
        this.projectMemberRepository = projectMemberRepository;
        this.projectAccessPolicy = projectAccessPolicy;
        this.corpusAccessPolicy = corpusAccessPolicy;
        this.auditService = auditService;
        this.advisoryLockService = advisoryLockService;
        this.corpusProperties = corpusProperties;
        this.documentDeletion = documentDeletion;
    }

    @Transactional
    public Corpus createCorpus(String tenantId, String userId, Role role,
                               CreateCorpusRequest request) {
        validateScopeForCreation(tenantId, request.scope(), userId, role, request.projectId());

        if (request.scope() == CorpusScope.USER_PRIVATE) {
            advisoryLockService.acquireLock("corpus_quota", tenantId, userId);
            long count = corpusRepository.countByTenantIdAndOwnerIdAndScope(
                    tenantId, userId, CorpusScope.USER_PRIVATE);
            if (count >= corpusProperties.maxUserCorpora()) {
                throw new ConflictException(
                        "Maximum number of personal collections reached ("
                                + corpusProperties.maxUserCorpora() + ")");
            }
        }

        String ownerId = request.scope() == CorpusScope.TENANT_SHARED ? null : userId;
        String projectId = request.scope() == CorpusScope.PROJECT_PRIVATE
                ? request.projectId() : null;

        String name = request.name().strip();
        String description = request.description() != null
                ? request.description().strip() : null;

        Corpus corpus = new Corpus(tenantId, ownerId, projectId,
                name, description, request.scope());
        corpus = corpusRepository.save(corpus);

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.CORPUS_CREATED, AuditResourceType.CORPUS)
                        .actorId(userId)
                        .resourceId(corpus.getId())
                        .build());

        log.info("Corpus created: id={}, name='{}', scope={}", corpus.getId(),
                sanitizeForLog(corpus.getName()), corpus.getScope());
        return corpus;
    }

    @Transactional(readOnly = true)
    public Corpus getCorpus(String tenantId, String userId, Role role, String corpusId) {
        Corpus corpus = corpusRepository.findByIdAndTenantId(corpusId, tenantId)
                .orElse(null);
        if (corpus == null || !hasReadAccess(corpus, userId, role)) {
            return null;
        }
        return corpus;
    }

    @Transactional(readOnly = true)
    public CorpusResponse getCorpusWithStats(String tenantId, String userId, Role role,
                                              String corpusId) {
        Corpus corpus = getCorpus(tenantId, userId, role, corpusId);
        if (corpus == null) {
            return null;
        }
        // Check before reading totals so the final snapshot includes published chunks.
        boolean pending = fileUploadRepository.existsByCorpusIdAndTenantIdAndStatusAndIngestionStatusIn(
                corpusId, tenantId, FileUploadStatus.READY,
                List.of(FileIngestionStatus.UPLOADED, FileIngestionStatus.PROCESSING));
        long fileCount = fileUploadRepository.countByCorpusIdAndTenantId(corpusId, tenantId);
        long totalSize = fileUploadRepository.sumFileSizeByCorpusId(corpusId, tenantId);
        long chunkCount = documentChunkRepository.countByCorpusIdAndTenantId(corpusId, tenantId);
        return CorpusResponse.from(corpus, fileCount, totalSize, chunkCount, pending);
    }

    @Transactional(readOnly = true)
    public Corpus getCorpusForWrite(String tenantId, String userId, Role role,
                                     String corpusId) {
        Corpus corpus = corpusRepository.findByIdAndTenantId(corpusId, tenantId)
                .orElse(null);
        if (corpus == null) {
            throw new EntityNotFoundException("Collection", corpusId);
        }
        if (!hasWriteAccess(corpus, userId, role)) {
            throw new ForbiddenOperationException("Access denied to this collection");
        }
        return corpus;
    }

    @Transactional(readOnly = true)
    public Page<CorpusResponse> listUserCorpora(String tenantId, String userId,
                                                 String search, Pageable pageable) {
        pageable = capPageSize(pageable);
        Page<Corpus> page;
        if (search != null && !search.isBlank()) {
            page = corpusRepository.searchByOwner(
                    tenantId, userId, CorpusScope.USER_PRIVATE, search.strip(), pageable);
        } else {
            page = corpusRepository.findAllByTenantIdAndOwnerIdAndScopeOrderByCreatedAtDesc(
                    tenantId, userId, CorpusScope.USER_PRIVATE, pageable);
        }
        return enrichWithStats(page, tenantId);
    }

    @Transactional(readOnly = true)
    public Page<CorpusResponse> listTenantSharedCorpora(String tenantId, String search,
                                                         Pageable pageable) {
        pageable = capPageSize(pageable);
        Page<Corpus> page;
        if (search != null && !search.isBlank()) {
            page = corpusRepository.searchTenantShared(
                    tenantId, CorpusScope.TENANT_SHARED, search.strip(), pageable);
        } else {
            page = corpusRepository.findAllByTenantIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
                    tenantId, CorpusScope.TENANT_SHARED, pageable);
        }
        return enrichWithStats(page, tenantId);
    }

    @Transactional(readOnly = true)
    public Page<CorpusResponse> listProjectCorpora(String tenantId, String userId,
                                                    Role role, String projectId,
                                                    String search, Pageable pageable) {
        pageable = capPageSize(pageable);
        if (!projectAccessPolicy.canAccess(tenantId, userId, projectId)) {
            throw new ForbiddenOperationException("Not authorized for this project");
        }
        Page<Corpus> page;
        if (search != null && !search.isBlank()) {
            page = corpusRepository.searchByProject(
                    tenantId, projectId, CorpusScope.PROJECT_PRIVATE, search.strip(), pageable);
        } else {
            page = corpusRepository.findAllByTenantIdAndProjectIdAndScopeOrderByCreatedAtDesc(
                    tenantId, projectId, CorpusScope.PROJECT_PRIVATE, pageable);
        }
        return enrichWithStats(page, tenantId);
    }

    @Transactional(readOnly = true)
    public Page<CorpusResponse> listTenantSharedCorporaAdmin(
            String tenantId, String userId, Role role,
            String search, Pageable pageable) {
        pageable = capPageSize(pageable);
        if (role != Role.ADMIN && role != Role.SYSTEM_ADMIN) {
            throw new ForbiddenOperationException("Admin access required");
        }
        Page<Corpus> page;
        if (search != null && !search.isBlank()) {
            page = corpusRepository.searchTenantSharedAll(
                    tenantId, CorpusScope.TENANT_SHARED, search.strip(), pageable);
        } else {
            page = corpusRepository.findAllByTenantIdAndScopeOrderByCreatedAtDesc(
                    tenantId, CorpusScope.TENANT_SHARED, pageable);
        }
        return enrichWithStats(page, tenantId);
    }

    @Transactional
    public Corpus updateCorpus(String tenantId, String userId, Role role,
                               String corpusId, UpdateCorpusRequest request) {
        Corpus corpus = corpusRepository.findByIdAndTenantId(corpusId, tenantId)
                .orElse(null);
        if (corpus == null || !hasWriteAccess(corpus, userId, role)) {
            return null;
        }

        if (request.name() != null && !request.name().isBlank()) {
            corpus.setName(request.name().strip());
        }
        if (request.description() != null) {
            corpus.setDescription(request.description().strip());
        }
        corpus = corpusRepository.save(corpus);

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.CORPUS_UPDATED, AuditResourceType.CORPUS)
                        .actorId(userId)
                        .resourceId(corpus.getId())
                        .build());

        return corpus;
    }

    @Transactional
    public boolean deleteCorpus(String tenantId, String userId, Role role, String corpusId) {
        advisoryLockService.acquireLock("corpus_doc", corpusId);
        Corpus corpus = corpusRepository.findByIdAndTenantId(corpusId, tenantId)
                .orElse(null);
        if (corpus == null || !hasWriteAccess(corpus, userId, role)) {
            return false;
        }

        // Publication and recovery lock the file before updating its jobs or chunks.
        fileUploadRepository.lockFilesInCorpus(tenantId, corpusId);
        vectorIndex.afterCorpusChunksDeleted(corpusId);
        documentChunkRepository.deleteAllByCorpusId(corpusId, tenantId);
        ingestJobRepository.deleteAllByCorpusIdBulk(corpusId, tenantId);
        corpusBindingRepository.deleteAllByCorpusIdBulk(corpusId, tenantId);
        parseJobRepository.deleteAllByCorpusFiles(corpusId, tenantId);
        fileUploadRepository.detachAllFromCorpus(corpusId, FileIngestionStatus.UPLOADED, tenantId);

        corpusRepository.delete(corpus);

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.CORPUS_DELETED, AuditResourceType.CORPUS)
                        .actorId(userId)
                        .resourceId(corpusId)
                        .build());

        log.info("Corpus deleted: id={}", corpusId);
        return true;
    }

    @Transactional
    public Corpus toggleEnabled(String tenantId, String userId, Role role,
                                String corpusId, boolean enabled) {
        Corpus corpus = corpusRepository.findByIdAndTenantId(corpusId, tenantId)
                .orElse(null);
        if (corpus == null || !hasWriteAccess(corpus, userId, role)) {
            return null;
        }
        corpus.setEnabled(enabled);
        corpus = corpusRepository.save(corpus);

        AuditAction action = enabled ? AuditAction.CORPUS_ENABLED : AuditAction.CORPUS_DISABLED;
        auditService.record(
                AuditEntry.builder(tenantId, action, AuditResourceType.CORPUS)
                        .actorId(userId)
                        .resourceId(corpus.getId())
                        .build());

        return corpus;
    }

    @Transactional
    public FileUpload assignFileToCorpus(String tenantId, String userId, Role role,
                                          String fileId, String corpusId) {
        advisoryLockService.acquireLock("corpus_doc", corpusId);
        Corpus corpus = corpusRepository.findByIdAndTenantId(corpusId, tenantId)
                .orElse(null);
        if (corpus == null) {
            throw new EntityNotFoundException("Collection", corpusId);
        }
        if (!hasWriteAccess(corpus, userId, role)) {
            throw new ForbiddenOperationException("Access denied to this collection");
        }

        Optional<FileUpload> found = fileUploadRepository.findByIdAndTenantIdForUpdate(fileId, tenantId)
                .filter(file -> file.getStatus() == FileUploadStatus.READY
                        && userId.equals(file.getOwnerId()));
        if (found.isEmpty()) {
            throw new EntityNotFoundException("File", fileId);
        }

        FileUpload file = found.get();
        if (corpusId.equals(file.getCorpusId())) {
            return file;
        }
        if (file.getCorpusId() != null) {
            throw new ConflictException(
                    "File is already assigned to another collection");
        }
        long docCount = fileUploadRepository.countByCorpusIdAndTenantId(corpusId, tenantId);
        if (docCount >= corpusProperties.maxDocumentsPerCorpus()) {
            throw new ConflictException(
                    "Document limit reached (" + corpusProperties.maxDocumentsPerCorpus()
                            + " per collection)");
        }
        file.assignToCorpus(corpusId);
        fileUploadRepository.save(file);

        ensureParseJob(tenantId, fileId);

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.CORPUS_FILE_ASSIGNED, AuditResourceType.CORPUS)
                        .actorId(userId)
                        .resourceId(corpusId)
                        .details("fileId=" + fileId)
                        .build());

        return file;
    }

    /**
     * Creates a parse job for the given file if one does not already exist.
     * Called on file upload (corpus upload) and on file-to-corpus assignment.
     */
    private void ensureParseJob(String tenantId, String fileId) {
        if (parseJobRepository.findByFileId(fileId).isEmpty()) {
            ParseJob parseJob = new ParseJob(tenantId, fileId);
            parseJobRepository.save(parseJob);
            log.debug("Parse job created: fileId={}", fileId);
        }
    }

    @Transactional(readOnly = true)
    public Page<FileUpload> listCorpusFiles(String tenantId, String userId, Role role,
                                             String corpusId, Pageable pageable) {
        pageable = capPageSize(pageable);
        Corpus corpus = corpusRepository.findByIdAndTenantId(corpusId, tenantId)
                .orElse(null);
        if (corpus == null) {
            throw new EntityNotFoundException("Collection", corpusId);
        }
        if (!hasReadAccess(corpus, userId, role)) {
            throw new ForbiddenOperationException("Access denied to this collection");
        }

        return fileUploadRepository.findAllByCorpusIdAndTenantIdAndStatusOrderByCreatedAtDesc(
                corpusId, tenantId, FileUploadStatus.READY, pageable);
    }

    @Transactional(readOnly = true)
    public FileIngestionStatusResponse getFileIngestionStatus(String tenantId, String userId,
                                                               Role role, String corpusId,
                                                               String fileId) {
        Corpus corpus = corpusRepository.findByIdAndTenantId(corpusId, tenantId)
                .orElse(null);
        if (corpus == null) {
            throw new EntityNotFoundException("Collection", corpusId);
        }
        if (!hasReadAccess(corpus, userId, role)) {
            throw new ForbiddenOperationException("Access denied to this collection");
        }

        FileUpload file = fileUploadRepository.findById(fileId).orElse(null);
        if (file == null || !tenantId.equals(file.getTenantId())
                || !corpusId.equals(file.getCorpusId())) {
            throw new EntityNotFoundException("File", fileId);
        }

        ParseJob parseJob = parseJobRepository.findByFileId(fileId).orElse(null);
        IngestJob ingestJob = ingestJobRepository.findByFileId(fileId).orElse(null);

        return FileIngestionStatusResponse.from(file, parseJob, ingestJob);
    }

    @Transactional(readOnly = true)
    public Page<DocumentChunk> listFileChunks(String tenantId, String userId, Role role,
                                               String corpusId, String fileId,
                                               Pageable pageable) {
        pageable = capPageSize(pageable);
        Corpus corpus = corpusRepository.findByIdAndTenantId(corpusId, tenantId)
                .orElse(null);
        if (corpus == null) {
            throw new EntityNotFoundException("Collection", corpusId);
        }
        if (!hasReadAccess(corpus, userId, role)) {
            throw new ForbiddenOperationException("Access denied to this collection");
        }

        FileUpload file = fileUploadRepository.findById(fileId).orElse(null);
        if (file == null || !tenantId.equals(file.getTenantId())
                || !corpusId.equals(file.getCorpusId())) {
            throw new EntityNotFoundException("File", fileId);
        }

        return documentChunkRepository.findAllByFileIdAndCorpusIdOrderByChunkIndexAsc(
                fileId, corpusId, pageable);
    }

    @Transactional
    public void reingestFile(String tenantId, String userId, Role role,
                             String corpusId, String fileId) {
        Corpus corpus = corpusRepository.findByIdAndTenantId(corpusId, tenantId)
                .orElse(null);
        if (corpus == null) {
            throw new EntityNotFoundException("Collection", corpusId);
        }
        if (!hasWriteAccess(corpus, userId, role)) {
            throw new ForbiddenOperationException("Access denied to this collection");
        }

        FileUpload file = fileUploadRepository.findByIdAndTenantIdForUpdate(fileId, tenantId)
                .orElse(null);
        if (file == null || file.getStatus() != FileUploadStatus.READY
                || !corpusId.equals(file.getCorpusId())) {
            throw new EntityNotFoundException("File", fileId);
        }

        vectorIndex.afterFileChunksDeleted(fileId);
        documentChunkRepository.deleteAllByFileId(fileId, tenantId);

        ingestJobRepository.findByFileId(fileId).ifPresent(ingestJobRepository::delete);

        parseJobRepository.findByFileId(fileId).ifPresent(parseJob -> {
            parseJob.resetForReingestion();
            parseJobRepository.save(parseJob);
        });

        fileUploadRepository.resetIngestionStatusForReingestion(fileId, tenantId);

        ensureParseJob(tenantId, fileId);

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.CORPUS_FILE_REINGESTED,
                                AuditResourceType.CORPUS)
                        .actorId(userId)
                        .resourceId(corpusId)
                        .details("fileId=" + fileId)
                        .build());

        log.info("Re-ingestion triggered: corpusId={}, fileId={}", corpusId, fileId);
    }

    @Transactional
    public void deleteFileFromCorpus(String tenantId, String userId, Role role,
                                      String corpusId, String fileId) {
        Corpus corpus = corpusRepository.findByIdAndTenantId(corpusId, tenantId)
                .orElse(null);
        if (corpus == null) {
            throw new EntityNotFoundException("Collection", corpusId);
        }
        if (!hasWriteAccess(corpus, userId, role)) {
            throw new ForbiddenOperationException("Access denied to this collection");
        }

        FileUpload file = fileUploadRepository.findByIdAndTenantIdForUpdate(fileId, tenantId)
                .orElse(null);
        if (file == null) {
            throw new EntityNotFoundException("File", fileId);
        }
        // Idempotent: already deleted — treat as success
        if (file.getStatus() == FileUploadStatus.DELETED) {
            return;
        }
        if (!corpusId.equals(file.getCorpusId())) {
            throw new EntityNotFoundException("File", fileId);
        }

        documentDeletion.deleteLockedFile(file);

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.CORPUS_FILE_DELETED,
                                AuditResourceType.CORPUS)
                        .actorId(userId)
                        .resourceId(corpusId)
                        .details("fileId=" + fileId)
                        .build());

        log.info("File deleted from corpus: corpusId={}, fileId={}", corpusId, fileId);
    }

    // --- Cross-scope bindings ---

    @Transactional
    public CorpusBinding createBinding(String tenantId, String userId, Role role,
                                        String projectId, String corpusId) {
        if (!projectAccessPolicy.canAccess(tenantId, userId, projectId)) {
            throw new ForbiddenOperationException("Not authorized for this project");
        }

        Corpus corpus = corpusRepository.findByIdAndTenantId(corpusId, tenantId)
                .orElse(null);
        if (corpus == null) {
            throw new EntityNotFoundException("Collection", corpusId);
        }
        if (!corpus.isEnabled() || !hasReadAccess(corpus, userId, role)
                || corpus.getScope() == CorpusScope.PROJECT_PRIVATE && !hasWriteAccess(corpus, userId, role)) {
            throw new ForbiddenOperationException("Cannot bind a collection without read access");
        }

        // Prevent binding a project-private corpus to its own project (redundant)
        if (corpus.getScope() == CorpusScope.PROJECT_PRIVATE
                && projectId.equals(corpus.getProjectId())) {
            throw new ConflictException(
                    "A project-private collection is already accessible within its own project");
        }

        advisoryLockService.acquireLock("corpus_doc", corpusId);
        var existing = corpusBindingRepository.findByProjectIdAndCorpusIdAndTenantId(projectId, corpusId, tenantId);
        if (existing.isPresent()) return existing.get();

        CorpusBinding binding = new CorpusBinding(tenantId, projectId, corpusId, userId);
        binding = corpusBindingRepository.save(binding);

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.CORPUS_BINDING_CREATED,
                                AuditResourceType.CORPUS)
                        .actorId(userId)
                        .resourceId(corpusId)
                        .details("projectId=" + projectId)
                        .build());

        log.info("Corpus binding created: projectId={}, corpusId={}", projectId, corpusId);
        return binding;
    }

    @Transactional
    public void deleteBinding(String tenantId, String userId, Role role,
                              String projectId, String corpusId) {
        if (!projectAccessPolicy.canAccess(tenantId, userId, projectId)) {
            throw new ForbiddenOperationException("Not authorized for this project");
        }

        CorpusBinding binding = corpusBindingRepository
                .findByProjectIdAndCorpusIdAndTenantId(projectId, corpusId, tenantId)
                .orElse(null);
        if (binding == null || !userId.equals(binding.getCreatedBy())) {
            throw new EntityNotFoundException("Binding", corpusId);
        }

        corpusBindingRepository.delete(binding);

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.CORPUS_BINDING_DELETED,
                                AuditResourceType.CORPUS)
                        .actorId(userId)
                        .resourceId(corpusId)
                        .details("projectId=" + projectId)
                        .build());

        log.info("Corpus binding deleted: projectId={}, corpusId={}", projectId, corpusId);
    }

    @Transactional(readOnly = true)
    public List<CorpusBindingResponse> listBindings(String tenantId, String userId, Role role,
                                             String projectId) {
        if (!projectAccessPolicy.canAccess(tenantId, userId, projectId)) {
            throw new ForbiddenOperationException("Not authorized for this project");
        }
        var bindings = corpusBindingRepository.findAllByProjectIdAndTenantId(projectId, tenantId);
        if (bindings.isEmpty()) return List.of();
        var sources = corpusRepository.findAllByTenantIdAndEnabledTrueAndIdIn(tenantId,
                bindings.stream().map(CorpusBinding::getCorpusId).toList());
        var eligible = corpusAccessPolicy.eligibleBindings(tenantId, userId, projectId, bindings, sources);
        var byId = sources.stream().collect(java.util.stream.Collectors.toMap(Corpus::getId, c -> c));
        return bindings.stream().filter(b -> eligible.contains(b.getCorpusId()))
                .map(b -> CorpusBindingResponse.from(b, byId.get(b.getCorpusId()), userId)).toList();
    }

    @Transactional
    public void setProjectUse(String tenant, String owner, String project, String corpusId, boolean allow) {
        advisoryLockService.acquireLock("corpus_doc", corpusId);
        var corpus = personalCollection(tenant, owner, corpusId);
        if (allow && (!corpus.isEnabled() || !projectAccessPolicy.canCreateThread(tenant, owner, project))) {
            throw new ForbiddenOperationException("Project unavailable");
        }
        var binding = corpusBindingRepository.findByProjectIdAndCorpusIdAndTenantId(project, corpusId, tenant)
                .orElseThrow(() -> new EntityNotFoundException("Binding", corpusId));
        binding.setGrantedBy(allow ? owner : null);
        auditService.record(AuditEntry.builder(tenant, AuditAction.CORPUS_UPDATED, AuditResourceType.CORPUS)
                .actorId(owner).resourceId(corpusId).details("projectUse=" + allow + ", projectId=" + project)
                .build());
    }

    private Page<CorpusResponse> enrichWithStats(Page<Corpus> page, String tenantId) {
        List<String> ids = page.getContent().stream().map(Corpus::getId).toList();
        if (ids.isEmpty()) {
            return page.map(CorpusResponse::from);
        }
        Map<String, Long> fileCounts = buildCountMap(
                fileUploadRepository.countFilesByCorpusIds(ids, tenantId));
        Map<String, Long> sizeSums = buildCountMap(
                fileUploadRepository.sumFileSizesByCorpusIds(ids, tenantId));
        Map<String, Long> chunkCounts = buildCountMap(
                documentChunkRepository.countChunksByCorpusIds(ids, tenantId));
        return page.map(c -> CorpusResponse.from(c,
                fileCounts.getOrDefault(c.getId(), 0L),
                sizeSums.getOrDefault(c.getId(), 0L),
                chunkCounts.getOrDefault(c.getId(), 0L)));
    }

    private Map<String, Long> buildCountMap(List<Object[]> rows) {
        Map<String, Long> map = new HashMap<>(rows.size() * 2);
        for (Object[] row : rows) {
            map.put((String) row[0], ((Number) row[1]).longValue());
        }
        return map;
    }

    private void validateScopeForCreation(String tenantId, CorpusScope scope, String userId,
                                           Role role, String projectId) {
        switch (scope) {
            case TENANT_SHARED -> {
                if (role != Role.ADMIN && role != Role.SYSTEM_ADMIN) {
                    throw new ForbiddenOperationException(
                            "Only administrators can create shared collections");
                }
            }
            case PROJECT_PRIVATE -> {
                if (projectId == null || projectId.isBlank()) {
                    throw new IllegalArgumentException(
                            "Project ID is required for project collections");
                }
                if (!projectAccessPolicy.canAccess(tenantId, userId, projectId)) {
                    throw new ForbiddenOperationException("Not authorized for this project");
                }
            }
            case USER_PRIVATE -> { /* No additional validation needed */ }
        }
    }

    private boolean hasReadAccess(Corpus corpus, String userId, Role role) {
        return corpusAccessPolicy.canRead(corpus, userId, role);
    }

    private boolean hasWriteAccess(Corpus corpus, String userId, Role role) {
        return corpusAccessPolicy.canWrite(corpus, userId, role);
    }

    private static String sanitizeForLog(String value) {
        if (value == null) return null;
        return value.replace('\n', ' ').replace('\r', ' ');
    }

    private static Pageable capPageSize(Pageable pageable) {
        int size = pageable.getPageSize();
        if (size > MAX_PAGE_SIZE) {
            size = DEFAULT_PAGE_SIZE;
        }
        return PageRequest.of(pageable.getPageNumber(), size);
    }

    @Transactional(readOnly = true)
    public Page<ProjectGrantView> grants(String tenant, String owner, String corpusId, Pageable page) {
        personalCollection(tenant, owner, corpusId);
        return corpusBindingRepository.grants(tenant, owner, corpusId, capPageSize(page));
    }

    private Corpus personalCollection(String tenant, String owner, String corpusId) {
        return corpusRepository.findByIdAndTenantId(corpusId, tenant)
                .filter(c -> c.getScope() == CorpusScope.USER_PRIVATE && owner.equals(c.getOwnerId()))
                .orElseThrow(() -> new EntityNotFoundException("Collection", corpusId));
    }
}
