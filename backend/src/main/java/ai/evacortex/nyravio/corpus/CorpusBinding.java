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
package ai.evacortex.nyravio.corpus;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Cross-scope binding: a project consumes an external corpus without
 * copying its files.
 *
 * <p>Bindings are additive — they extend a project's effective retrieval
 * scope. The corpus remains in its original scope and is not moved.
 */
@Entity
@Table(name = "corpus_bindings")
public class CorpusBinding {

    @Id
    @Column(nullable = false, length = 36)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "project_id", nullable = false, length = 255)
    private String projectId;

    @Column(name = "corpus_id", nullable = false, length = 36)
    private String corpusId;

    @Column(name = "created_by", nullable = false, length = 255)
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    // Historical bindings have no grant. The owner must still match on every use.
    @Column(name = "granted_by")
    private String grantedBy;

    public String getGrantedBy() { return grantedBy; }

    void setGrantedBy(String owner) { this.grantedBy = owner; }

    protected CorpusBinding() {}

    public CorpusBinding(String tenantId, String projectId,
                         String corpusId, String createdBy) {
        this.id = UUID.randomUUID().toString();
        this.tenantId = tenantId;
        this.projectId = projectId;
        this.corpusId = corpusId;
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
    }

    @PrePersist
    void prePersist() {
        if (id == null) {
            id = UUID.randomUUID().toString();
        }
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public String getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getProjectId() { return projectId; }
    public String getCorpusId() { return corpusId; }
    public String getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof CorpusBinding other)) return false;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return "CorpusBinding{projectId='" + projectId
                + "', corpusId='" + corpusId + "'}";
    }
}
