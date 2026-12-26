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
package ai.evacortex.nyravio.artifact;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "artifacts")
public class Artifact {

    @Id
    @Column(nullable = false, length = 36)
    private String id;

    @NotNull
    @Column(name = "thread_id", nullable = false, length = 255)
    private String threadId;

    @NotNull
    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "message_id", length = 255)
    private String messageId;

    @NotNull
    @Column(name = "artifact_id", nullable = false, length = 255)
    private String artifactId;

    @Column(name = "model_identifier", nullable = false, length = 255)
    private String modelIdentifier;

    @NotNull
    @Column(nullable = false, length = 64)
    private String type;

    @Column(length = 500)
    private String title;

    @Column(length = 64)
    private String language;

    @Column(nullable = false)
    private int version;

    @Column(columnDefinition = "TEXT")
    private String content;

    @NotNull
    @Column(name = "created_by", nullable = false, length = 255)
    private String createdBy;

    @NotNull
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @NotNull
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Artifact() {}

    public Artifact(String threadId, String tenantId, String artifactId, String type, String createdBy) {
        this.id = UUID.randomUUID().toString();
        this.threadId = threadId;
        this.tenantId = tenantId;
        this.artifactId = artifactId;
        this.modelIdentifier = artifactId;
        this.type = type;
        this.createdBy = createdBy;
        this.version = 1;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    @PrePersist
    void onPrePersist() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
        if (this.updatedAt == null) {
            this.updatedAt = this.createdAt;
        }
    }

    @PreUpdate
    void onPreUpdate() {
        this.updatedAt = Instant.now();
    }

    public String getId() { return id; }
    public String getThreadId() { return threadId; }
    public String getTenantId() { return tenantId; }

    public String getMessageId() { return messageId; }
    public void setMessageId(String messageId) { this.messageId = messageId; }

    public String getModelIdentifier() { return modelIdentifier; }
    void setModelIdentifier(String identifier) { this.modelIdentifier = identifier; }
    public String getArtifactId() { return artifactId; }

    public String getType() { return type; }
    public void setType(String type) { this.type = type; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getLanguage() { return language; }
    public void setLanguage(String language) { this.language = language; }

    public int getVersion() { return version; }
    public void setVersion(int version) { this.version = version; }

    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }

    public String getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Artifact other)) return false;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return "Artifact{id='" + id + "', artifactId='" + artifactId
                + "', threadId='" + threadId + "', tenantId='" + tenantId
                + "', type='" + type + "', version=" + version + "}";
    }
}
