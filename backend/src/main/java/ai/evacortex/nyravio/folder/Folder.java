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
package ai.evacortex.nyravio.folder;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "folders")
public class Folder {

    @Id
    @Column(nullable = false, length = 255)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "owner_id", nullable = false, length = 255)
    private String ownerId;

    @Column(nullable = false, length = 255)
    private String name;

    @Column(name = "parent_folder_id", length = 255)
    private String parentFolderId;

    @Column(nullable = false)
    private int position;

    @Column(nullable = false)
    private boolean expanded;

    @Column(columnDefinition = "TEXT")
    private String items;

    @Column(columnDefinition = "TEXT")
    private String data;

    @Column(columnDefinition = "TEXT")
    private String meta;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Folder() {}

    public Folder(String tenantId, String ownerId, String name) {
        this.id = UUID.randomUUID().toString();
        this.tenantId = tenantId;
        this.ownerId = ownerId;
        this.name = name;
        this.position = 0;
        this.expanded = true;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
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

    public String getOwnerId() { return ownerId; }

    public String getName() { return name; }

    public void setName(String name) { this.name = name; }

    public String getParentFolderId() { return parentFolderId; }

    public void setParentFolderId(String parentFolderId) { this.parentFolderId = parentFolderId; }

    public int getPosition() { return position; }

    public void setPosition(int position) { this.position = position; }

    public boolean isExpanded() { return expanded; }

    public void setExpanded(boolean expanded) { this.expanded = expanded; }

    public String getItems() { return items; }

    public void setItems(String items) { this.items = items; }

    public String getData() { return data; }

    public void setData(String data) { this.data = data; }

    public String getMeta() { return meta; }

    public void setMeta(String meta) { this.meta = meta; }

    public Instant getCreatedAt() { return createdAt; }

    public Instant getUpdatedAt() { return updatedAt; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Folder other)) return false;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return "Folder{id='" + id + "', tenantId='" + tenantId + "', name='" + name + "'}";
    }
}
