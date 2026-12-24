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

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@org.hibernate.annotations.DynamicUpdate
@Table(name = "chat_threads")
public class ChatThread {

    @Id
    @Column(nullable = false, length = 255)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "owner_id", nullable = false, length = 255)
    private String ownerId;

    @Column(name = "project_id", length = 255)
    private String projectId;

    @Column(length = 500)
    private String title;

    enum TitleOrigin { LOCAL, LOCAL_FINAL, GENERATED, MANUAL }

    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    @Column(name = "title_origin", length = 16)
    private TitleOrigin titleOrigin;

    @Column(nullable = false)
    private boolean pinned;

    @Column(nullable = false)
    private boolean archived;

    @Column(name = "model_id", length = 255)
    private String modelId;

    @Column(name = "share_id", length = 255, unique = true)
    private String shareId;

    @Column(name = "share_expires_at")
    private Instant shareExpiresAt;

    @Column(name = "system_prompt_override", columnDefinition = "TEXT")
    private String systemPromptOverride;

    @Column(columnDefinition = "TEXT")
    private String metadata;

    @Column(name = "memory_extraction_enabled", nullable = false)
    private boolean memoryExtractionEnabled;

    @Column(name = "active_head_message_id", length = 255)
    private String activeHeadMessageId;

    @Column(name = "unread_answer_id", length = 255)
    private String unreadAnswerId;

    @Column(name = "read_revision", nullable = false)
    private long readRevision;

    public String getUnreadAnswerId() { return unreadAnswerId; }
    public long getReadRevision() { return readRevision; }

    void changeUnreadAnswer(String id) {
        unreadAnswerId = id;
        readRevision++;
    }

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ChatThread() {}

    public ChatThread(String tenantId, String ownerId, String title,
                      String projectId, String modelId, String systemPromptOverride) {
        this.id = UUID.randomUUID().toString();
        this.tenantId = tenantId;
        this.ownerId = ownerId;
        if (title != null && !title.isBlank()) setTitle(title);
        this.projectId = projectId;
        this.modelId = modelId;
        this.systemPromptOverride = systemPromptOverride;
        this.pinned = false;
        this.archived = false;
        this.memoryExtractionEnabled = true;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    static ChatThread firstTurn(String id, String tenantId, String ownerId, String projectId) {
        if (!UUID.fromString(id).toString().equals(id)) {
            throw new IllegalArgumentException("Invalid draft ID");
        }
        ChatThread thread = new ChatThread(tenantId, ownerId, null, projectId, null, null);
        thread.id = id;
        return thread;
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
    public String getTenantId() { return tenantId; }
    public String getOwnerId() { return ownerId; }

    public String getProjectId() { return projectId; }
    public void setProjectId(String projectId) { this.projectId = projectId; }

    public String getTitle() { return title; }
    public void setTitle(String title) {
        this.title = title;
        titleOrigin = TitleOrigin.MANUAL;
    }

    public boolean canGenerateTitle() {
        return titleOrigin == null || titleOrigin == TitleOrigin.LOCAL;
    }

    boolean initializeTitle(String content) {
        if (titleOrigin != null || activeHeadMessageId != null) return false;
        title = LocalTitle.from(content);
        if (title == null) return false;
        titleOrigin = TitleOrigin.LOCAL;
        return true;
    }

    boolean claimTitleGeneration() {
        if (!canGenerateTitle()) return false;
        // The local title remains final even if the worker exits without a result.
        titleOrigin = TitleOrigin.LOCAL_FINAL;
        return true;
    }

    boolean acceptGeneratedTitle(String value) {
        if (titleOrigin != TitleOrigin.LOCAL_FINAL || value == null || value.isBlank()) return false;
        title = value;
        titleOrigin = TitleOrigin.GENERATED;
        return true;
    }

    public boolean isPinned() { return pinned; }
    public void setPinned(boolean pinned) { this.pinned = pinned; }

    public boolean isArchived() { return archived; }
    public void setArchived(boolean archived) { this.archived = archived; }

    public String getModelId() { return modelId; }
    public void setModelId(String modelId) { this.modelId = modelId; }

    public String getShareId() { return shareId; }
    public void setShareId(String shareId) { this.shareId = shareId; }

    public Instant getShareExpiresAt() { return shareExpiresAt; }
    public void setShareExpiresAt(Instant shareExpiresAt) { this.shareExpiresAt = shareExpiresAt; }

    public String getSystemPromptOverride() { return systemPromptOverride; }
    public void setSystemPromptOverride(String systemPromptOverride) {
        this.systemPromptOverride = systemPromptOverride;
    }

    public String getMetadata() { return metadata; }
    public void setMetadata(String metadata) { this.metadata = metadata; }

    public boolean isMemoryExtractionEnabled() { return memoryExtractionEnabled; }
    public void setMemoryExtractionEnabled(boolean memoryExtractionEnabled) {
        this.memoryExtractionEnabled = memoryExtractionEnabled;
    }

    public String getActiveHeadMessageId() { return activeHeadMessageId; }
    public void setActiveHeadMessageId(String activeHeadMessageId) {
        this.activeHeadMessageId = activeHeadMessageId;
    }

    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ChatThread other)) return false;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return "ChatThread{id='" + id + "', tenantId='" + tenantId
                + "', ownerId='" + ownerId + "'}";
    }
}
