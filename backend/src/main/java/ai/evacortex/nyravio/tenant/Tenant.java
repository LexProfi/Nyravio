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
package ai.evacortex.nyravio.tenant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;

/**
 * Control-plane entity representing a tenant.
 * In single-tenant mode a single row is auto-provisioned at startup.
 */
@Entity
@Table(name = "tenants")
public class Tenant {

    @Id
    @Column(length = 128)
    private String id;

    @Column(name = "display_name", nullable = false, length = 255)
    private String displayName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private TenantStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "db_url", length = 1024)
    private String dbUrl;

    @Column(name = "db_username", length = 255)
    private String dbUsername;

    @Column(name = "db_password_ref", length = 1024)
    private String dbPasswordRef;

    protected Tenant() {}

    public Tenant(String id, String displayName) {
        this.id = id;
        this.displayName = displayName;
        this.status = TenantStatus.ACTIVE;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public String getId() { return id; }
    public String getDisplayName() { return displayName; }
    public TenantStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public String getDbUrl() { return dbUrl; }
    public String getDbUsername() { return dbUsername; }
    public String getDbPasswordRef() { return dbPasswordRef; }

    public void setStatus(TenantStatus status) {
        this.status = status;
        this.updatedAt = Instant.now();
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
        this.updatedAt = Instant.now();
    }

    public void setDbUrl(String dbUrl) {
        this.dbUrl = dbUrl;
        this.updatedAt = Instant.now();
    }

    public void setDbUsername(String dbUsername) {
        this.dbUsername = dbUsername;
        this.updatedAt = Instant.now();
    }

    public void setDbPasswordRef(String dbPasswordRef) {
        this.dbPasswordRef = dbPasswordRef;
        this.updatedAt = Instant.now();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Tenant other)) return false;
        return id != null && id.equals(other.getId());
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(id);
    }
}
