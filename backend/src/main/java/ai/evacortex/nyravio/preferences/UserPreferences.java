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
package ai.evacortex.nyravio.preferences;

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
@Table(name = "user_preferences")
public class UserPreferences {

    @Id
    @Column(nullable = false, length = 255)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "user_id", nullable = false, length = 255)
    private String userId;

    @Column(name = "custom_instructions", columnDefinition = "TEXT")
    private String customInstructions;

    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    private Verbosity verbosity;

    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    private Formality formality;

    @Enumerated(EnumType.STRING)
    @Column(name = "code_style", length = 32)
    private CodeStyle codeStyle;

    @Column(name = "preferred_response_language", length = 64)
    private String preferredResponseLanguage;

    @Column(name = "auto_routing_enabled")
    private Boolean autoRoutingEnabled;

    @Column(name = "personal_default_model_id", length = 255)
    private String personalDefaultModelId;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected UserPreferences() {}

    public UserPreferences(String tenantId, String userId) {
        this.id = UUID.randomUUID().toString();
        this.tenantId = tenantId;
        this.userId = userId;
        this.updatedAt = Instant.now();
    }

    @PrePersist
    void onPrePersist() {
        if (updatedAt == null) {
            updatedAt = Instant.now();
        }
    }

    @PreUpdate
    void onPreUpdate() {
        updatedAt = Instant.now();
    }

    public String getId() { return id; }

    public String getTenantId() { return tenantId; }

    public String getUserId() { return userId; }

    public String getCustomInstructions() { return customInstructions; }

    public void setCustomInstructions(String customInstructions) { this.customInstructions = customInstructions; }

    public Verbosity getVerbosity() { return verbosity; }

    public void setVerbosity(Verbosity verbosity) { this.verbosity = verbosity; }

    public Formality getFormality() { return formality; }

    public void setFormality(Formality formality) { this.formality = formality; }

    public CodeStyle getCodeStyle() { return codeStyle; }

    public void setCodeStyle(CodeStyle codeStyle) { this.codeStyle = codeStyle; }

    public String getPreferredResponseLanguage() { return preferredResponseLanguage; }

    public void setPreferredResponseLanguage(String preferredResponseLanguage) {
        this.preferredResponseLanguage = preferredResponseLanguage;
    }

    public Boolean getAutoRoutingEnabled() { return autoRoutingEnabled; }

    public void setAutoRoutingEnabled(Boolean autoRoutingEnabled) { this.autoRoutingEnabled = autoRoutingEnabled; }

    public String getPersonalDefaultModelId() { return personalDefaultModelId; }

    public void setPersonalDefaultModelId(String personalDefaultModelId) { this.personalDefaultModelId = personalDefaultModelId; }

    public Instant getUpdatedAt() { return updatedAt; }

    public boolean isEmpty() {
        return (customInstructions == null || customInstructions.isBlank())
                && verbosity == null
                && formality == null
                && codeStyle == null
                && (preferredResponseLanguage == null || preferredResponseLanguage.isBlank())
                && autoRoutingEnabled == null
                && (personalDefaultModelId == null || personalDefaultModelId.isBlank());
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof UserPreferences other)) return false;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return "UserPreferences{id='" + id + "', tenantId='" + tenantId + "', userId='" + userId + "'}";
    }
}
