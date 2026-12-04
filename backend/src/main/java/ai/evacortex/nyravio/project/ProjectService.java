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

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.chat.ThreadRepository;
import ai.evacortex.nyravio.corpus.CorpusRepository;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.memory.UserFactRepository;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProjectService {

    private static final Logger log = LoggerFactory.getLogger(ProjectService.class);
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;

    private final ProjectRepository projectRepository;
    private final ProjectMemberRepository memberRepository;
    private final UserRepository userRepository;
    private final ThreadRepository threadRepository;
    private final CorpusRepository corpusRepository;
    private final UserFactRepository userFactRepository;
    private final AuditService auditService;

    public ProjectService(ProjectRepository projectRepository,
                          ProjectMemberRepository memberRepository,
                          UserRepository userRepository,
                          ThreadRepository threadRepository,
                          CorpusRepository corpusRepository,
                          UserFactRepository userFactRepository,
                          AuditService auditService) {
        this.projectRepository = projectRepository;
        this.memberRepository = memberRepository;
        this.userRepository = userRepository;
        this.threadRepository = threadRepository;
        this.corpusRepository = corpusRepository;
        this.userFactRepository = userFactRepository;
        this.auditService = auditService;
    }

    @Transactional
    public Project createProject(String tenantId, String ownerId, String name,
                                 String description, String systemPrompt) {
        var project = new Project(tenantId, ownerId, name, description);
        if (systemPrompt != null) {
            project.setSystemPrompt(systemPrompt.isBlank() ? null : systemPrompt);
        }
        projectRepository.save(project);
        log.info("Project created: id={}, tenant={}", project.getId(), tenantId);
        auditService.record(AuditEntry.builder(tenantId, AuditAction.CREATED, AuditResourceType.PROJECT)
                .actorId(ownerId)
                .resourceId(project.getId())
                .details("{\"name\":\"" + escapeJson(name) + "\"}")
                .build());
        return project;
    }

    @Transactional(readOnly = true)
    public Project getProject(String id, String tenantId, String userId, Role role) {
        Project project = requireProject(id, tenantId);
        if (isAdmin(role)) {
            return project;
        }
        if (!hasAccess(project, userId)) {
            throw new ProjectNotFoundException();
        }
        return project;
    }

    @Transactional(readOnly = true)
    public Page<Project> listProjects(String tenantId, String userId, Pageable pageable) {
        Pageable capped = capPageSize(pageable);
        return projectRepository.findAccessibleProjects(tenantId, userId, capped);
    }

    @Transactional
    public Project updateProject(String id, String tenantId, String userId,
                                 String name, String description, String settings,
                                 String systemPrompt) {
        Project project = requireProject(id, tenantId);
        requireOwner(project, userId);
        if (name != null && !name.isBlank()) {
            project.setName(name);
        }
        if (description != null) {
            project.setDescription(description);
        }
        if (settings != null) {
            project.setSettings(settings);
        }
        if (systemPrompt != null) {
            project.setSystemPrompt(systemPrompt.isBlank() ? null : systemPrompt);
        }
        projectRepository.save(project);
        log.info("Project updated: id={}, tenant={}", id, tenantId);
        auditService.record(AuditEntry.builder(tenantId, AuditAction.UPDATED, AuditResourceType.PROJECT)
                .actorId(userId)
                .resourceId(id)
                .build());
        return project;
    }

    @Transactional
    public Project archiveProject(String id, String tenantId, String userId) {
        Project project = requireProject(id, tenantId);
        requireOwner(project, userId);
        if (project.isArchived()) {
            return project;
        }
        project.setArchived(true);
        projectRepository.save(project);
        log.info("Project archived: id={}, tenant={}", id, tenantId);
        auditService.record(AuditEntry.builder(tenantId, AuditAction.ARCHIVED, AuditResourceType.PROJECT)
                .actorId(userId)
                .resourceId(id)
                .build());
        return project;
    }

    @Transactional
    public void deleteProject(String id, String tenantId, String actorId, Role role) {
        Project project = requireProject(id, tenantId);
        requireAdmin(role);
        threadRepository.clearProjectId(id, tenantId);
        corpusRepository.reclaimProjectCorpora(id);
        userFactRepository.forgetByProjectId(id, tenantId);
        memberRepository.deleteAllByProjectId(id);
        projectRepository.delete(project);
        log.info("Project hard-deleted: id={}, tenant={}, actor={}", id, tenantId, actorId);
        auditService.record(AuditEntry.builder(tenantId, AuditAction.DELETED, AuditResourceType.PROJECT)
                .actorId(actorId)
                .resourceId(id)
                .details("{\"name\":\"" + escapeJson(project.getName()) + "\"}")
                .build());
    }

    @Transactional
    public ProjectMember addMember(String projectId, String tenantId,
                                   String actorId, String targetUserId) {
        Project project = requireProject(projectId, tenantId);
        requireOwner(project, actorId);

        if (project.getOwnerId().equals(targetUserId)) {
            throw new IllegalArgumentException("Owner is already an implicit member");
        }

        boolean userInTenant = userRepository.findById(targetUserId)
                .filter(u -> u.getTenantId().equals(tenantId))
                .isPresent();
        if (!userInTenant) {
            throw new IllegalArgumentException("User not found");
        }

        if (memberRepository.existsByProjectIdAndUserId(projectId, targetUserId)) {
            return memberRepository.findByProjectIdAndUserId(projectId, targetUserId).orElseThrow();
        }

        var member = new ProjectMember(projectId, targetUserId);
        try {
            memberRepository.save(member);
        } catch (DataIntegrityViolationException e) {
            return memberRepository.findByProjectIdAndUserId(projectId, targetUserId).orElseThrow();
        }

        log.info("Member added to project: projectId={}, userId={}, tenant={}",
                projectId, targetUserId, tenantId);
        auditService.record(AuditEntry.builder(tenantId, AuditAction.ASSIGNED, AuditResourceType.PROJECT)
                .actorId(actorId)
                .resourceId(projectId)
                .details("{\"userId\":\"" + escapeJson(targetUserId) + "\"}")
                .build());
        return member;
    }

    @Transactional
    public void removeMember(String projectId, String tenantId,
                             String actorId, String targetUserId) {
        Project project = requireProject(projectId, tenantId);

        boolean isOwner = project.getOwnerId().equals(actorId);
        boolean isSelfRemove = actorId.equals(targetUserId);
        if (!isOwner && !isSelfRemove) {
            throw new ProjectNotFoundException();
        }

        if (project.getOwnerId().equals(targetUserId)) {
            throw new IllegalArgumentException("Cannot remove the project owner");
        }

        ProjectMember member = memberRepository.findByProjectIdAndUserId(projectId, targetUserId)
                .orElseThrow(ProjectNotFoundException::new);
        memberRepository.delete(member);

        log.info("Member removed from project: projectId={}, userId={}, tenant={}",
                projectId, targetUserId, tenantId);
        auditService.record(AuditEntry.builder(tenantId, AuditAction.REVOKED, AuditResourceType.PROJECT)
                .actorId(actorId)
                .resourceId(projectId)
                .details("{\"userId\":\"" + escapeJson(targetUserId) + "\"}")
                .build());
    }

    @Transactional(readOnly = true)
    public List<ProjectMember> listMembers(String projectId, String tenantId,
                                           String userId, Role role) {
        Project project = requireProject(projectId, tenantId);
        if (!isAdmin(role) && !hasAccess(project, userId)) {
            throw new ProjectNotFoundException();
        }
        return memberRepository.findAllByProjectId(projectId, PageRequest.of(0, 10_000));
    }

    @Transactional(readOnly = true)
    public long countMembers(String projectId) {
        return memberRepository.countByProjectId(projectId);
    }

    private Project requireProject(String id, String tenantId) {
        return projectRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(ProjectNotFoundException::new);
    }

    private void requireOwner(Project project, String userId) {
        if (!project.getOwnerId().equals(userId)) {
            throw new ProjectNotFoundException();
        }
    }

    private static void requireAdmin(Role role) {
        if (!isAdmin(role)) {
            throw new ProjectNotFoundException();
        }
    }

    private boolean hasAccess(Project project, String userId) {
        return project.getOwnerId().equals(userId)
                || memberRepository.existsByProjectIdAndUserId(project.getId(), userId);
    }

    private static boolean isAdmin(Role role) {
        return role == Role.ADMIN || role == Role.SYSTEM_ADMIN;
    }

    private static Pageable capPageSize(Pageable pageable) {
        int size = pageable.getPageSize();
        if (size <= 0) {
            size = DEFAULT_PAGE_SIZE;
        } else if (size > MAX_PAGE_SIZE) {
            size = MAX_PAGE_SIZE;
        }
        return PageRequest.of(pageable.getPageNumber(), size, pageable.getSort());
    }

    private static String escapeJson(String value) {
        if (value == null) return "";
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format(java.util.Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
