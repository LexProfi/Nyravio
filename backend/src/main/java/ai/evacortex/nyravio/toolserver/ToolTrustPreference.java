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
package ai.evacortex.nyravio.toolserver;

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
@Table(name = "tool_trust_preferences")
public class ToolTrustPreference {

    @Id
    @Column(nullable = false, length = 36)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 36)
    private String tenantId;

    @Column(name = "user_id", nullable = false, length = 255)
    private String userId;

    @Column(name = "qualified_tool_name", nullable = false, length = 500)
    private String qualifiedToolName;

    @Enumerated(EnumType.STRING)
    @Column(name = "trust_level", nullable = false, length = 20)
    private TrustLevel trustLevel;

    @Column(name = "connection_fingerprint", length = 64)
    private String connectionFingerprint;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "session_reset", nullable = false)
    private boolean sessionReset;

    public boolean isSessionReset() { return sessionReset; }

    protected ToolTrustPreference() {}

    public ToolTrustPreference(String tenantId, String userId,
                               String qualifiedToolName,
                               TrustLevel trustLevel) {
        this(tenantId, userId, qualifiedToolName, trustLevel, null);
    }

    public ToolTrustPreference(String tenantId, String userId,
                               String qualifiedToolName,
                               TrustLevel trustLevel, String fingerprint) {
        this.id = UUID.randomUUID().toString();
        this.connectionFingerprint = fingerprint;
        this.tenantId = tenantId;
        this.userId = userId;
        this.qualifiedToolName = qualifiedToolName;
        this.trustLevel = trustLevel != null ? trustLevel : TrustLevel.ASK;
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

    public String getId() { return id; }

    public String getTenantId() { return tenantId; }

    public String getUserId() { return userId; }

    public String getQualifiedToolName() { return qualifiedToolName; }

    public TrustLevel getTrustLevel() { return trustLevel; }

    public String getConnectionFingerprint() { return connectionFingerprint; }

    public void setConnectionFingerprint(String fingerprint) {
        this.connectionFingerprint = fingerprint;
    }

    public void setTrustLevel(TrustLevel trustLevel) {
        sessionReset = false;
        this.trustLevel = trustLevel != null ? trustLevel : TrustLevel.ASK;
    }

    public Instant getCreatedAt() { return createdAt; }

    public Instant getUpdatedAt() { return updatedAt; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ToolTrustPreference other)) return false;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return "ToolTrustPreference[id=" + id
                + ", tool=" + qualifiedToolName
                + ", trust=" + trustLevel + "]";
    }
}
