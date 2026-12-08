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
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * Persistent record of a domain-level memory operation for idempotency.
 *
 * <p>The {@link #id} is a SHA-256 hash of the operation identity key
 * (tenant, user, command type, source message, content hash, scope).
 * Primary key uniqueness enforces at-most-once semantics at the domain level,
 * independent of the execution-level {@code ToolExecutionLedger}.</p>
 */
@Entity
@Table(name = "memory_operation_ledger")
public class MemoryOperationLedgerEntry {

    @Id
    @Column(nullable = false, length = 64)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "user_id", nullable = false, length = 255)
    private String userId;

    @Column(name = "command_type", nullable = false, length = 32)
    private String commandType;

    @Column(name = "source_message_id", length = 255)
    private String sourceMessageId;

    @Column(name = "content_hash", length = 64)
    private String contentHash;

    @Column(name = "scope_key", nullable = false, length = 255)
    private String scopeKey;

    @Column(nullable = false, length = 64)
    private String outcome;

    @Column(name = "result_fact_id", length = 255)
    private String resultFactId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(nullable = false)
    private boolean tombstone;

    @Column(name = "tool_call_id", length = 255)
    private String toolCallId;

    @Column(name = "origin_type", nullable = false, length = 16)
    private String originType = "CONTENT";

    @Column(name = "tombstone_expires_at")
    private Instant tombstoneExpiresAt;

    @Column(name = "canonical_outcome", columnDefinition = "TEXT")
    private String canonicalOutcome;

    @Column(name = "payload_hash", length = 64)
    private String payloadHash;

    @Column(name = "identity_expires_at")
    private Instant identityExpiresAt;

    protected MemoryOperationLedgerEntry() {}

    public MemoryOperationLedgerEntry(String id, String tenantId, String userId,
                                       String commandType, String sourceMessageId,
                                       String contentHash, String scopeKey,
                                       String outcome, String resultFactId) {
        this.id = id;
        this.tenantId = tenantId;
        this.userId = userId;
        this.commandType = commandType;
        this.sourceMessageId = sourceMessageId;
        this.contentHash = contentHash;
        this.scopeKey = scopeKey;
        this.outcome = outcome;
        this.resultFactId = resultFactId;
        this.createdAt = Instant.now();
        this.tombstone = false;
    }

    public String getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getUserId() { return userId; }
    public String getCommandType() { return commandType; }
    public String getSourceMessageId() { return sourceMessageId; }
    public void setSourceMessageId(String sourceMessageId) {
        this.sourceMessageId = sourceMessageId;
    }
    public String getContentHash() { return contentHash; }
    public void setContentHash(String contentHash) {
        this.contentHash = contentHash;
    }
    public String getScopeKey() { return scopeKey; }
    public String getOutcome() { return outcome; }
    public String getResultFactId() { return resultFactId; }
    public void setResultFactId(String resultFactId) {
        this.resultFactId = resultFactId;
    }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
    public boolean isTombstone() { return tombstone; }
    public void setTombstone(boolean tombstone) { this.tombstone = tombstone; }
    public String getToolCallId() { return toolCallId; }
    public void setToolCallId(String toolCallId) { this.toolCallId = toolCallId; }
    public String getOriginType() { return originType; }
    public void setOriginType(String originType) { this.originType = originType; }
    public Instant getTombstoneExpiresAt() { return tombstoneExpiresAt; }
    public void setTombstoneExpiresAt(Instant tombstoneExpiresAt) {
        this.tombstoneExpiresAt = tombstoneExpiresAt;
    }
    public String getCanonicalOutcome() { return canonicalOutcome; }
    public void setCanonicalOutcome(String canonicalOutcome) {
        this.canonicalOutcome = canonicalOutcome;
    }
    public String getPayloadHash() { return payloadHash; }
    public void setPayloadHash(String payloadHash) {
        this.payloadHash = payloadHash;
    }
    public Instant getIdentityExpiresAt() { return identityExpiresAt; }
    public void setIdentityExpiresAt(Instant identityExpiresAt) {
        this.identityExpiresAt = identityExpiresAt;
    }
}
