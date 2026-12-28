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
package ai.evacortex.nyravio.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "registered_models")
public class RegisteredModel {

    @Id
    @Column(nullable = false, length = 255)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "owner_id", nullable = false, length = 255)
    private String ownerId;

    @Column(name = "display_name", nullable = false, length = 500)
    private String displayName;

    @Column(name = "short_description", length = 1000)
    private String shortDescription;

    @Column(name = "long_description", columnDefinition = "TEXT")
    private String longDescription;

    @Column(name = "base_model_id", nullable = false, length = 500)
    private String baseModelId;

    @Column(name = "provider_connection_id", length = 255)
    private String providerConnectionId;

    @Column(name = "custom_system_prompt", columnDefinition = "TEXT")
    private String customSystemPrompt;

    @Enumerated(EnumType.STRING)
    @Column(name = "prompt_profile", length = 48)
    private PromptProfile promptProfile;

    public PromptProfile getPromptProfile() { return promptProfile; }

    void configurePrompt(PromptProfile profile, String custom) {
        if (custom != null && !custom.isBlank() && profile == null) {
            promptProfile = null;
            customSystemPrompt = custom;
        } else {
            promptProfile = profile;
            customSystemPrompt = null;
        }
    }

    @Column(name = "parameter_overrides", columnDefinition = "TEXT")
    private String parameterOverrides;

    @Column(columnDefinition = "TEXT")
    private String capabilities;

    @Column(name = "context_window")
    private Integer contextWindow;

    @Column(name = "max_output_tokens")
    private Integer maxOutputTokens;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ModelVisibility visibility;

    @Column(name = "access_group_ids", columnDefinition = "TEXT")
    private String accessGroupIds;

    @Column(name = "default_model", nullable = false)
    private boolean defaultModel;

    @Column(nullable = false)
    private boolean pinned;

    @Column(name = "display_order", nullable = false)
    private int displayOrder;

    @Column(columnDefinition = "TEXT")
    private String tags;

    @Column(name = "pricing_input_per_m", precision = 12, scale = 4)
    private BigDecimal pricingInputPerM;

    @Column(name = "pricing_output_per_m", precision = 12, scale = 4)
    private BigDecimal pricingOutputPerM;

    @Column(name = "cost_tier", length = 32)
    private String costTier;

    @Column(name = "icon_badge", length = 255)
    private String iconBadge;

    @Column(nullable = false)
    private boolean locked;

    @Column(nullable = false)
    private boolean deleted;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ModelOrigin origin;

    @Column(columnDefinition = "TEXT")
    private String metadata;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by", length = 255)
    private String updatedBy;

    protected RegisteredModel() {}

    public RegisteredModel(String tenantId, String ownerId, String displayName,
                           String baseModelId) {
        this.id = UUID.randomUUID().toString();
        this.tenantId = tenantId;
        this.ownerId = ownerId;
        this.displayName = displayName;
        this.baseModelId = baseModelId;
        this.visibility = ModelVisibility.TENANT_WIDE;
        this.origin = ModelOrigin.MANUAL;
        this.defaultModel = false;
        this.pinned = false;
        this.displayOrder = 0;
        this.locked = false;
        this.deleted = false;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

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

    public String getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getOwnerId() { return ownerId; }

    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }

    public String getShortDescription() { return shortDescription; }
    public void setShortDescription(String shortDescription) { this.shortDescription = shortDescription; }

    public String getLongDescription() { return longDescription; }
    public void setLongDescription(String longDescription) { this.longDescription = longDescription; }

    public String getBaseModelId() { return baseModelId; }
    public void setBaseModelId(String baseModelId) { this.baseModelId = baseModelId; }

    public String getProviderConnectionId() { return providerConnectionId; }
    public void setProviderConnectionId(String providerConnectionId) { this.providerConnectionId = providerConnectionId; }

    public String getCustomSystemPrompt() { return customSystemPrompt; }
    public void setCustomSystemPrompt(String customSystemPrompt) { this.customSystemPrompt = customSystemPrompt; }

    public String getParameterOverrides() { return parameterOverrides; }
    public void setParameterOverrides(String parameterOverrides) { this.parameterOverrides = parameterOverrides; }

    public String getCapabilities() { return capabilities; }
    public void setCapabilities(String capabilities) { this.capabilities = capabilities; }

    public Integer getContextWindow() { return contextWindow; }
    public void setContextWindow(Integer contextWindow) { this.contextWindow = contextWindow; }

    public Integer getMaxOutputTokens() { return maxOutputTokens; }
    public void setMaxOutputTokens(Integer maxOutputTokens) { this.maxOutputTokens = maxOutputTokens; }

    public ModelVisibility getVisibility() { return visibility; }
    public void setVisibility(ModelVisibility visibility) { this.visibility = visibility; }

    public String getAccessGroupIds() { return accessGroupIds; }
    public void setAccessGroupIds(String accessGroupIds) { this.accessGroupIds = accessGroupIds; }

    public boolean isDefaultModel() { return defaultModel; }
    public void setDefaultModel(boolean defaultModel) { this.defaultModel = defaultModel; }

    public boolean isPinned() { return pinned; }
    public void setPinned(boolean pinned) { this.pinned = pinned; }

    public int getDisplayOrder() { return displayOrder; }
    public void setDisplayOrder(int displayOrder) { this.displayOrder = displayOrder; }

    public String getTags() { return tags; }
    public void setTags(String tags) { this.tags = tags; }

    public BigDecimal getPricingInputPerM() { return pricingInputPerM; }
    public void setPricingInputPerM(BigDecimal pricingInputPerM) { this.pricingInputPerM = pricingInputPerM; }

    public BigDecimal getPricingOutputPerM() { return pricingOutputPerM; }
    public void setPricingOutputPerM(BigDecimal pricingOutputPerM) { this.pricingOutputPerM = pricingOutputPerM; }

    public String getCostTier() { return costTier; }
    public void setCostTier(String costTier) { this.costTier = costTier; }

    public String getIconBadge() { return iconBadge; }
    public void setIconBadge(String iconBadge) { this.iconBadge = iconBadge; }

    public boolean isLocked() { return locked; }
    public void setLocked(boolean locked) { this.locked = locked; }

    public boolean isDeleted() { return deleted; }
    public void setDeleted(boolean deleted) { this.deleted = deleted; }

    public Instant getDeletedAt() { return deletedAt; }
    public void setDeletedAt(Instant deletedAt) { this.deletedAt = deletedAt; }

    public ModelOrigin getOrigin() { return origin; }
    public void setOrigin(ModelOrigin origin) { this.origin = origin; }

    public String getMetadata() { return metadata; }
    public void setMetadata(String metadata) { this.metadata = metadata; }

    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }

    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String updatedBy) { this.updatedBy = updatedBy; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof RegisteredModel other)) return false;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return "RegisteredModel{id='" + id + "', tenantId='" + tenantId
                + "', displayName='" + displayName + "'}";
    }
}
