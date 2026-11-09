/*
 * Nyravio — Open-Source AI Workspace
 * Copyright (c) 2026 Aleksandr Listopad. Developed by EvaCortex Lab.
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.project;

import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.UserRepository;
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
                .map(u -> u.getRole() == Role.ADMIN || u.getRole() == Role.SYSTEM_ADMIN)
                .orElse(false);
    }
}
