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
package ai.evacortex.nyravio.upload;

import ai.evacortex.nyravio.corpus.FileIngestionStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;

@Entity
@Table(name = "file_uploads")
public class FileUpload {

    @Id
    @Column(nullable = false, length = 255)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "owner_id", nullable = false, length = 255)
    private String ownerId;

    @Column(name = "original_filename", nullable = false, length = 500)
    private String originalFilename;

    @Column(name = "storage_path", nullable = false, length = 1000)
    private String storagePath;

    @Column(name = "file_size", nullable = false)
    private long fileSize;

    @Column(name = "content_type", nullable = false, length = 128)
    private String contentType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private FileUploadStatus status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "corpus_id", length = 36)
    private String corpusId;

    @Enumerated(EnumType.STRING)
    @Column(name = "ingestion_status", nullable = false, length = 20)
    private FileIngestionStatus ingestionStatus;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected FileUpload() {}

    public FileUpload(String id, String tenantId, String ownerId, String originalFilename,
                      String storagePath, long fileSize, String contentType) {
        this.id = id;
        this.tenantId = tenantId;
        this.ownerId = ownerId;
        this.originalFilename = originalFilename;
        this.storagePath = storagePath;
        this.fileSize = fileSize;
        this.contentType = contentType;
        this.status = FileUploadStatus.READY;
        this.ingestionStatus = FileIngestionStatus.UPLOADED;
        this.createdAt = Instant.now();
    }

    @PrePersist
    void onPrePersist() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
        if (this.status == null) {
            this.status = FileUploadStatus.READY;
        }
        if (this.ingestionStatus == null) {
            this.ingestionStatus = FileIngestionStatus.UPLOADED;
        }
    }

    public String getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getOwnerId() { return ownerId; }
    public String getOriginalFilename() { return originalFilename; }
    public String getStoragePath() { return storagePath; }
    public long getFileSize() { return fileSize; }
    public String getContentType() { return contentType; }
    public FileUploadStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getDeletedAt() { return deletedAt; }

    public String getCorpusId() { return corpusId; }
    public FileIngestionStatus getIngestionStatus() { return ingestionStatus; }

    public void assignToCorpus(String corpusId) {
        this.corpusId = corpusId;
    }

    /**
     * Advance ingestion status forward only (UPLOADED → PROCESSING →
     * INDEXED/PARTIALLY_INDEXED). Silently ignores backward transitions
     * so a stale writer cannot demote an already-indexed file.
     */
    public void advanceIngestionStatus(FileIngestionStatus status) {
        if (this.ingestionStatus == FileIngestionStatus.FAILED
                || this.ingestionStatus == FileIngestionStatus.INDEXED) {
            return;
        }
        if (this.ingestionStatus == FileIngestionStatus.PARTIALLY_INDEXED
                && status == FileIngestionStatus.PROCESSING) {
            return;
        }
        this.ingestionStatus = status;
    }

    public void markIngestionFailed() {
        this.ingestionStatus = FileIngestionStatus.FAILED;
    }

    public void markDeleted() {
        this.status = FileUploadStatus.DELETED;
        this.deletedAt = Instant.now();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof FileUpload other)) return false;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return "FileUpload{id='" + id + "', filename='" + originalFilename
                + "', status=" + status + "}";
    }
}
