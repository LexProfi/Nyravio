/*
 * Nyravio — Open-Source AI Workspace
 * Copyright (c) 2026 Aleksandr Listopad. Developed by EvaCortex Lab.
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.project;

import ai.evacortex.nyravio.identity.UserRepository;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Authoritative tenant-scoped access to project data and project knowledge. */
@Service
public class ProjectAccessPolicy {
    private final ProjectRepository projects;
    private final ProjectMemberRepository members;
    private final UserRepository users;

    public ProjectAccessPolicy(ProjectRepository projects,
                               ProjectMemberRepository members,
                               UserRepository users) {
        this.projects = projects;
        this.members = members;
        this.users = users;
    }

    public record ProjectGrant(String projectId, String userId) {}

    @Transactional(readOnly = true)
    public Set<ProjectGrant> filterAccessible(String tenantId, List<ProjectGrant> grants) {
        var projectIds = grants.stream().map(ProjectGrant::projectId).collect(Collectors.toSet());
        var userIds = grants.stream().map(ProjectGrant::userId).collect(Collectors.toSet());
        var scopedProjects = projects.findAllById(projectIds).stream()
                .filter(p -> tenantId.equals(p.getTenantId()) && !p.isArchived())
                .collect(Collectors.toMap(Project::getId, Function.identity()));
        if (scopedProjects.isEmpty()) {
            return Set.of();
        }
        var memberships = members.findAllByProjectIdInAndUserIdIn(scopedProjects.keySet(), userIds)
                .stream().map(m -> new ProjectGrant(m.getProjectId(), m.getUserId()))
                .collect(Collectors.toSet());
        var enabled = users.findAllById(userIds).stream()
                .filter(u -> tenantId.equals(u.getTenantId()) && u.isEnabled())
                .map(u -> u.getId()).collect(Collectors.toSet());
        return grants.stream().filter(g -> {
            Project project = scopedProjects.get(g.projectId());
            return project != null && enabled.contains(g.userId()) && (g.userId().equals(project.getOwnerId())
                    || memberships.contains(g));
        }).collect(Collectors.toSet());
    }

    /** Serialize the access decision with membership and archival mutations until commit. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void lockForAccessCheck(String tenant, List<String> ids) {
        if (!ids.isEmpty()) projects.findByTenantIdAndIdInOrderById(tenant, ids);
    }

    @Transactional
    public boolean canCreateThread(String tenantId, String userId, String projectId) {
        // Read membership only after serializing with archival and member withdrawal.
        return projectId != null && projects.findByIdAndTenantIdAndArchivedFalse(projectId, tenantId).isPresent()
                && canAccess(tenantId, userId, projectId);
    }

    @Transactional(readOnly = true)
    public boolean isActiveOwner(String tenant, String owner) {
        return users.findById(owner).filter(u -> tenant.equals(u.getTenantId()) && u.isEnabled()).isPresent();
    }

    @Transactional(readOnly = true)
    public boolean canAccess(String tenantId, String userId, String projectId) {
        if (tenantId == null || tenantId.isBlank()
                || userId == null || userId.isBlank()
                || projectId == null || projectId.isBlank()) {
            return false;
        }
        var project = projects.findByIdAndTenantId(projectId, tenantId);
        return project.isPresent() && !project.get().isArchived()
                && (userId.equals(project.get().getOwnerId())
                    || members.existsByProjectIdAndUserId(projectId, userId))
                && users.findById(userId)
                    .filter(u -> tenantId.equals(u.getTenantId()) && u.isEnabled()).isPresent();
    }
}
