/*
 * Nyravio — Open-Source AI Workspace
 * Copyright (c) 2026 Aleksandr Listopad. Developed by EvaCortex Lab.
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.project;

import ai.evacortex.nyravio.identity.Role;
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
                .filter(p -> tenantId.equals(p.getTenantId()))
                .collect(Collectors.toMap(Project::getId, Function.identity()));
        if (scopedProjects.isEmpty()) {
            return Set.of();
        }
        var memberships = members.findAllByProjectIdInAndUserIdIn(scopedProjects.keySet(), userIds)
                .stream().map(m -> new ProjectGrant(m.getProjectId(), m.getUserId()))
                .collect(Collectors.toSet());
        var admins = users.findAllById(userIds).stream()
                .filter(u -> tenantId.equals(u.getTenantId()) && isAdmin(u.getRole()))
                .map(u -> u.getId()).collect(Collectors.toSet());
        return grants.stream().filter(g -> {
            Project project = scopedProjects.get(g.projectId());
            return project != null && (g.userId().equals(project.getOwnerId())
                    || memberships.contains(g) || admins.contains(g.userId()));
        }).collect(Collectors.toSet());
    }

    private static boolean isAdmin(Role role) {
        return role == Role.ADMIN || role == Role.SYSTEM_ADMIN;
    }

    @Transactional
    public boolean canCreateThread(String tenantId, String userId, String projectId) {
        return canAccess(tenantId, userId, projectId)
                && projects.findByIdAndTenantIdAndArchivedFalse(projectId, tenantId).isPresent();
    }

    @Transactional(readOnly = true)
    public boolean canAccess(String tenantId, String userId, String projectId) {
        if (tenantId == null || tenantId.isBlank()
                || userId == null || userId.isBlank()
                || projectId == null || projectId.isBlank()) {
            return false;
        }
        var project = projects.findByIdAndTenantId(projectId, tenantId);
        if (project.isEmpty()) {
            return false;
        }
        if (userId.equals(project.get().getOwnerId())) {
            return true;
        }
        if (members.existsByProjectIdAndUserId(projectId, userId)) {
            return true;
        }
        return users.findById(userId)
                .filter(u -> tenantId.equals(u.getTenantId()))
                .map(u -> isAdmin(u.getRole()))
                .orElse(false);
    }
}
