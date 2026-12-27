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
package ai.evacortex.nyravio.chat;

import ai.evacortex.nyravio.artifact.ArtifactRepository;
import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.memory.MemoryModuleConfigResolver;
import ai.evacortex.nyravio.project.ProjectAccessPolicy;
import ai.evacortex.nyravio.error.ForbiddenOperationException;
import ai.evacortex.nyravio.event.EventPublisher;
import ai.evacortex.nyravio.event.EventTarget;
import java.util.Map;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class ThreadService {

    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager entityManager;

    private static final Logger log = LoggerFactory.getLogger(ThreadService.class);
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;

    private final ThreadRepository threadRepository;
    private final MessageRepository messageRepository;
    private final ArtifactRepository artifactRepository;
    private final ChatProperties chatProperties;
    private final EventPublisher events;
    private final AuditService auditService;
    private final ProjectAccessPolicy projectAccessPolicy;
    private final MemoryModuleConfigResolver memoryConfig;

    public ThreadService(ThreadRepository threadRepository,
                         MessageRepository messageRepository,
                         ArtifactRepository artifactRepository,
                         ChatProperties chatProperties,
                         AuditService auditService, EventPublisher events,
                         ProjectAccessPolicy projectAccessPolicy,
                         MemoryModuleConfigResolver memoryConfig) {
        this.threadRepository = threadRepository;
        this.messageRepository = messageRepository;
        this.artifactRepository = artifactRepository;
        this.chatProperties = chatProperties;
        this.auditService = auditService;
        this.events = events;
        this.projectAccessPolicy = projectAccessPolicy;
        this.memoryConfig = memoryConfig;
    }

    @Transactional
    public ChatThread createThread(String tenantId, String ownerId, String title,
                                   String projectId, String modelId,
                                   String systemPromptOverride) {
        checkProject(tenantId, ownerId, projectId);
        ChatThread thread = new ChatThread(tenantId, ownerId, title,
                projectId, modelId, systemPromptOverride);
        applyExtractionDefault(thread);
        ChatThread saved = threadRepository.save(thread);

        recordCreation(saved, tenantId, ownerId, title);
        return saved;
    }

    private void checkProject(String tenantId, String ownerId, String projectId) {
        if (projectId != null && !projectId.isBlank()
                && !projectAccessPolicy.canCreateThread(tenantId, ownerId, projectId)) {
            throw new ForbiddenOperationException("Not authorized for this project");
        }
    }

    public ChatThread draftThread(String tenantId, String ownerId, String projectId) {
        checkProject(tenantId, ownerId, projectId);
        ChatThread draft = new ChatThread(tenantId, ownerId, null, projectId, null, null);
        applyExtractionDefault(draft);
        return draft;
    }

    private void applyExtractionDefault(ChatThread thread) {
        thread.setMemoryExtractionEnabled(memoryConfig.resolve().perConversationDefault());
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void insertFirstTurnThread(String id, String tenantId, String ownerId, String projectId) {
        checkProject(tenantId, ownerId, projectId);
        ChatThread thread = ChatThread.firstTurn(id, tenantId, ownerId, projectId);
        applyExtractionDefault(thread);
        // A client-supplied draft ID must only ever INSERT. Repository save
        // may merge an assigned identifier into an unrelated existing row.
        entityManager.persist(thread);
        entityManager.flush();
        recordCreation(thread, tenantId, ownerId, null);
    }

    private void recordCreation(ChatThread saved, String tenantId, String ownerId, String title) {
        String threadId = saved.getId();
        // The independent audit queue cannot roll back with the first message.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                auditService.record(AuditEntry.builder(tenantId, AuditAction.CREATED, AuditResourceType.THREAD)
                        .actorId(ownerId)
                        .resourceId(threadId)
                        .details("{\"title\":\"" + escapeJson(title) + "\"}")
                        .build());
                log.info("Thread created (id={}, owner={}, tenant={})", threadId, ownerId, tenantId);
            }
        });
    }

    @Transactional(readOnly = true)
    public Page<ChatThread> listThreads(String tenantId, String ownerId, Pageable pageable) {
        Pageable capped = capPageSize(pageable, MAX_PAGE_SIZE, DEFAULT_PAGE_SIZE);
        return threadRepository
                .findAllByTenantIdAndOwnerIdAndArchivedFalseOrderByUpdatedAtDesc(
                        tenantId, ownerId, capped);
    }

    @Transactional(readOnly = true)
    public Page<ChatThread> listProjectThreads(String tenantId, String ownerId,
                                                String projectId, Pageable pageable) {
        Pageable capped = capPageSize(pageable, MAX_PAGE_SIZE, DEFAULT_PAGE_SIZE);
        return threadRepository
                .findAllByProjectIdAndTenantIdAndOwnerIdAndArchivedFalseOrderByUpdatedAtDesc(
                        projectId, tenantId, ownerId, capped);
    }

    @Transactional(readOnly = true)
    public ChatThread getThread(String threadId, String tenantId, String ownerId) {
        return threadRepository.findByIdAndTenantIdAndOwnerId(threadId, tenantId, ownerId)
                .orElseThrow(ThreadNotFoundException::new);
    }

    public boolean canAccessProject(ChatThread thread) {
        return thread.getProjectId() == null || projectAccessPolicy.canAccess(
                thread.getTenantId(), thread.getOwnerId(), thread.getProjectId());
    }

    /** Acquire the same lock used by server-managed chat operations. */
    @Transactional
    public ChatThread lockThreadForOwner(String threadId, String tenantId,
                                         String ownerId) {
        return threadRepository.lockOwned(threadId, tenantId, ownerId)
                .orElseThrow(ThreadNotFoundException::new);
    }

    void changeUnreadAnswer(ChatThread thread, String answerId) {
        if (java.util.Objects.equals(thread.getUnreadAnswerId(), answerId)) return;
        thread.changeUnreadAnswer(answerId);
        publishReadState(thread, answerId, thread.getReadRevision());
    }

    private void publishReadState(ChatThread thread, String answerId, long revision) {
        events.publish(thread.getTenantId(), "thread.read_state",
                Map.of("threadId", thread.getId(), "unreadAnswerId", answerId == null ? "" : answerId,
                        "readRevision", revision), EventTarget.forUser(thread.getOwnerId()));
    }

    public record ReadState(String threadId, String unreadAnswerId, long readRevision) {}

    @Transactional
    public ReadState acknowledge(String id, String tenant, String owner, String answer) {
        ChatThread thread = lockThreadForOwner(id, tenant, owner);
        if (answer.equals(thread.getUnreadAnswerId())
                && threadRepository.acknowledge(id, tenant, owner, answer) == 1) {
            long revision = thread.getReadRevision() + 1;
            publishReadState(thread, null, revision);
            return new ReadState(id, null, revision);
        }
        return new ReadState(id, thread.getUnreadAnswerId(), thread.getReadRevision());
    }

    void publishTitle(ChatThread thread) {
        events.publish(thread.getTenantId(), "thread.title_updated",
                Map.of("threadId", thread.getId(), "title", thread.getTitle()),
                EventTarget.forUser(thread.getOwnerId()));
    }

    /** Claim once across workers, without holding the lock while calling the provider. */
    @Transactional
    public boolean claimTitleGeneration(String id, String tenantId, String ownerId) {
        return lockThreadForOwner(id, tenantId, ownerId).claimTitleGeneration();
    }

    @Transactional
    public boolean applyGeneratedTitle(String id, String tenantId, String ownerId, String title) {
        ChatThread thread = lockThreadForOwner(id, tenantId, ownerId);
        if (!thread.acceptGeneratedTitle(title)) return false;
        publishTitle(thread);
        auditService.record(AuditEntry.builder(tenantId, AuditAction.UPDATED, AuditResourceType.THREAD)
                .actorId(ownerId).resourceId(id).build());
        return true;
    }

    @Transactional
    public ChatThread updateThread(String threadId, String tenantId, String ownerId,
                                   String title, Boolean pinned, Boolean archived,
                                   String systemPromptOverride,
                                   Boolean memoryExtractionEnabled) {
        ChatThread thread = lockThreadForOwner(threadId, tenantId, ownerId);
        if (title != null) {
            thread.setTitle(title);
            publishTitle(thread);
        }
        if (pinned != null) {
            thread.setPinned(pinned);
        }
        if (archived != null) {
            thread.setArchived(archived);
        }
        if (systemPromptOverride != null) {
            thread.setSystemPromptOverride(systemPromptOverride);
        }
        if (memoryExtractionEnabled != null) {
            thread.setMemoryExtractionEnabled(memoryExtractionEnabled);
        }

        ChatThread saved = threadRepository.save(thread);

        AuditAction action = Boolean.TRUE.equals(archived)
                ? AuditAction.ARCHIVED : AuditAction.UPDATED;
        auditService.record(AuditEntry.builder(tenantId, action, AuditResourceType.THREAD)
                .actorId(ownerId)
                .resourceId(threadId)
                .build());

        log.info("Thread updated (id={}, tenant={})", threadId, tenantId);
        return saved;
    }

    @Transactional
    public ChatThread archiveThread(String threadId, String tenantId, String ownerId) {
        ChatThread thread = threadRepository.findByIdAndTenantIdAndOwnerId(
                        threadId, tenantId, ownerId)
                .orElseThrow(ThreadNotFoundException::new);

        thread.setArchived(true);
        ChatThread saved = threadRepository.save(thread);

        auditService.record(AuditEntry.builder(tenantId, AuditAction.ARCHIVED,
                        AuditResourceType.THREAD)
                .actorId(ownerId)
                .resourceId(threadId)
                .build());

        log.info("Thread archived (id={}, tenant={})", threadId, tenantId);
        return saved;
    }

    @Transactional(readOnly = true)
    public Page<ChatThread> listArchivedThreads(String tenantId, String ownerId,
                                                 Pageable pageable) {
        Pageable capped = capPageSize(pageable, MAX_PAGE_SIZE, DEFAULT_PAGE_SIZE);
        return threadRepository
                .findAllByTenantIdAndOwnerIdAndArchivedTrueOrderByUpdatedAtDesc(
                        tenantId, ownerId, capped);
    }

    @Transactional
    public String generateShareId(String tenantId, String ownerId, String threadId) {
        return generateShareId(tenantId, ownerId, threadId, null);
    }

    @Transactional
    public String generateShareId(String tenantId, String ownerId, String threadId,
                                  Duration expiresIn) {
        ChatThread thread = threadRepository.findByIdAndTenantIdAndOwnerId(
                        threadId, tenantId, ownerId)
                .orElseThrow(ThreadNotFoundException::new);

        String shareId = UUID.randomUUID().toString();
        thread.setShareId(shareId);
        thread.setShareExpiresAt(expiresIn != null ? Instant.now().plus(expiresIn) : null);
        threadRepository.save(thread);

        auditService.record(AuditEntry.builder(tenantId, AuditAction.THREAD_SHARED,
                        AuditResourceType.THREAD)
                .actorId(ownerId)
                .resourceId(threadId)
                .details("{\"shareId\":\"" + shareId + "\"}")
                .build());

        log.info("Thread shared (id={}, shareId={}, tenant={})",
                threadId, shareId, tenantId);
        return shareId;
    }

    @Transactional
    public void revokeShareId(String tenantId, String ownerId, String threadId) {
        ChatThread thread = threadRepository.findByIdAndTenantIdAndOwnerId(
                        threadId, tenantId, ownerId)
                .orElseThrow(ThreadNotFoundException::new);

        thread.setShareId(null);
        thread.setShareExpiresAt(null);
        threadRepository.save(thread);

        auditService.record(AuditEntry.builder(tenantId,
                        AuditAction.THREAD_SHARE_REVOKED,
                        AuditResourceType.THREAD)
                .actorId(ownerId)
                .resourceId(threadId)
                .build());

        log.info("Thread share revoked (id={}, tenant={})", threadId, tenantId);
    }

    @Transactional(readOnly = true)
    public ChatThread getThreadByShareId(String tenantId, String shareId) {
        ChatThread thread = threadRepository.findByShareIdAndTenantId(shareId, tenantId)
                .orElseThrow(ThreadNotFoundException::new);
        if (thread.getShareExpiresAt() != null
                && Instant.now().isAfter(thread.getShareExpiresAt())) {
            throw new ThreadNotFoundException();
        }
        return thread;
    }

    /**
     * Resolves a shared thread by its globally unique share token without
     * requiring a client-supplied tenant hint.  The tenant identity is derived
     * from the thread itself — safe for anonymous public access in multi-tenant
     * deployments where the caller cannot provide {@code X-Tenant-Id}.
     */
    @Transactional(readOnly = true)
    public ChatThread getThreadByShareIdPublic(String shareId) {
        ChatThread thread = threadRepository.findByShareId(shareId)
                .orElseThrow(ThreadNotFoundException::new);
        if (thread.getShareExpiresAt() != null
                && Instant.now().isAfter(thread.getShareExpiresAt())) {
            throw new ThreadNotFoundException();
        }
        return thread;
    }

    /**
     * Defense-in-depth check: verifies a thread belongs to the given tenant.
     * Throws ThreadNotFoundException if the thread does not exist or belongs
     * to a different tenant.
     */
    @Transactional(readOnly = true)
    public void verifyThreadTenant(String threadId, String tenantId) {
        threadRepository.findByIdAndTenantId(threadId, tenantId)
                .orElseThrow(ThreadNotFoundException::new);
    }

    @Transactional
    public int batchArchive(String tenantId, String ownerId, List<String> threadIds) {
        validateBatchSize(threadIds);
        List<ChatThread> threads = threadRepository
                .findAllByIdInAndTenantIdAndOwnerId(threadIds, tenantId, ownerId);
        for (ChatThread thread : threads) {
            thread.setArchived(true);
        }
        threadRepository.saveAll(threads);

        auditService.record(AuditEntry.builder(tenantId,
                        AuditAction.THREAD_BATCH_ARCHIVED,
                        AuditResourceType.THREAD)
                .actorId(ownerId)
                .details("{\"count\":" + threads.size() + "}")
                .build());

        log.info("Batch archived {} threads (tenant={})", threads.size(), tenantId);
        return threads.size();
    }

    @Transactional
    public int batchUnarchive(String tenantId, String ownerId, List<String> threadIds) {
        validateBatchSize(threadIds);
        List<ChatThread> threads = threadRepository
                .findAllByIdInAndTenantIdAndOwnerId(threadIds, tenantId, ownerId);
        for (ChatThread thread : threads) {
            thread.setArchived(false);
        }
        threadRepository.saveAll(threads);
        int updated = threads.size();

        auditService.record(AuditEntry.builder(tenantId,
                        AuditAction.THREAD_BATCH_UNARCHIVED,
                        AuditResourceType.THREAD)
                .actorId(ownerId)
                .details("{\"count\":" + updated + "}")
                .build());

        log.info("Batch unarchived {} threads (tenant={})", updated, tenantId);
        return updated;
    }

    @Transactional
    public int batchDelete(String tenantId, String ownerId, List<String> threadIds) {
        validateBatchSize(threadIds);
        List<ChatThread> threads = threadRepository
                .findAllByIdInAndTenantIdAndOwnerId(threadIds, tenantId, ownerId);

        List<String> ids = threads.stream().map(ChatThread::getId).toList();
        artifactRepository.deleteAllByThreadIdInAndTenantId(ids, tenantId);
        messageRepository.deleteAllByThreadIdInAndTenantId(ids, tenantId);
        threadRepository.deleteAll(threads);

        auditService.record(AuditEntry.builder(tenantId,
                        AuditAction.THREAD_BATCH_DELETED,
                        AuditResourceType.THREAD)
                .actorId(ownerId)
                .details("{\"count\":" + threads.size() + "}")
                .build());

        log.info("Batch deleted {} threads (tenant={})", threads.size(), tenantId);
        return threads.size();
    }

    @Transactional
    public void permanentDeleteThread(String tenantId, String ownerId, String threadId) {
        ChatThread thread = threadRepository.findByIdAndTenantIdAndOwnerId(
                        threadId, tenantId, ownerId)
                .orElseThrow(ThreadNotFoundException::new);

        artifactRepository.deleteAllByThreadIdAndTenantId(threadId, tenantId);
        messageRepository.deleteAllByThreadIdAndTenantId(threadId, tenantId);
        threadRepository.delete(thread);

        auditService.record(AuditEntry.builder(tenantId,
                        AuditAction.THREAD_PERMANENT_DELETED,
                        AuditResourceType.THREAD)
                .actorId(ownerId)
                .resourceId(threadId)
                .build());

        log.info("Thread permanently deleted (id={}, tenant={})", threadId, tenantId);
    }

    ChatThread getThreadForOwner(String threadId, String tenantId, String ownerId) {
        return threadRepository.findByIdAndTenantIdAndOwnerId(threadId, tenantId, ownerId)
                .orElseThrow(ThreadNotFoundException::new);
    }

    private void validateBatchSize(List<String> ids) {
        if (ids.size() > chatProperties.maxBatchSize()) {
            throw new IllegalArgumentException(
                    "Batch size exceeds maximum of " + chatProperties.maxBatchSize());
        }
    }

    private static Pageable capPageSize(Pageable pageable, int max, int defaultSize) {
        int size = pageable.getPageSize();
        if (size > max) {
            size = defaultSize;
        }
        return PageRequest.of(pageable.getPageNumber(), size);
    }

    private static String escapeJson(String value) {
        if (value == null) return "";
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
