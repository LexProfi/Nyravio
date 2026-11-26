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

import ai.evacortex.nyravio.llm.AuthStrategy;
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
@Table(name = "personal_tool_servers")
public class PersonalToolServer {

    @Id
    @Column(nullable = false, length = 255)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "user_id", nullable = false, length = 255)
    private String userId;

    @Column(name = "display_name", nullable = false, length = 100)
    private String displayName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ToolServerProtocol protocol;

    @Column(nullable = false, length = 2048)
    private String endpoint;

    @Enumerated(EnumType.STRING)
    @Column(name = "auth_strategy", nullable = false, length = 32)
    private AuthStrategy authStrategy;

    @Column(name = "auth_credential", columnDefinition = "TEXT")
    private String authCredential;

    @Column(name = "auth_header_name", length = 255)
    private String authHeaderName;

    @Column(nullable = false)
    private boolean enabled;

    @Column(length = 500)
    private String description;

    @Column(name = "display_name_lower", length = 100)
    private String displayNameLower;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "credential_version", nullable = false)
    private int credentialVersion = 1;

    protected PersonalToolServer() {}

    public PersonalToolServer(String tenantId, String userId,
                              String displayName,
                              ToolServerProtocol protocol,
                              String endpoint,
                              AuthStrategy authStrategy,
                              String authCredential,
                              String authHeaderName,
                              boolean enabled,
                              String description) {
        this.id = UUID.randomUUID().toString();
        this.tenantId = tenantId;
        this.userId = userId;
        this.displayName = displayName;
        this.protocol = protocol;
        this.endpoint = endpoint;
        this.authStrategy = authStrategy != null
                ? authStrategy : AuthStrategy.NONE;
        this.authCredential = authCredential;
        this.authHeaderName = authHeaderName;
        this.enabled = enabled;
        this.description = description;
        this.displayNameLower = displayName != null
                ? displayName.toLowerCase(java.util.Locale.ROOT)
                : null;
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
        syncDisplayNameLower();
    }

    @PreUpdate
    void onPreUpdate() {
        updatedAt = Instant.now();
        syncDisplayNameLower();
    }

    private void syncDisplayNameLower() {
        this.displayNameLower = displayName != null
                ? displayName.toLowerCase(java.util.Locale.ROOT)
                : null;
    }

    public String getId() { return id; }

    public String getTenantId() { return tenantId; }

    public String getUserId() { return userId; }

    public String getDisplayName() { return displayName; }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public ToolServerProtocol getProtocol() { return protocol; }

    public String getEndpoint() { return endpoint; }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    public AuthStrategy getAuthStrategy() { return authStrategy; }

    public void setAuthStrategy(AuthStrategy authStrategy) {
        this.authStrategy = authStrategy != null
                ? authStrategy : AuthStrategy.NONE;
    }

    public String getAuthCredential() { return authCredential; }

    public void setAuthCredential(String authCredential) {
        this.authCredential = authCredential;
    }

    public String getAuthHeaderName() { return authHeaderName; }

    public void setAuthHeaderName(String authHeaderName) {
        this.authHeaderName = authHeaderName;
    }

    public boolean isEnabled() { return enabled; }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getDescription() { return description; }

    public void setDescription(String description) {
        this.description = description;
    }

    public Instant getCreatedAt() { return createdAt; }

    public Instant getUpdatedAt() { return updatedAt; }

    public int getCredentialVersion() { return credentialVersion; }

    public void incrementCredentialVersion() { this.credentialVersion++; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof PersonalToolServer other)) return false;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return "PersonalToolServer[id=" + id
                + ", displayName=" + displayName
                + ", protocol=" + protocol
                + ", enabled=" + enabled + "]";
    }
}
