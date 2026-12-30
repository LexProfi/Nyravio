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

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "users", uniqueConstraints = {
        @UniqueConstraint(name = "uq_users_tenant_email", columnNames = {"tenant_id", "email"})
})
public class User extends org.springframework.data.domain.AbstractAggregateRoot<User> {
    public record Disabled(String tenant, String owner) {}

    @Id
    @Column(nullable = false, length = 255)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(nullable = false, length = 255)
    private String email;

    @Column(name = "display_name", nullable = false, length = 255)
    private String displayName;

    @JsonIgnore
    @Column(name = "password_hash", nullable = false, length = 255)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private Role role = Role.USER;

    @Column(nullable = false)
    private boolean enabled = true;

    @JsonIgnore
    @Column(name = "api_key_hash", length = 255)
    private String apiKeyHash;

    @JsonIgnore
    @Column(name = "totp_secret", length = 255)
    private String totpSecret;

    @Column(name = "mfa_enabled", nullable = false)
    private boolean mfaEnabled = false;

    @JsonIgnore
    // Only compareAndSetTotpStep may advance this value. A managed snapshot
    // can predate that update when Hibernate flushes the login counters.
    @Column(name = "last_used_totp_step", updatable = false)
    private Long lastUsedTotpStep;

    @JsonIgnore
    @Column(name = "failed_login_attempts", nullable = false)
    private int failedLoginAttempts = 0;

    @JsonIgnore
    @Column(name = "locked_until")
    private Instant lockedUntil;

    @JsonIgnore
    @Column(name = "lockout_level", nullable = false)
    private int lockoutLevel = 0;

    @JsonIgnore
    @Column(name = "api_key_expires_at")
    private Instant apiKeyExpiresAt;

    // Only the atomic repository increment may update this column. A managed snapshot can be stale.
    @Column(name = "security_epoch", nullable = false, updatable = false)
    private long securityEpoch = 0;

    @Column(name = "avatar_file_id", length = 255)
    private String avatarFileId;

    @Column(name = "last_active")
    private Instant lastActive;

    @Column(name = "created_at")
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    protected User() {}

    public User(String tenantId, String email, String displayName, String passwordHash, Role role) {
        this.id = UUID.randomUUID().toString();
        this.tenantId = tenantId;
        this.email = email;
        this.displayName = displayName;
        this.passwordHash = passwordHash;
        this.role = role;
        this.enabled = true;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public String getId() { return id; }
    public String getTenantId() { return tenantId; }

    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }

    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }

    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }

    public Role getRole() { return role; }
    public void setRole(Role role) { this.role = role; }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) {
        if (this.enabled && !enabled) registerEvent(new Disabled(tenantId, id));
        this.enabled = enabled;
    }

    public String getApiKeyHash() { return apiKeyHash; }
    public void setApiKeyHash(String apiKeyHash) { this.apiKeyHash = apiKeyHash; }

    public Instant getApiKeyExpiresAt() { return apiKeyExpiresAt; }
    public void setApiKeyExpiresAt(Instant apiKeyExpiresAt) { this.apiKeyExpiresAt = apiKeyExpiresAt; }

    public String getTotpSecret() { return totpSecret; }
    public void setTotpSecret(String totpSecret) { this.totpSecret = totpSecret; }

    public boolean isMfaEnabled() { return mfaEnabled; }
    public void setMfaEnabled(boolean mfaEnabled) { this.mfaEnabled = mfaEnabled; }

    public Long getLastUsedTotpStep() { return lastUsedTotpStep; }
    public void setLastUsedTotpStep(Long lastUsedTotpStep) { this.lastUsedTotpStep = lastUsedTotpStep; }

    public int getFailedLoginAttempts() { return failedLoginAttempts; }
    public void setFailedLoginAttempts(int failedLoginAttempts) { this.failedLoginAttempts = failedLoginAttempts; }

    public Instant getLockedUntil() { return lockedUntil; }
    public void setLockedUntil(Instant lockedUntil) { this.lockedUntil = lockedUntil; }

    public int getLockoutLevel() { return lockoutLevel; }
    public void setLockoutLevel(int lockoutLevel) { this.lockoutLevel = lockoutLevel; }

    public boolean isLockedAt(Instant now) {
        return lockedUntil != null && now.isBefore(lockedUntil);
    }

    public long getSecurityEpoch() { return securityEpoch; }

    public String getAvatarFileId() { return avatarFileId; }
    public void setAvatarFileId(String avatarFileId) { this.avatarFileId = avatarFileId; }

    public Instant getLastActive() { return lastActive; }
    public void setLastActive(Instant lastActive) { this.lastActive = lastActive; }

    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }

    @PrePersist
    void onPrePersist() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
        if (this.updatedAt == null) {
            this.updatedAt = this.createdAt;
        }
    }

    @PreUpdate
    void onPreUpdate() {
        this.updatedAt = Instant.now();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof User other)) return false;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return "User{id='" + id + "', tenantId='" + tenantId
                + "', role=" + role + ", enabled=" + enabled + '}';
    }
}
