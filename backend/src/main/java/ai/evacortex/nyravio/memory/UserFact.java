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
package ai.evacortex.nyravio.memory;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "user_facts")
public class UserFact {

    @Id
    @Column(nullable = false, length = 255)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "user_id", nullable = false, length = 255)
    private String userId;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String content;

    @Column(nullable = false, length = 64)
    private String category;

    @Column(name = "conversation_id", length = 255)
    private String conversationId;

    @Column(name = "project_id", length = 255)
    private String projectId;

    @Column
    private Double confidence;

    @Column(nullable = false)
    private boolean forgotten;

    @Column(name = "forgotten_at")
    private Instant forgottenAt;

    @Column(nullable = false, length = 32)
    private String source;

    @Column(name = "last_accessed_at")
    private Instant lastAccessedAt;

    @Column(name = "access_count", nullable = false)
    private int accessCount;

    @Column(columnDefinition = "TEXT")
    private String metadata;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false)
    private long version;

    // ── Provenance fields (V78) ──────────────────────────────────────

    @Column(name = "origin_author", nullable = false, length = 32)
    private String originAuthor = "unknown";

    @Column(name = "extraction_method", nullable = false, length = 32)
    private String extractionMethod = "unknown";

    @Column(name = "last_modified_by", length = 32)
    private String lastModifiedBy;

    @Column(name = "extraction_source_reference", columnDefinition = "TEXT")
    private String extractionSourceReference;

    // ── Source identity fields (V79) ────────────────────────────────────

    @Column(name = "source_message_id", length = 255)
    private String sourceMessageId;

    @Column(name = "source_conversation_id", length = 255)
    private String sourceConversationId;

    @Column(name = "origin_operation_id", length = 64)
    private String originOperationId;

    @Column(name = "forgotten_by", length = 32)
    private String forgottenBy;

    @Column(name = "content_version", nullable = false)
    private int contentVersion = 1;

    @Column(name = "source_message_revision")
    private Integer sourceMessageRevision;

    protected UserFact() {}

    public UserFact(String tenantId, String userId, String content,
                    String category, String conversationId,
                    String projectId, Double confidence) {
        this.id = UUID.randomUUID().toString();
        this.tenantId = tenantId;
        this.userId = userId;
        this.content = content;
        this.category = category;
        this.conversationId = conversationId;
        this.projectId = projectId;
        this.confidence = confidence;
        this.forgotten = false;
        this.source = "ai";
        this.accessCount = 0;
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PrePersist
    void onPrePersist() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (updatedAt == null) {
            updatedAt = createdAt;
        }
    }

    @PreUpdate
    void onPreUpdate() {
        updatedAt = Instant.now();
    }

    public String getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getUserId() {
        return userId;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public String getConversationId() {
        return conversationId;
    }

    public String getProjectId() {
        return projectId;
    }

    public void setProjectId(String projectId) {
        this.projectId = projectId;
    }

    public Double getConfidence() {
        return confidence;
    }

    public boolean isForgotten() {
        return forgotten;
    }

    public void setForgotten(boolean forgotten) {
        this.forgotten = forgotten;
    }

    public Instant getForgottenAt() {
        return forgottenAt;
    }

    public void setForgottenAt(Instant forgottenAt) {
        this.forgottenAt = forgottenAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source != null ? source : "ai";
    }

    public Instant getLastAccessedAt() {
        return lastAccessedAt;
    }

    public void setLastAccessedAt(Instant lastAccessedAt) {
        this.lastAccessedAt = lastAccessedAt;
    }

    public int getAccessCount() {
        return accessCount;
    }

    public void setAccessCount(int accessCount) {
        this.accessCount = accessCount;
    }

    public String getMetadata() {
        return metadata;
    }

    public void setMetadata(String metadata) {
        this.metadata = metadata;
    }

    public long getVersion() {
        return version;
    }

    // ── Provenance accessors ─────────────────────────────────────────

    public String getOriginAuthor() {
        return originAuthor;
    }

    public void setOriginAuthor(String originAuthor) {
        this.originAuthor = originAuthor;
    }

    public String getExtractionMethod() {
        return extractionMethod;
    }

    public void setExtractionMethod(String extractionMethod) {
        this.extractionMethod = extractionMethod;
    }

    public String getLastModifiedBy() {
        return lastModifiedBy;
    }

    public void setLastModifiedBy(String lastModifiedBy) {
        this.lastModifiedBy = lastModifiedBy;
    }

    public String getExtractionSourceReference() {
        return extractionSourceReference;
    }

    public void setExtractionSourceReference(String extractionSourceReference) {
        this.extractionSourceReference = extractionSourceReference;
    }

    // ── Source identity accessors (V79) ─────────────────────────────────

    public String getSourceMessageId() {
        return sourceMessageId;
    }

    public void setSourceMessageId(String sourceMessageId) {
        this.sourceMessageId = sourceMessageId;
    }

    public String getSourceConversationId() {
        return sourceConversationId;
    }

    public void setSourceConversationId(String sourceConversationId) {
        this.sourceConversationId = sourceConversationId;
    }

    public String getOriginOperationId() {
        return originOperationId;
    }

    public void setOriginOperationId(String originOperationId) {
        this.originOperationId = originOperationId;
    }

    public String getForgottenBy() {
        return forgottenBy;
    }

    public void setForgottenBy(String forgottenBy) {
        this.forgottenBy = forgottenBy;
    }

    public int getContentVersion() {
        return contentVersion;
    }

    public void setContentVersion(int contentVersion) {
        this.contentVersion = contentVersion;
    }

    public Integer getSourceMessageRevision() {
        return sourceMessageRevision;
    }

    public void setSourceMessageRevision(Integer sourceMessageRevision) {
        this.sourceMessageRevision = sourceMessageRevision;
    }

    // ── Domain mutation methods ──────────────────────────────────────

    /**
     * Soft-deletes this fact, recording who performed the action.
     */
    public void forget(ActorType actor) {
        this.forgotten = true;
        this.forgottenAt = Instant.now();
        this.forgottenBy = actor.toStorageValue();
    }

    /**
     * Updates the fact content, incrementing the semantic content version
     * and recording who made the change. No-op if content is unchanged.
     *
     * @return {@code true} if content actually changed
     */
    public boolean updateContent(String newContent, ActorType modifiedBy) {
        if (this.content.equals(newContent)) {
            return false;
        }
        this.content = newContent;
        this.contentVersion++;
        this.lastModifiedBy = modifiedBy.toStorageValue();
        return true;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof UserFact other)) return false;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }
}
