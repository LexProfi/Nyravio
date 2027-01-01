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
package ai.evacortex.nyravio.imagegen;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "generated_images")
public class GeneratedImage {

    @Id
    @Column(nullable = false, length = 36)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "thread_id", nullable = false, length = 255)
    private String threadId;

    @Column(name = "message_id", length = 255)
    private String messageId;

    @Column(name = "user_id", nullable = false, length = 255)
    private String userId;

    @Column(name = "storage_reference", nullable = false, length = 500)
    private String storageReference;

    @Column(name = "generation_prompt", nullable = false,
            columnDefinition = "TEXT")
    private String generationPrompt;

    @Column(name = "revised_prompt", columnDefinition = "TEXT")
    private String revisedPrompt;

    @Column(name = "provider_id", nullable = false, length = 128)
    private String providerId;

    @Column(name = "requested_width")
    private Integer requestedWidth;

    @Column(name = "requested_height")
    private Integer requestedHeight;

    @Column(name = "actual_width")
    private Integer actualWidth;

    @Column(name = "actual_height")
    private Integer actualHeight;

    @Column(name = "quality_tier", length = 32)
    private String qualityTier;

    @Column(name = "style_hint", length = 32)
    private String styleHint;

    @Column(name = "mime_type", length = 64)
    private String mimeType;

    @Column(name = "byte_size")
    private Long byteSize;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "source_metadata")
    private String sourceMetadata;

    @Column(name = "dispatch_id")
    private String dispatchId;

    String sourceMetadata() { return sourceMetadata; }

    void bind(String dispatch, String metadata) {
        dispatchId = dispatch;
        sourceMetadata = metadata;
    }

    protected GeneratedImage() {}

    public GeneratedImage(String tenantId, String threadId, String userId,
                          String storageReference, String generationPrompt,
                          String providerId) {
        this.id = UUID.randomUUID().toString();
        this.tenantId = tenantId;
        this.threadId = threadId;
        this.userId = userId;
        this.storageReference = storageReference;
        this.generationPrompt = generationPrompt;
        this.providerId = providerId;
        this.createdAt = Instant.now();
    }

    @PrePersist
    void onPrePersist() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }

    public String getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getThreadId() { return threadId; }

    public String getMessageId() { return messageId; }
    public void setMessageId(String messageId) {
        this.messageId = messageId;
    }

    public String getUserId() { return userId; }
    public String getStorageReference() { return storageReference; }
    public String getGenerationPrompt() { return generationPrompt; }

    public String getRevisedPrompt() { return revisedPrompt; }
    public void setRevisedPrompt(String revisedPrompt) {
        this.revisedPrompt = revisedPrompt;
    }

    public String getProviderId() { return providerId; }

    public Integer getRequestedWidth() { return requestedWidth; }
    public void setRequestedWidth(Integer requestedWidth) {
        this.requestedWidth = requestedWidth;
    }

    public Integer getRequestedHeight() { return requestedHeight; }
    public void setRequestedHeight(Integer requestedHeight) {
        this.requestedHeight = requestedHeight;
    }

    public Integer getActualWidth() { return actualWidth; }
    public void setActualWidth(Integer actualWidth) {
        this.actualWidth = actualWidth;
    }

    public Integer getActualHeight() { return actualHeight; }
    public void setActualHeight(Integer actualHeight) {
        this.actualHeight = actualHeight;
    }

    public String getQualityTier() { return qualityTier; }
    public void setQualityTier(String qualityTier) {
        this.qualityTier = qualityTier;
    }

    public String getStyleHint() { return styleHint; }
    public void setStyleHint(String styleHint) {
        this.styleHint = styleHint;
    }

    public String getMimeType() { return mimeType; }
    public void setMimeType(String mimeType) {
        this.mimeType = mimeType;
    }

    public Long getByteSize() { return byteSize; }
    public void setByteSize(Long byteSize) {
        this.byteSize = byteSize;
    }

    public Instant getCreatedAt() { return createdAt; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof GeneratedImage other)) return false;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return "GeneratedImage{id='" + id + "', tenantId='" + tenantId
                + "', providerId='" + providerId + "'}";
    }
}
