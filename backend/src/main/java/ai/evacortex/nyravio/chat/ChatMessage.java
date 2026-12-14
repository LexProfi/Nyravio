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
import org.hibernate.annotations.JdbcType;
import ai.evacortex.nyravio.corpus.DocumentChunk;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "chat_messages")
public class ChatMessage {

    @Id
    @Column(nullable = false, length = 255)
    private String id;

    @Column(name = "thread_id", nullable = false, length = 255)
    private String threadId;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private MessageRole role;

    @Column(columnDefinition = "TEXT")
    private String content;

    @Column(name = "content_type", nullable = false, length = 64)
    private String contentType;

    @Column(name = "tool_calls", columnDefinition = "TEXT")
    private String toolCalls;

    @Column(name = "tool_call_id", length = 255)
    private String toolCallId;

    @Column(name = "parent_message_id", length = 255)
    private String parentMessageId;

    @Column(name = "token_count")
    private Integer tokenCount;

    @Column(name = "model_id", length = 255)
    private String modelId;

    @Column(name = "finish_reason", length = 64)
    private String finishReason;

    @Column(columnDefinition = "TEXT")
    private String metadata;

    @Column(name = "active_generation", nullable = false)
    private boolean activeGeneration;

    @Column(nullable = false)
    private boolean truncated;

    @Column(nullable = false)
    private boolean edited;

    @Column(name = "edit_count", nullable = false)
    private int editCount;

    @JdbcType(DocumentChunk.EmbeddingJdbcType.class)
    @Column(name = "embedding", columnDefinition = "TEXT")
    private String embedding;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected ChatMessage() {}

    public ChatMessage(String threadId, String tenantId, MessageRole role,
                       String content, String contentType) {
        this.id = UUID.randomUUID().toString();
        this.threadId = threadId;
        this.tenantId = tenantId;
        this.role = role;
        this.content = content;
        this.contentType = contentType;
        this.createdAt = Instant.now();
    }

    @PrePersist
    void onPrePersist() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }

    public String getId() { return id; }
    public String getThreadId() { return threadId; }
    public String getTenantId() { return tenantId; }
    public MessageRole getRole() { return role; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public String getContentType() { return contentType; }

    public String getToolCalls() { return toolCalls; }
    public void setToolCalls(String toolCalls) { this.toolCalls = toolCalls; }

    public String getToolCallId() { return toolCallId; }
    public void setToolCallId(String toolCallId) { this.toolCallId = toolCallId; }

    public String getParentMessageId() { return parentMessageId; }
    public void setParentMessageId(String parentMessageId) { this.parentMessageId = parentMessageId; }

    public Integer getTokenCount() { return tokenCount; }
    public void setTokenCount(Integer tokenCount) { this.tokenCount = tokenCount; }

    public String getModelId() { return modelId; }
    public void setModelId(String modelId) { this.modelId = modelId; }

    public String getFinishReason() { return finishReason; }
    public void setFinishReason(String finishReason) { this.finishReason = finishReason; }

    public String getMetadata() { return metadata; }
    public void setMetadata(String metadata) { this.metadata = metadata; }

    public boolean isActiveGeneration() { return activeGeneration; }
    public void setActiveGeneration(boolean activeGeneration) { this.activeGeneration = activeGeneration; }

    public boolean isTruncated() { return truncated; }
    public void setTruncated(boolean truncated) { this.truncated = truncated; }

    public boolean isEdited() { return edited; }
    public void setEdited(boolean edited) { this.edited = edited; }

    public int getEditCount() { return editCount; }
    public void setEditCount(int editCount) { this.editCount = editCount; }

    public String getEmbedding() { return embedding; }
    public void setEmbedding(String embedding) { this.embedding = embedding; }

    public Instant getCreatedAt() { return createdAt; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ChatMessage other)) return false;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return "ChatMessage{id='" + id + "', threadId='" + threadId
                + "', role=" + role + "}";
    }
}
