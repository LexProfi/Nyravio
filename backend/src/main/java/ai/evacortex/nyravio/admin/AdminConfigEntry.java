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
package ai.evacortex.nyravio.admin;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;

/**
 * A single tenant-scoped configuration entry. The value is stored as
 * a JSON text blob; the application layer handles parsing and deep-merge.
 */
@Entity
@Table(name = "admin_config")
@IdClass(AdminConfigEntryId.class)
public class AdminConfigEntry {

    @Id
    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Id
    @Column(name = "config_key", nullable = false, length = 255)
    private String configKey;

    @Column(name = "config_value", columnDefinition = "TEXT")
    private String configValue;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "updated_by", length = 255)
    private String updatedBy;

    @Column(name = "updated_at")
    private Instant updatedAt;

    @Column(length = 36)
    private String revision;

    public String getRevision() { return revision; }

    protected AdminConfigEntry() {}

    public AdminConfigEntry(String tenantId, String configKey) {
        this.tenantId = tenantId;
        this.configKey = configKey;
    }

    public String getTenantId() { return tenantId; }
    public String getConfigKey() { return configKey; }

    public String getConfigValue() { return configValue; }
    public void setConfigValue(String configValue) { this.configValue = configValue; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String updatedBy) { this.updatedBy = updatedBy; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
        this.revision = java.util.UUID.randomUUID().toString();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof AdminConfigEntry other)) return false;
        return Objects.equals(tenantId, other.tenantId)
                && Objects.equals(configKey, other.configKey);
    }

    @Override
    public int hashCode() {
        return Objects.hash(tenantId, configKey);
    }
}
