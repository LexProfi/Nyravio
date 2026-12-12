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

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface ParseJobRepository extends JpaRepository<ParseJob, String> {

    @Modifying
    @Query("DELETE FROM ParseJob j WHERE j.fileId = :fileId AND j.tenantId = :tenantId")
    int deleteByFileAndTenant(@Param("fileId") String fileId, @Param("tenantId") String tenantId);

    Optional<ParseJob> findByFileId(String fileId);

    boolean existsByIdAndStatusAndGeneration(String id, JobStatus status, int generation);

    boolean existsByFileId(String fileId);

    List<ParseJob> findByStatusOrderByCreatedAtAsc(JobStatus status, Pageable pageable);

    @Query(value = "SELECT * FROM parse_jobs WHERE status = :#{#status.name()} "
            + "AND (next_retry_at IS NULL OR next_retry_at <= :now) "
            + "ORDER BY created_at ASC "
            + "LIMIT :limit "
            + "FOR UPDATE SKIP LOCKED",
            nativeQuery = true)
    List<ParseJob> findRetryablePending(@Param("status") JobStatus status,
                                         @Param("now") Instant now,
                                         @Param("limit") int limit);

    List<ParseJob> findByStatusAndStartedAtBefore(JobStatus status, Instant before, Pageable pageable);

    @Query("SELECT p FROM ParseJob p WHERE p.status = :status "
            + "AND p.startedAt < :before AND p.id > :afterId "
            + "ORDER BY p.id ASC")
    List<ParseJob> findStuckAfter(@Param("status") JobStatus status,
                                   @Param("before") Instant before,
                                   @Param("afterId") String afterId,
                                   Pageable pageable);

    @Query("SELECT p FROM ParseJob p WHERE p.status = :status "
            + "AND NOT EXISTS (SELECT i FROM IngestJob i WHERE i.fileId = p.fileId) "
            + "AND EXISTS (SELECT f FROM FileUpload f WHERE f.id = p.fileId AND f.tenantId = p.tenantId "
            + "AND f.corpusId IS NOT NULL AND f.status = ai.evacortex.nyravio.upload.FileUploadStatus.READY) "
            + "ORDER BY p.createdAt ASC")
    List<ParseJob> findUnbridgedByStatus(@Param("status") JobStatus status, Pageable pageable);

    @Modifying
    @Query("DELETE FROM ParseJob p WHERE p.fileId IN "
            + "(SELECT f.id FROM FileUpload f WHERE f.corpusId = :corpusId AND f.tenantId = :tenantId)")
    int deleteAllByCorpusFiles(@Param("corpusId") String corpusId,
                                @Param("tenantId") String tenantId);

    @Modifying
    @Query("UPDATE ParseJob p SET p.status = 'COMPLETED', "
            + "p.extractedText = :text, p.completedAt = :now "
            + "WHERE p.id = :id AND p.generation = :gen AND p.status = 'IN_PROGRESS'")
    int completeIfGeneration(@Param("id") String id,
                             @Param("gen") int generation,
                             @Param("text") String extractedText,
                             @Param("now") Instant now);

    @Modifying
    @Query("UPDATE ParseJob p SET p.status = 'FAILED', "
            + "p.errorMessage = :msg, p.completedAt = :now "
            + "WHERE p.id = :id AND p.generation = :gen AND p.status = 'IN_PROGRESS'")
    int failIfGeneration(@Param("id") String id,
                         @Param("gen") int generation,
                         @Param("msg") String errorMessage,
                         @Param("now") Instant now);

    /**
     * Atomically reset a stuck IN_PROGRESS job to PENDING if its generation
     * has not changed since the caller read it.  Prevents the recovery scheduler
     * from overwriting a concurrent processor's result.
     */
    @Modifying
    @Transactional
    @Query("UPDATE ParseJob p SET p.status = 'PENDING', p.startedAt = NULL, "
            + "p.resetCount = p.resetCount + 1, "
            + "p.checkpointCursor = NULL, p.chunksProcessed = 0 "
            + "WHERE p.id = :id AND p.generation = :gen AND p.status = 'IN_PROGRESS'")
    int resetIfInProgress(@Param("id") String id, @Param("gen") int generation);

    @Modifying
    @Transactional
    @Query("UPDATE ParseJob p SET p.status = 'FAILED', "
            + "p.errorMessage = :msg, p.completedAt = :now "
            + "WHERE p.id = :id AND p.generation = :gen AND p.status = 'IN_PROGRESS'")
    int failIfInProgress(@Param("id") String id,
                         @Param("gen") int generation,
                         @Param("msg") String errorMessage,
                         @Param("now") Instant now);

    @Modifying
    @Transactional
    @Query("UPDATE ParseJob p SET p.status = 'PENDING', p.startedAt = NULL, "
            + "p.retryCount = p.retryCount + 1, p.nextRetryAt = :nextRetry, "
            + "p.checkpointCursor = NULL, p.chunksProcessed = 0 "
            + "WHERE p.id = :id AND p.generation = :gen AND p.status = 'IN_PROGRESS'")
    int retryIfInProgress(@Param("id") String id,
                          @Param("gen") int generation,
                          @Param("nextRetry") Instant nextRetryAt);

    /** JOBS-01: Update checkpoint progress for resumable parsing. */
    @Modifying
    @Transactional
    @Query("UPDATE ParseJob p SET p.checkpointCursor = :cursor, "
            + "p.chunksProcessed = :processed "
            + "WHERE p.id = :id AND p.generation = :gen AND p.status = 'IN_PROGRESS'")
    int updateCheckpoint(@Param("id") String id,
                         @Param("gen") int generation,
                         @Param("cursor") String cursor,
                         @Param("processed") int processed);
}
