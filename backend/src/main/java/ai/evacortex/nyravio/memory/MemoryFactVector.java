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

import ai.evacortex.nyravio.embedding.EmbeddingJdbcType;
import ai.evacortex.nyravio.embedding.VectorSerializer;
import jakarta.persistence.Column;
import org.hibernate.annotations.JdbcType;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * Stores an embedding vector for a {@link UserFact} to enable
 * semantic similarity retrieval.
 */
@Entity
@Table(name = "memory_fact_vectors")
public class MemoryFactVector {

    @Id
    @Column(name = "fact_id", nullable = false, length = 255)
    private String factId;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @JdbcType(EmbeddingJdbcType.class)
    @Column(nullable = false, columnDefinition = "TEXT")
    private String embedding;

    @Column(name = "model_id", nullable = false, length = 128)
    private String modelId;

    @Column(nullable = false)
    private int dimensions;

    @Column(name = "fact_version", nullable = false)
    private int factVersion;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected MemoryFactVector() {}

    public MemoryFactVector(String factId, String tenantId,
                            byte[] embedding, String modelId, int dimensions) {
        this(factId, tenantId, embedding, modelId, dimensions, 0);
    }

    public MemoryFactVector(String factId, String tenantId,
                            byte[] embedding, String modelId,
                            int dimensions, int factVersion) {
        this(factId, tenantId, MemoryVectorService.bytesToVector(embedding, dimensions),
                modelId, dimensions, factVersion);
    }

    MemoryFactVector(String factId, String tenantId, float[] embedding, String modelId,
                     int dimensions, int factVersion) {
        this.factId = factId;
        this.tenantId = tenantId;
        setEmbedding(embedding);
        this.modelId = modelId;
        this.dimensions = dimensions;
        this.factVersion = factVersion;
        this.createdAt = Instant.now();
    }

    public String getFactId() { return factId; }
    public String getTenantId() { return tenantId; }
    float[] vector() { return VectorSerializer.deserialize(embedding); }
    public String getModelId() { return modelId; }
    public int getDimensions() { return dimensions; }
    public int getFactVersion() { return factVersion; }
    public Instant getCreatedAt() { return createdAt; }

    void setEmbedding(float[] values) {
        embedding = VectorSerializer.serialize(values);
    }
    public void setModelId(String modelId) { this.modelId = modelId; }
    public void setDimensions(int dimensions) { this.dimensions = dimensions; }
    public void setFactVersion(int factVersion) { this.factVersion = factVersion; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
