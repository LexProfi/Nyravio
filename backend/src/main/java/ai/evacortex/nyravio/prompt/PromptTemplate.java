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
package ai.evacortex.nyravio.prompt;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "prompts")
public class PromptTemplate {

    @Id
    @Column(nullable = false, length = 36)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "owner_id", nullable = false, length = 255)
    private String ownerId;

    @Column(nullable = false, length = 120)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "system_component", columnDefinition = "TEXT")
    private String systemComponent;

    @Column(name = "user_component", columnDefinition = "TEXT")
    private String userComponent;

    @Column(length = 60)
    private String category;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PromptVisibility visibility;

    @Column(name = "project_id", length = 255)
    private String projectId;

    @Column(nullable = false)
    private boolean featured;

    @Column(name = "featured_position")
    private Integer featuredPosition;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String variables;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PromptTemplate() {}

    public PromptTemplate(String tenantId, String ownerId, String title,
                          String systemComponent, String userComponent,
                          String category, PromptVisibility visibility,
                          String projectId) {
        this.id = UUID.randomUUID().toString();
        this.tenantId = tenantId;
        this.ownerId = ownerId;
        this.title = title;
        this.systemComponent = systemComponent;
        this.userComponent = userComponent;
        this.category = category;
        this.visibility = visibility != null ? visibility : PromptVisibility.PRIVATE;
        this.projectId = projectId;
        this.featured = false;
        this.variables = "[]";
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PrePersist
    void prePersist() {
        if (id == null) {
            id = UUID.randomUUID().toString();
        }
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        if (updatedAt == null) {
            updatedAt = now;
        }
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = Instant.now();
    }

    public String getId() { return id; }

    public String getTenantId() { return tenantId; }

    public String getOwnerId() { return ownerId; }

    public String getTitle() { return title; }

    public void setTitle(String title) { this.title = title; }

    public String getDescription() { return description; }

    public void setDescription(String description) { this.description = description; }

    public String getSystemComponent() { return systemComponent; }

    public void setSystemComponent(String systemComponent) { this.systemComponent = systemComponent; }

    public String getUserComponent() { return userComponent; }

    public void setUserComponent(String userComponent) { this.userComponent = userComponent; }

    public String getCategory() { return category; }

    public void setCategory(String category) { this.category = category; }

    public PromptVisibility getVisibility() { return visibility; }

    public void setVisibility(PromptVisibility visibility) { this.visibility = visibility; }

    public String getProjectId() { return projectId; }

    public void setProjectId(String projectId) { this.projectId = projectId; }

    public boolean isFeatured() { return featured; }

    public void setFeatured(boolean featured) { this.featured = featured; }

    public Integer getFeaturedPosition() { return featuredPosition; }

    public void setFeaturedPosition(Integer featuredPosition) { this.featuredPosition = featuredPosition; }

    public String getVariables() { return variables; }

    public void setVariables(String variables) { this.variables = variables; }

    public Instant getCreatedAt() { return createdAt; }

    public Instant getUpdatedAt() { return updatedAt; }
}
