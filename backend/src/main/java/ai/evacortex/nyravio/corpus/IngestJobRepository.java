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

public interface IngestJobRepository extends JpaRepository<IngestJob, String> {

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

    List<IngestJob> findByStatusAndStartedAtBefore(JobStatus status, Instant before);

    List<IngestJob> findAllByCorpusId(String corpusId);

    @Modifying
    @Query("DELETE FROM IngestJob i WHERE i.corpusId = :corpusId")
    int deleteAllByCorpusIdBulk(@Param("corpusId") String corpusId);
}
