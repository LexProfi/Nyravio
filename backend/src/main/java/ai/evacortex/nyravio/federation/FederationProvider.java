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
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "federation_providers", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"tenant_id", "provider_name"})
})
public class FederationProvider {

    @Id
    @Column(nullable = false, length = 255)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "provider_name", nullable = false, length = 255)
    private String providerName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private FederationProtocol protocol;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(name = "issuer_url", columnDefinition = "TEXT")
    private String issuerUrl;

    @Column(name = "client_id", length = 512)
    private String clientId;

    @Column(name = "client_secret_ref", columnDefinition = "TEXT")
    private String clientSecretRef;

    @Column(length = 512)
    private String scopes = "openid email profile";

    @Column(name = "idp_entity_id", length = 1024)
    private String idpEntityId;

    @Column(name = "idp_sso_url", columnDefinition = "TEXT")
    private String idpSsoUrl;

    @Column(name = "sp_entity_id", length = 1024)
    private String spEntityId;

    @Column(name = "idp_certificates", columnDefinition = "TEXT")
    private String idpCertificates;

    @Column(name = "email_attribute", length = 255)
    private String emailAttribute = "email";

    @Column(name = "display_name_attribute", length = 255)
    private String displayNameAttribute = "name";

    @Column(name = "role_attribute", length = 255)
    private String roleAttribute;

    @Column(name = "default_role", length = 50)
    private String defaultRole = "USER";

    @Column(name = "jit_provisioning", nullable = false)
    private boolean jitProvisioning = true;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected FederationProvider() {}

    public FederationProvider(String tenantId, String providerName, FederationProtocol protocol) {
        this.id = UUID.randomUUID().toString();
        this.tenantId = tenantId;
        this.providerName = providerName;
        this.protocol = protocol;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public String getId() { return id; }
    public String getTenantId() { return tenantId; }

    public String getProviderName() { return providerName; }
    public void setProviderName(String providerName) { this.providerName = providerName; }

    public FederationProtocol getProtocol() { return protocol; }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public String getIssuerUrl() { return issuerUrl; }
    public void setIssuerUrl(String issuerUrl) { this.issuerUrl = issuerUrl; }

    public String getClientId() { return clientId; }
    public void setClientId(String clientId) { this.clientId = clientId; }

    public String getClientSecretRef() { return clientSecretRef; }
    public void setClientSecretRef(String clientSecretRef) { this.clientSecretRef = clientSecretRef; }

    public String getScopes() { return scopes; }
    public void setScopes(String scopes) { this.scopes = scopes; }

    public String getIdpEntityId() { return idpEntityId; }
    public void setIdpEntityId(String idpEntityId) { this.idpEntityId = idpEntityId; }

    public String getIdpSsoUrl() { return idpSsoUrl; }
    public void setIdpSsoUrl(String idpSsoUrl) { this.idpSsoUrl = idpSsoUrl; }

    public String getSpEntityId() { return spEntityId; }
    public void setSpEntityId(String spEntityId) { this.spEntityId = spEntityId; }

    public String getIdpCertificates() { return idpCertificates; }
    public void setIdpCertificates(String idpCertificates) { this.idpCertificates = idpCertificates; }

    public String getEmailAttribute() { return emailAttribute; }
    public void setEmailAttribute(String emailAttribute) { this.emailAttribute = emailAttribute; }

    public String getDisplayNameAttribute() { return displayNameAttribute; }
    public void setDisplayNameAttribute(String displayNameAttribute) { this.displayNameAttribute = displayNameAttribute; }

    public String getRoleAttribute() { return roleAttribute; }
    public void setRoleAttribute(String roleAttribute) { this.roleAttribute = roleAttribute; }

    public String getDefaultRole() { return defaultRole; }
    public void setDefaultRole(String defaultRole) { this.defaultRole = defaultRole; }

    public boolean isJitProvisioning() { return jitProvisioning; }
    public void setJitProvisioning(boolean jitProvisioning) { this.jitProvisioning = jitProvisioning; }

    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof FederationProvider other)) return false;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return "FederationProvider{id='" + id + "', tenantId='" + tenantId
                + "', name='" + providerName + "', protocol=" + protocol + '}';
    }
}
