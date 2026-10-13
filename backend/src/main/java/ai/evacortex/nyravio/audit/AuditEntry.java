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
package ai.evacortex.nyravio.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Immutable audit log entry. Once created, an entry is never updated
 * or deleted through the platform API. Entries are append-only.
 */
@Entity
@Table(name = "audit_log")
public class AuditEntry {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "actor_id", length = 255)
    private String actorId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 64)
    private AuditAction action;

    @Enumerated(EnumType.STRING)
    @Column(name = "resource_type", nullable = false, length = 64)
    private AuditResourceType resourceType;

    @Column(name = "resource_id", length = 255)
    private String resourceId;

    @Column(columnDefinition = "TEXT")
    private String details;

    @Column(name = "source_address", length = 45)
    private String sourceAddress;

    @Column(name = "content_hash", length = 64)
    private String contentHash;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected AuditEntry() {}

    private AuditEntry(Builder builder) {
        this.id = UUID.randomUUID();
        this.tenantId = builder.tenantId;
        this.actorId = builder.actorId;
        this.action = builder.action;
        this.resourceType = builder.resourceType;
        this.resourceId = builder.resourceId;
        this.details = builder.details;
        this.sourceAddress = builder.sourceAddress;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getActorId() { return actorId; }
    public AuditAction getAction() { return action; }
    public AuditResourceType getResourceType() { return resourceType; }
    public String getResourceId() { return resourceId; }
    public String getDetails() { return details; }
    public String getSourceAddress() { return sourceAddress; }
    public String getContentHash() { return contentHash; }
    public Instant getCreatedAt() { return createdAt; }

    void setContentHash(String contentHash) {
        this.contentHash = contentHash;
    }

    public static Builder builder(String tenantId, AuditAction action, AuditResourceType resourceType) {
        return new Builder(tenantId, action, resourceType);
    }

    public static class Builder {
        private final String tenantId;
        private final AuditAction action;
        private final AuditResourceType resourceType;
        private String actorId;
        private String resourceId;
        private String details;
        private String sourceAddress;

        private Builder(String tenantId, AuditAction action, AuditResourceType resourceType) {
            this.tenantId = tenantId;
            this.action = action;
            this.resourceType = resourceType;
        }

        public Builder actorId(String actorId) { this.actorId = actorId; return this; }
        public Builder resourceId(String resourceId) { this.resourceId = resourceId; return this; }
        public Builder details(String details) { this.details = details; return this; }
        public Builder sourceAddress(String sourceAddress) { this.sourceAddress = sourceAddress; return this; }

        public AuditEntry build() {
            return new AuditEntry(this);
        }
    }
}
