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
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import org.hibernate.annotations.JdbcType;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.type.descriptor.ValueBinder;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.jdbc.BasicBinder;
import org.hibernate.type.descriptor.jdbc.VarcharJdbcType;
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

    @Column(name = "extraction_version", length = 64)
    private String extractionVersion;

    @Column(name = "source_code_point_offset")
    private Integer sourceCodePointOffset;

    void setSourceProvenance(String version, int sourceOffset) {
        this.extractionVersion = version;
        this.sourceCodePointOffset = sourceOffset;
    }

    @Column(name = "embedding_space_key", length = 64)
    private String embeddingSpaceKey;

    @JdbcType(EmbeddingJdbcType.class)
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

    public void setEmbeddingSpaceKey(String key) { this.embeddingSpaceKey = key; }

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
    public static class EmbeddingJdbcType extends VarcharJdbcType {
        @Override
        public <T> ValueBinder<T> getBinder(JavaType<T> javaType) {
            return new BasicBinder<>(javaType, this) {
                @Override
                protected void doBind(PreparedStatement statement, T value, int index,
                                      WrapperOptions options) throws SQLException {
                    statement.setObject(index, javaType.unwrap(value, String.class, options),
                            bindingType(options));
                }

                @Override
                protected void doBind(CallableStatement statement, T value, String name,
                                      WrapperOptions options) throws SQLException {
                    statement.setObject(name, javaType.unwrap(value, String.class, options),
                            bindingType(options));
                }

                @Override
                protected void doBindNull(PreparedStatement statement, int index,
                                          WrapperOptions options) throws SQLException {
                    statement.setNull(index, bindingType(options));
                }

                @Override
                protected void doBindNull(CallableStatement statement, String name,
                                          WrapperOptions options) throws SQLException {
                    statement.setNull(name, bindingType(options));
                }
            };
        }

        // PostgreSQL infers either vector or text from the column when the parameter is untyped.
        private static int bindingType(WrapperOptions options) {
            return options.getDialect() instanceof PostgreSQLDialect ? Types.OTHER : Types.VARCHAR;
        }
    }

}
