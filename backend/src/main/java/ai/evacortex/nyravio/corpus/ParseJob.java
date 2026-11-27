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
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "parse_jobs")
public class ParseJob {

    @Id
    @Column(nullable = false, length = 36)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "file_id", nullable = false, length = 255)
    private String fileId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private JobStatus status;

    @Column(name = "extracted_text", columnDefinition = "TEXT")
    private String extractedText;

    @Column(name = "error_message", length = 2000)
    private String errorMessage;

    @Column(name = "retry_count", nullable = false)
    private int retryCount;

    @Column(name = "reset_count", nullable = false)
    private int resetCount;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "next_retry_at")
    private Instant nextRetryAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "generation", nullable = false)
    private int generation;

    @Column(name = "checkpoint_cursor", length = 255)
    private String checkpointCursor;

    @Column(name = "chunks_processed", nullable = false)
    private int chunksProcessed;

    private static final long[] BACKOFF_DELAYS_SECONDS = {5, 15, 45};

    protected ParseJob() {}

    public ParseJob(String tenantId, String fileId) {
        this.id = UUID.randomUUID().toString();
        this.tenantId = tenantId;
        this.fileId = fileId;
        this.status = JobStatus.PENDING;
        this.retryCount = 0;
        this.resetCount = 0;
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
        if (status == null) {
            status = JobStatus.PENDING;
        }
    }

    public void markInProgress() {
        this.status = JobStatus.IN_PROGRESS;
        this.startedAt = Instant.now();
        this.generation++;
    }

    public void markCompleted(String extractedText) {
        this.status = JobStatus.COMPLETED;
        this.extractedText = extractedText;
        this.completedAt = Instant.now();
    }

    public void markFailed(String errorMessage) {
        this.status = JobStatus.FAILED;
        this.errorMessage = boundErrorMessage(errorMessage);
        this.completedAt = Instant.now();
    }

    public void resetToPending() {
        this.status = JobStatus.PENDING;
        this.startedAt = null;
        this.resetCount++;
        this.checkpointCursor = null;
        this.chunksProcessed = 0;
    }

    public void incrementRetryCount() {
        int idx = Math.min(this.retryCount, BACKOFF_DELAYS_SECONDS.length - 1);
        this.nextRetryAt = Instant.now().plusSeconds(BACKOFF_DELAYS_SECONDS[idx]);
        this.retryCount++;
        this.status = JobStatus.PENDING;
        this.startedAt = null;
        this.checkpointCursor = null;
        this.chunksProcessed = 0;
    }

    public void resetForReingestion() {
        this.status = JobStatus.PENDING;
        this.extractedText = null;
        this.errorMessage = null;
        this.retryCount = 0;
        this.resetCount = 0;
        this.nextRetryAt = null;
        this.startedAt = null;
        this.completedAt = null;
        this.checkpointCursor = null;
        this.chunksProcessed = 0;
    }

    private static String boundErrorMessage(String msg) {
        if (msg == null) return null;
        return msg.length() > 2000 ? msg.substring(0, 2000) : msg;
    }

    public String getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getFileId() { return fileId; }
    public JobStatus getStatus() { return status; }
    public String getExtractedText() { return extractedText; }
    public String getErrorMessage() { return errorMessage; }
    public int getRetryCount() { return retryCount; }
    public int getResetCount() { return resetCount; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getCompletedAt() { return completedAt; }
    public Instant getNextRetryAt() { return nextRetryAt; }
    public Instant getCreatedAt() { return createdAt; }
    public int getGeneration() { return generation; }
    public String getCheckpointCursor() { return checkpointCursor; }
    public int getChunksProcessed() { return chunksProcessed; }

    public void updateCheckpoint(String cursor, int processed) {
        this.checkpointCursor = cursor;
        this.chunksProcessed = processed;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ParseJob other)) return false;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return "ParseJob{id='" + id + "', fileId='" + fileId + "', status=" + status + "}";
    }
}
