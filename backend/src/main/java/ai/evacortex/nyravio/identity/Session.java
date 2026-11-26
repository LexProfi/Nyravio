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
package ai.evacortex.nyravio.identity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "sessions")
public class Session {

    @Id
    @Column(nullable = false, length = 255)
    private String id;

    @Column(name = "user_id", nullable = false, length = 255)
    private String userId;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "refresh_token_jti", nullable = false, length = 255)
    private String refreshTokenJti;

    @Column(name = "access_token_jti", nullable = false, length = 255)
    private String accessTokenJti;

    @Column(name = "user_agent", length = 512)
    private String userAgent;

    @Column(name = "ip_address", length = 45)
    private String ipAddress;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "last_active_at", nullable = false)
    private Instant lastActiveAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    protected Session() {}

    public Session(String userId, String tenantId, String refreshTokenJti, String accessTokenJti,
                   String userAgent, String ipAddress, Instant expiresAt) {
        this(UUID.randomUUID().toString(), userId, tenantId, refreshTokenJti, accessTokenJti,
                userAgent, ipAddress, expiresAt);
    }

    public Session(String id, String userId, String tenantId, String refreshTokenJti, String accessTokenJti,
                   String userAgent, String ipAddress, Instant expiresAt) {
        this.id = id;
        this.userId = userId;
        this.tenantId = tenantId;
        this.refreshTokenJti = refreshTokenJti;
        this.accessTokenJti = accessTokenJti;
        this.userAgent = userAgent;
        this.ipAddress = ipAddress;
        this.createdAt = Instant.now();
        this.lastActiveAt = this.createdAt;
        this.expiresAt = expiresAt;
    }

    public String getId() { return id; }
    public String getUserId() { return userId; }
    public String getTenantId() { return tenantId; }
    public String getRefreshTokenJti() { return refreshTokenJti; }
    public String getAccessTokenJti() { return accessTokenJti; }

    public String getUserAgent() { return userAgent; }
    public String getIpAddress() { return ipAddress; }

    public Instant getCreatedAt() { return createdAt; }

    public Instant getLastActiveAt() { return lastActiveAt; }
    public void setLastActiveAt(Instant lastActiveAt) { this.lastActiveAt = lastActiveAt; }

    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }

    public void setRefreshTokenJti(String refreshTokenJti) { this.refreshTokenJti = refreshTokenJti; }
    public void setAccessTokenJti(String accessTokenJti) { this.accessTokenJti = accessTokenJti; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Session other)) return false;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }
}
