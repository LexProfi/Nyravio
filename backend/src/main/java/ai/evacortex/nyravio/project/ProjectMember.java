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

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "project_members", uniqueConstraints = {
        @UniqueConstraint(name = "uq_project_members_project_user",
                columnNames = {"project_id", "user_id"})
})
public class ProjectMember {

    @Id
    @Column(nullable = false, length = 255)
    private String id;

    @Column(name = "project_id", nullable = false, length = 255)
    private String projectId;

    @Column(name = "user_id", nullable = false, length = 255)
    private String userId;

    @Column(name = "role_label", length = 100)
    private String roleLabel;

    @Column(name = "joined_at", nullable = false)
    private Instant joinedAt;

    protected ProjectMember() {}

    public ProjectMember(String projectId, String userId) {
        this.id = UUID.randomUUID().toString();
        this.projectId = projectId;
        this.userId = userId;
        this.roleLabel = "member";
        this.joinedAt = Instant.now();
    }

    @PrePersist
    void onPrePersist() {
        if (joinedAt == null) {
            joinedAt = Instant.now();
        }
    }

    public String getId() { return id; }

    public String getProjectId() { return projectId; }

    public String getUserId() { return userId; }

    public String getRoleLabel() { return roleLabel; }

    public void setRoleLabel(String roleLabel) { this.roleLabel = roleLabel; }

    public Instant getJoinedAt() { return joinedAt; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ProjectMember other)) return false;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return "ProjectMember{id='" + id + "', projectId='" + projectId
                + "', userId='" + userId + "'}";
    }
}
