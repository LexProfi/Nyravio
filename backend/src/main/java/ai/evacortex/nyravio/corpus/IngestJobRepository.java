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

public interface IngestJobRepository extends JpaRepository<IngestJob, String> {

    @Modifying
    @Query("DELETE FROM IngestJob j WHERE j.fileId = :fileId AND j.tenantId = :tenantId")
    int deleteByFileAndTenant(@Param("fileId") String fileId, @Param("tenantId") String tenantId);

    Optional<IngestJob> findByFileId(String fileId);

    boolean existsByFileId(String fileId);

    List<IngestJob> findByStatusOrderByCreatedAtAsc(JobStatus status, Pageable pageable);

    /**
     * Atomically claims a batch of retryable pending jobs using
     * {@code FOR UPDATE SKIP LOCKED}, preventing duplicate processing
     * when multiple scheduler instances or threads run concurrently.
     */
    @Query(value = "SELECT * FROM ingest_jobs WHERE status = :#{#status.name()} "
            + "AND (next_retry_at IS NULL OR next_retry_at <= :now) "
            + "ORDER BY created_at ASC "
            + "LIMIT :limit "
            + "FOR UPDATE SKIP LOCKED",
            nativeQuery = true)
    List<IngestJob> findRetryablePending(@Param("status") JobStatus status,
                                          @Param("now") Instant now,
                                          @Param("limit") int limit);

    @Query("SELECT i FROM IngestJob i WHERE i.status = :status "
            + "AND (i.nextRetryAt IS NULL OR i.nextRetryAt <= :now) "
            + "ORDER BY i.createdAt ASC")
    List<IngestJob> findRetryablePendingUnlocked(@Param("status") JobStatus status,
                                                   @Param("now") Instant now, Pageable pageable);

    List<IngestJob> findByStatusAndStartedAtBefore(JobStatus status, Instant before, Pageable pageable);

    @Query("SELECT i FROM IngestJob i WHERE i.status = :status "
            + "AND i.startedAt < :before AND i.id > :afterId "
            + "ORDER BY i.id ASC")
    List<IngestJob> findStuckAfter(@Param("status") JobStatus status,
                                    @Param("before") Instant before,
                                    @Param("afterId") String afterId,
                                    Pageable pageable);

    @Modifying
    @Query("DELETE FROM IngestJob i WHERE i.corpusId = :corpusId AND i.tenantId = :tenantId")
    int deleteAllByCorpusIdBulk(@Param("corpusId") String corpusId,
                                @Param("tenantId") String tenantId);

    @Modifying
    @Query("UPDATE IngestJob i SET i.status = 'COMPLETED', i.completedAt = :now "
            + "WHERE i.id = :id AND i.generation = :gen AND i.status = 'IN_PROGRESS'")
    int completeIfGeneration(@Param("id") String id,
                             @Param("gen") int generation,
                             @Param("now") Instant now);

    @Modifying
    @Query("UPDATE IngestJob i SET i.status = 'FAILED', "
            + "i.errorMessage = :msg, i.completedAt = :now "
            + "WHERE i.id = :id AND i.generation = :gen AND i.status = 'IN_PROGRESS'")
    int failIfGeneration(@Param("id") String id,
                         @Param("gen") int generation,
                         @Param("msg") String errorMessage,
                         @Param("now") Instant now);

    @Modifying
    @Transactional
    @Query("UPDATE IngestJob i SET i.status = 'PENDING', i.startedAt = NULL "
            + "WHERE i.id = :id AND i.generation = :gen AND i.status = 'IN_PROGRESS'")
    int deferIfInProgress(@Param("id") String id, @Param("gen") int generation);

    @Modifying
    @Transactional
    @Query("UPDATE IngestJob i SET i.status = 'PENDING', i.startedAt = NULL, "
            + "i.resetCount = i.resetCount + 1, "
            + "i.checkpointCursor = NULL, i.chunksProcessed = 0 "
            + "WHERE i.id = :id AND i.generation = :gen AND i.status = 'IN_PROGRESS'")
    int resetIfInProgress(@Param("id") String id, @Param("gen") int generation);

    @Modifying
    @Transactional
    @Query("UPDATE IngestJob i SET i.status = 'FAILED', "
            + "i.errorMessage = :msg, i.completedAt = :now "
            + "WHERE i.id = :id AND i.generation = :gen AND i.status = 'IN_PROGRESS'")
    int failIfInProgress(@Param("id") String id,
                         @Param("gen") int generation,
                         @Param("msg") String errorMessage,
                         @Param("now") Instant now);

    @Modifying
    @Transactional
    @Query("UPDATE IngestJob i SET i.status = 'PENDING', i.startedAt = NULL, "
            + "i.retryCount = i.retryCount + 1, i.nextRetryAt = :nextRetry, "
            + "i.checkpointCursor = NULL, i.chunksProcessed = 0 "
            + "WHERE i.id = :id AND i.generation = :gen AND i.status = 'IN_PROGRESS'")
    int retryIfInProgress(@Param("id") String id,
                          @Param("gen") int generation,
                          @Param("nextRetry") Instant nextRetryAt);

    /** JOBS-01: Update checkpoint progress for resumable ingestion. */
    @Modifying
    @Transactional
    @Query("UPDATE IngestJob i SET i.checkpointCursor = :cursor, "
            + "i.chunksProcessed = :processed "
            + "WHERE i.id = :id AND i.generation = :gen AND i.status = 'IN_PROGRESS'")
    int updateCheckpoint(@Param("id") String id,
                         @Param("gen") int generation,
                         @Param("cursor") String cursor,
                         @Param("processed") int processed);
}
