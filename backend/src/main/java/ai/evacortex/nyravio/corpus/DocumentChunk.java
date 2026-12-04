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
package ai.evacortex.nyravio.corpus;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A single chunk of text extracted from a document during the ingest stage.
 *
 * <p>Each chunk carries structural metadata (index, character offset, length)
 * that enables the retrieval layer to attribute retrieved chunks back to
 * specific positions within the source document.
 */
@Entity
@Table(name = "document_chunks")
public class DocumentChunk {

    @Id
    @Column(nullable = false, length = 36)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "file_id", nullable = false, length = 255)
    private String fileId;

    @Column(name = "corpus_id", nullable = false, length = 36)
    private String corpusId;

    @Column(name = "ingest_job_id", nullable = false, length = 36)
    private String ingestJobId;

    @Column(name = "chunk_index", nullable = false)
    private int chunkIndex;

    @Column(name = "text_content", nullable = false, columnDefinition = "TEXT")
    private String textContent;

    @Column(name = "char_offset", nullable = false)
    private int charOffset;

    @Column(name = "char_length", nullable = false)
    private int charLength;

    @Column(name = "embedding_space_key", length = 255)
    private String embeddingSpaceKey;

    @Column(name = "extraction_version", length = 64)
    private String extractionVersion;

    @Column(name = "start_codepoint")
    private Integer startCodepoint;

    @Column(name = "end_codepoint")
    private Integer endCodepoint;

    @Column(name = "generation_id")
    private Long generationId;

    // Actual column type: vector(1536) on PostgreSQL, TEXT on H2 (see V34 migration).
    // Stored as pgvector text format "[0.1,0.2,...]" — auto-cast by PostgreSQL.
    @Column(name = "embedding", columnDefinition = "TEXT")
    private String embedding;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected DocumentChunk() {}

    public DocumentChunk(String tenantId, String fileId, String corpusId,
                         String ingestJobId, int chunkIndex, String textContent,
                         int charOffset, int charLength) {
        this.id = UUID.randomUUID().toString();
        this.tenantId = tenantId;
        this.fileId = fileId;
        this.corpusId = corpusId;
        this.ingestJobId = ingestJobId;
        this.chunkIndex = chunkIndex;
        this.textContent = textContent;
        this.charOffset = charOffset;
        this.charLength = charLength;
        this.createdAt = Instant.now();
    }

    public DocumentChunk(String tenantId, String fileId, String corpusId,
                         String ingestJobId, int chunkIndex, String textContent,
                         int charOffset, int charLength,
                         Integer startCodepoint, Integer endCodepoint,
                         String embeddingSpaceKey, String extractionVersion,
                         Long generationId) {
        this(tenantId, fileId, corpusId, ingestJobId, chunkIndex, textContent,
                charOffset, charLength);
        this.startCodepoint = startCodepoint;
        this.endCodepoint = endCodepoint;
        this.embeddingSpaceKey = embeddingSpaceKey;
        this.extractionVersion = extractionVersion;
        this.generationId = generationId;
    }

    @PrePersist
    void prePersist() {
        if (id == null) {
            id = UUID.randomUUID().toString();
        }
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public String getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getFileId() { return fileId; }
    public String getCorpusId() { return corpusId; }
    public String getIngestJobId() { return ingestJobId; }
    public int getChunkIndex() { return chunkIndex; }
    public String getTextContent() { return textContent; }
    public int getCharOffset() { return charOffset; }
    public int getCharLength() { return charLength; }
    public String getEmbeddingSpaceKey() { return embeddingSpaceKey; }
    public void setEmbeddingSpaceKey(String embeddingSpaceKey) {
        this.embeddingSpaceKey = embeddingSpaceKey;
    }
    public String getExtractionVersion() { return extractionVersion; }
    public void setExtractionVersion(String extractionVersion) {
        this.extractionVersion = extractionVersion;
    }
    public Integer getStartCodepoint() { return startCodepoint; }
    public void setStartCodepoint(Integer startCodepoint) {
        this.startCodepoint = startCodepoint;
    }
    public Integer getEndCodepoint() { return endCodepoint; }
    public void setEndCodepoint(Integer endCodepoint) {
        this.endCodepoint = endCodepoint;
    }
    public Long getGenerationId() { return generationId; }
    public void setGenerationId(Long generationId) {
        this.generationId = generationId;
    }
    public String getEmbedding() { return embedding; }
    public Instant getCreatedAt() { return createdAt; }

    public void setEmbedding(String embedding) {
        this.embedding = embedding;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof DocumentChunk other)) return false;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return "DocumentChunk{id='" + id + "', fileId='" + fileId
                + "', chunkIndex=" + chunkIndex + "}";
    }
}
