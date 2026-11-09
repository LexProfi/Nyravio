/*
 * Nyravio — Open-Source AI Workspace
 * Copyright (c) 2026 Aleksandr Listopad. Developed by EvaCortex Lab.
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.identity.UserRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ProjectAccessPolicyTest {
    @Mock ProjectRepository projects;
    @Mock ProjectMemberRepository members;
    @Mock UserRepository users;
    private ProjectAccessPolicy policy;

    @BeforeEach void setup() {
        policy = new ProjectAccessPolicy(projects, members, users);
    }

    @Test void ownerAlwaysHasAccessWithoutMembershipRow() {
        Project project = new Project("tenant-1", "owner", "My project", "notes");
        when(projects.findByIdAndTenantId(project.getId(), "tenant-1"))
                .thenReturn(Optional.of(project));
        assertThat(policy.canAccess("tenant-1", "owner", project.getId())).isTrue();
    }

    @Test void strangerCannotReadPrivateProject() {
        Project project = new Project("tenant-1", "owner", "My project", "notes");
        when(projects.findByIdAndTenantId(project.getId(), "tenant-1"))
                .thenReturn(Optional.of(project));
        assertThat(policy.canAccess("tenant-1", "stranger", project.getId())).isFalse();
    }

    @Test void activeMemberCanReadProject() {
        Project project = new Project("tenant-1", "owner", "My project", "notes");
        when(projects.findByIdAndTenantId(project.getId(), "tenant-1"))
                .thenReturn(Optional.of(project));
        when(members.existsByProjectIdAndUserId(project.getId(), "member")).thenReturn(true);
        assertThat(policy.canAccess("tenant-1", "member", project.getId())).isTrue();
    }

    @Test void projectCannotBeReadUnderOtherTenant() {
        when(projects.findByIdAndTenantId("project-1", "tenant-2"))
                .thenReturn(Optional.empty());
        assertThat(policy.canAccess("tenant-2", "owner", "project-1")).isFalse();
    }
}
