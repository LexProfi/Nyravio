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
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;

@Entity
@Table(name = "folder_members")
public class FolderMember {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @NotNull
    @Column(name = "folder_id", nullable = false, length = 255)
    private String folderId;

    @NotNull
    @Column(name = "item_id", nullable = false, length = 255)
    private String itemId;

    @NotNull
    @Column(name = "item_type", nullable = false, length = 50)
    private String itemType;

    @NotNull
    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @NotNull
    @Column(name = "owner_id", nullable = false, length = 255)
    private String ownerId;

    @Column(nullable = false)
    private int position;

    @NotNull
    @Column(name = "added_at", nullable = false)
    private Instant addedAt;

    protected FolderMember() {}

    public FolderMember(String folderId, String itemId, String itemType,
                        String tenantId, String ownerId) {
        this.folderId = folderId;
        this.itemId = itemId;
        this.itemType = itemType;
        this.tenantId = tenantId;
        this.ownerId = ownerId;
    }

    @PrePersist
    void onPrePersist() {
        if (this.addedAt == null) {
            this.addedAt = Instant.now();
        }
    }

    public Long getId() { return id; }
    public String getFolderId() { return folderId; }
    public String getItemId() { return itemId; }
    public String getItemType() { return itemType; }
    public String getTenantId() { return tenantId; }
    public String getOwnerId() { return ownerId; }
    public int getPosition() { return position; }
    public void setPosition(int position) { this.position = position; }
    public Instant getAddedAt() { return addedAt; }
}
