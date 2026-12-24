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
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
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

    @Column(name = "single_value_key", length = 96)
    private String singleValueKey;

    @Column(name = "persistent_preference", nullable = false)
    private boolean persistentPreference;

    public boolean isPersistentPreference() { return persistentPreference; }
    void setPersistentPreference(boolean enabled) { persistentPreference = enabled; }

    public String getSingleValueKey() { return singleValueKey; }

    void setSingleValueKey(String key) {
        singleValueKey = key == null || key.isBlank() ? null : key.strip();
    }

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "index_attempt_at", insertable = false, updatable = false)
    private Instant indexAttemptAt;

    Instant repairOrder() {
        return indexAttemptAt == null ? createdAt : indexAttemptAt;
    }

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    // --- Provenance and versioning fields (V77) ---

    @Column(nullable = false)
    private int version;

    @Enumerated(EnumType.STRING)
    @Column(name = "origin_author", nullable = false, length = 16)
    private OriginAuthor originAuthor;

    @Enumerated(EnumType.STRING)
    @Column(name = "extraction_method", nullable = false, length = 32)
    private ExtractionMethod extractionMethod;

    @Enumerated(EnumType.STRING)
    @Column(name = "last_modified_by", nullable = false, length = 16)
    private ActorType lastModifiedBy;

    @Enumerated(EnumType.STRING)
    @Column(name = "forgotten_by", length = 16)
    private ActorType forgottenBy;

    @Column(name = "source_conversation_id", length = 255)
    private String sourceConversationId;

    @Column(name = "source_message_id", length = 255)
    private String sourceMessageId;

    @Column(name = "source_message_revision")
    private Integer sourceMessageRevision;

    @Column(name = "operation_id", length = 128)
    private String operationId;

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
        this.version = 1;
        this.originAuthor = OriginAuthor.UNKNOWN;
        this.extractionMethod = ExtractionMethod.UNKNOWN;
        this.lastModifiedBy = ActorType.USER;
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

    // --- Provenance-aware factory ---

    /** Creates a fact with full provenance. */
    public static UserFact withProvenance(String tenantId, String userId,
                                           String content, String category,
                                           String conversationId, String projectId,
                                           Double confidence,
                                           OriginAuthor originAuthor,
                                           ExtractionMethod extractionMethod,
                                           ActorType lastModifiedBy,
                                           String sourceConversationId,
                                           String sourceMessageId,
                                           Integer sourceMessageRevision) {
        UserFact fact = new UserFact(tenantId, userId, content, category,
                conversationId, projectId, confidence);
        fact.originAuthor = originAuthor;
        fact.extractionMethod = extractionMethod;
        fact.lastModifiedBy = lastModifiedBy;
        fact.sourceConversationId = sourceConversationId;
        fact.sourceMessageId = sourceMessageId;
        fact.sourceMessageRevision = sourceMessageRevision;
        // Derive source from provenance for backward compatibility
        fact.source = deriveSource(extractionMethod, lastModifiedBy);
        return fact;
    }

    private static String deriveSource(ExtractionMethod method, ActorType modifier) {
        return switch (method) {
            case TOOL_EXTRACTION -> "ai";
            case USER_DIRECT -> "manual";
            case IMPORT -> "import";
            case CORRECTION -> "ai";
            case UNKNOWN -> "ai";
        };
    }

    public void incrementVersion() {
        this.version++;
    }

    // --- Getters ---

    public String getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getUserId() { return userId; }
    public String getContent() { return content; }
    public String getCategory() { return category; }
    public String getConversationId() { return conversationId; }
    public String getProjectId() { return projectId; }
    public Double getConfidence() { return confidence; }
    public boolean isForgotten() { return forgotten; }
    public Instant getForgottenAt() { return forgottenAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public String getSource() { return source; }
    public Instant getLastAccessedAt() { return lastAccessedAt; }
    public int getAccessCount() { return accessCount; }
    public String getMetadata() { return metadata; }
    public int getVersion() { return version; }
    public OriginAuthor getOriginAuthor() { return originAuthor; }
    public ExtractionMethod getExtractionMethod() { return extractionMethod; }
    public ActorType getLastModifiedBy() { return lastModifiedBy; }
    public ActorType getForgottenBy() { return forgottenBy; }
    public String getSourceConversationId() { return sourceConversationId; }
    public String getSourceMessageId() { return sourceMessageId; }
    public Integer getSourceMessageRevision() { return sourceMessageRevision; }
    public String getOperationId() { return operationId; }

    // --- Setters ---

    public void setContent(String content) { this.content = content; }
    public void setCategory(String category) { this.category = category; }

    public void setForgotten(boolean forgotten) { this.forgotten = forgotten; }
    public void setForgottenAt(Instant forgottenAt) { this.forgottenAt = forgottenAt; }
    public void setForgottenBy(ActorType forgottenBy) { this.forgottenBy = forgottenBy; }

    public void setSource(String source) { this.source = source != null ? source : "ai"; }

    public void setLastAccessedAt(Instant lastAccessedAt) { this.lastAccessedAt = lastAccessedAt; }
    public void setAccessCount(int accessCount) { this.accessCount = accessCount; }
    public void setMetadata(String metadata) { this.metadata = metadata; }

    public void setLastModifiedBy(ActorType lastModifiedBy) { this.lastModifiedBy = lastModifiedBy; }
    public void setProjectId(String projectId) { this.projectId = projectId; }
    public void setOperationId(String operationId) { this.operationId = operationId; }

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

    /** Attribution of the current wording, independent of the original author. */
    public String provenance() {
        if (lastModifiedBy == ActorType.USER && "user_corrected".equals(source))
            return "user correction";
        if (extractionMethod == ExtractionMethod.IMPORT) return "imported, unconfirmed";
        if (extractionMethod == ExtractionMethod.USER_DIRECT && lastModifiedBy == ActorType.USER)
            return "manual";
        if (originAuthor == OriginAuthor.ASSISTANT) return "inferred, unconfirmed";
        if (originAuthor == OriginAuthor.USER && extractionMethod == ExtractionMethod.CORRECTION)
            return "user statement, correction";
        if (originAuthor == OriginAuthor.USER && extractionMethod == ExtractionMethod.TOOL_EXTRACTION)
            return "user statement";
        return "unknown, unconfirmed";
    }
}
