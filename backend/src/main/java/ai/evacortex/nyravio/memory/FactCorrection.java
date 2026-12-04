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
package ai.evacortex.nyravio.memory;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "fact_corrections")
public class FactCorrection {

    @Id
    @Column(nullable = false, length = 36)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "user_id", nullable = false, length = 255)
    private String userId;

    @Column(name = "original_fact_id", nullable = false, length = 36)
    private String originalFactId;

    @Column(name = "new_fact_id", length = 36)
    private String newFactId;

    @Column(name = "original_content", nullable = false, columnDefinition = "TEXT")
    private String originalContent;

    @Column(name = "new_content", nullable = false, columnDefinition = "TEXT")
    private String newContent;

    @Column(name = "corrected_at", nullable = false)
    private Instant correctedAt;

    @Column(name = "original_version")
    private Integer originalVersion;

    @Column(name = "new_version")
    private Integer newVersion;

    @Column(name = "corrected_by", length = 32)
    private String correctedBy;

    protected FactCorrection() {}

    /** Legacy constructor — kept for backward compatibility with existing callers. */
    public FactCorrection(String tenantId, String userId,
                          String originalFactId, String newFactId,
                          String originalContent, String newContent) {
        this(tenantId, userId, originalFactId, newFactId,
                originalContent, newContent, null, null, null);
    }

    public FactCorrection(String tenantId, String userId,
                          String originalFactId, String newFactId,
                          String originalContent, String newContent,
                          Integer originalVersion, Integer newVersion,
                          String correctedBy) {
        this.id = UUID.randomUUID().toString();
        this.tenantId = tenantId;
        this.userId = userId;
        this.originalFactId = originalFactId;
        this.newFactId = newFactId;
        this.originalContent = originalContent;
        this.newContent = newContent;
        this.correctedAt = Instant.now();
        this.originalVersion = originalVersion;
        this.newVersion = newVersion;
        this.correctedBy = correctedBy;
    }

    public String getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getUserId() { return userId; }
    public String getOriginalFactId() { return originalFactId; }
    public String getNewFactId() { return newFactId; }
    public String getOriginalContent() { return originalContent; }
    public String getNewContent() { return newContent; }
    public Instant getCorrectedAt() { return correctedAt; }
    public Integer getOriginalVersion() { return originalVersion; }
    public Integer getNewVersion() { return newVersion; }
    public String getCorrectedBy() { return correctedBy; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof FactCorrection other)) return false;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }
}
