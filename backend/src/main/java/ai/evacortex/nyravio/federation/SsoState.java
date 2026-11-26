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
package ai.evacortex.nyravio.federation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "sso_states")
public class SsoState {

    @Id
    @Column(nullable = false, length = 255)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "provider_id", nullable = false, length = 255)
    private String providerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private FederationProtocol protocol;

    @Column(name = "code_verifier", columnDefinition = "TEXT")
    private String codeVerifier;

    @Column(length = 255)
    private String nonce;

    @Column(name = "redirect_uri", columnDefinition = "TEXT")
    private String redirectUri;

    @Column(name = "authn_request_id", length = 255)
    private String authnRequestId;

    @Column(name = "user_id", length = 255)
    private String userId;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected SsoState() {}

    public SsoState(String tenantId, String providerId, FederationProtocol protocol,
                    String codeVerifier, String nonce, String redirectUri, Instant expiresAt) {
        this.id = UUID.randomUUID().toString();
        this.tenantId = tenantId;
        this.providerId = providerId;
        this.protocol = protocol;
        this.codeVerifier = codeVerifier;
        this.nonce = nonce;
        this.redirectUri = redirectUri;
        this.expiresAt = expiresAt;
        this.createdAt = Instant.now();
    }

    public SsoState(String tenantId, String providerId, FederationProtocol protocol, Instant expiresAt) {
        this(tenantId, providerId, protocol, null, null, null, expiresAt);
    }

    public String getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getProviderId() { return providerId; }
    public FederationProtocol getProtocol() { return protocol; }
    public String getCodeVerifier() { return codeVerifier; }
    public String getNonce() { return nonce; }
    public String getRedirectUri() { return redirectUri; }

    public String getAuthnRequestId() { return authnRequestId; }
    public void setAuthnRequestId(String authnRequestId) { this.authnRequestId = authnRequestId; }

    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }

    public void setNonce(String nonce) { this.nonce = nonce; }

    public Instant getExpiresAt() { return expiresAt; }
    public Instant getCreatedAt() { return createdAt; }

    public boolean isExpired() {
        return Instant.now().isAfter(expiresAt);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof SsoState other)) return false;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }
}
