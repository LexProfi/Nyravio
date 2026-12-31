/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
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
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;

/** Durable idempotency and lifecycle record for one managed LLM operation. */
// Cancellation may have loaded the turn before a concurrent prefix checkpoint committed.
@org.hibernate.annotations.DynamicUpdate
@Entity
@Table(name = "chat_turn_requests")
public class ChatTurnRequest implements org.springframework.data.domain.Persistable<String> {
    // Assigned IDs must use INSERT on admission. A merge could overwrite
    // a cancellation committed between the duplicate check and the flush.
    @jakarta.persistence.Transient
    private boolean fresh = true;

    @Override
    public boolean isNew() { return fresh; }

    @jakarta.persistence.PostLoad
    @jakarta.persistence.PostPersist
    void loaded() { fresh = false; }

    @Id
    @Column(length = 36, nullable = false)
    private String id;

    @Column(name = "thread_id", length = 255)
    private String threadId;

    @NotNull
    @Column(name = "tenant_id", length = 128, nullable = false)
    private String tenantId;

    @NotNull
    @Column(name = "owner_id", length = 255, nullable = false)
    private String ownerId;

    @NotNull
    @Column(length = 16, nullable = false)
    private String status;

    @Column(name = "active_thread_key", length = 255)
    private String activeThreadKey;

    @Column(name = "replaced_message_ids", columnDefinition = "TEXT")
    private String replacedMessageIds;

    @Column(name = "replacement_user_message_id", length = 255)
    private String replacementUserMessageId;

    @NotNull
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @NotNull
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    private static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();

    @Column(name = "partial_provenance", columnDefinition = "TEXT")
    private String partialProvenance;

    @com.fasterxml.jackson.annotation.JsonIgnore
    public String partialProvenance() { return partialProvenance; }

    @Column(name = "partial_key")
    private byte[] partialKey;

    @Column(name = "kept_message_id")
    private String keptMessageId;

    @com.fasterxml.jackson.annotation.JsonIgnore
    public byte[] partialKey() { return partialKey == null ? null : partialKey.clone(); }
    public String keptMessageId() { return keptMessageId; }
    public void markKept(String id) { keptMessageId = id; partialKey = null; partialProvenance = null; }

    protected ChatTurnRequest() {}

    public ChatTurnRequest(String id, String threadId, String tenantId, String ownerId) {
        this.partialKey = new byte[32];
        RANDOM.nextBytes(partialKey);
        this.id = id;
        this.threadId = threadId;
        this.tenantId = tenantId;
        this.ownerId = ownerId;
        this.status = "IN_PROGRESS";
        this.activeThreadKey = threadId;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    @PrePersist
    void initializeTimestamp() {
        if (createdAt == null) createdAt = Instant.now();
        if (updatedAt == null) updatedAt = createdAt;
    }

    public String getId() { return id; }
    public String getThreadId() { return threadId; }
    public String getTenantId() { return tenantId; }
    public String getOwnerId() { return ownerId; }
    public String getStatus() { return status; }
    public Instant getUpdatedAt() { return updatedAt; }

    /** IDs are server-generated UUIDs, so a comma cannot be part of an ID. */
    public void rememberReplacedBranch(List<String> messageIds, String replacementUserId) {
        this.replacedMessageIds = messageIds == null || messageIds.isEmpty()
                ? null : String.join(",", messageIds);
        this.replacementUserMessageId = replacementUserId;
    }

    public List<String> replacedMessageIds() {
        return replacedMessageIds == null || replacedMessageIds.isBlank()
                ? List.of() : List.of(replacedMessageIds.split(","));
    }

    public String replacementUserMessageId() {
        return replacementUserMessageId;
    }

    public void sealPartial(String metadata) {
        partialProvenance = metadata;
    }

    public void finish(boolean succeeded) {
        if (succeeded) {
            partialKey = null;
            partialProvenance = null;
        }
        this.status = succeeded ? "COMPLETED" : "FAILED";
        this.activeThreadKey = null;
        this.updatedAt = Instant.now();
    }
}
