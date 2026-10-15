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

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ThreadService {

    private static final Logger log = LoggerFactory.getLogger(ThreadService.class);
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;

    private final ThreadRepository threadRepository;
    private final AuditService auditService;

    public ThreadService(ThreadRepository threadRepository, AuditService auditService) {
        this.threadRepository = threadRepository;
        this.auditService = auditService;
    }

    @Transactional
    public ChatThread createThread(String tenantId, String ownerId, String title,
                                   String projectId, String modelId,
                                   String systemPromptOverride) {
        ChatThread thread = new ChatThread(tenantId, ownerId, title,
                projectId, modelId, systemPromptOverride);
        ChatThread saved = threadRepository.save(thread);

        auditService.record(AuditEntry.builder(tenantId, AuditAction.CREATED,
                        AuditResourceType.THREAD)
                .actorId(ownerId)
                .resourceId(saved.getId())
                .details("{\"title\":\"" + escapeJson(title) + "\"}")
                .build());

        log.info("Thread created (id={}, owner={}, tenant={})",
                saved.getId(), ownerId, tenantId);
        return saved;
    }

    @Transactional(readOnly = true)
    public Page<ChatThread> listThreads(String tenantId, String ownerId, Pageable pageable) {
        Pageable capped = capPageSize(pageable, MAX_PAGE_SIZE, DEFAULT_PAGE_SIZE);
        return threadRepository
                .findAllByTenantIdAndOwnerIdAndArchivedFalseOrderByUpdatedAtDesc(
                        tenantId, ownerId, capped);
    }

    @Transactional(readOnly = true)
    public ChatThread getThread(String threadId, String tenantId, String ownerId) {
        return threadRepository.findByIdAndTenantIdAndOwnerId(threadId, tenantId, ownerId)
                .orElseThrow(ThreadNotFoundException::new);
    }

    @Transactional
    public ChatThread updateThread(String threadId, String tenantId, String ownerId,
                                   String title, Boolean pinned, Boolean archived,
                                   String systemPromptOverride) {
        ChatThread thread = threadRepository.findByIdAndTenantIdAndOwnerId(
                        threadId, tenantId, ownerId)
                .orElseThrow(ThreadNotFoundException::new);

        if (title != null) {
            thread.setTitle(title);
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

    ChatThread getThreadForOwner(String threadId, String tenantId, String ownerId) {
        return threadRepository.findByIdAndTenantIdAndOwnerId(threadId, tenantId, ownerId)
                .orElseThrow(ThreadNotFoundException::new);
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
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }
}
