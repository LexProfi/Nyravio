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

public interface ParseJobRepository extends JpaRepository<ParseJob, String> {

    Optional<ParseJob> findByFileId(String fileId);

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

    List<ParseJob> findByStatusAndStartedAtBefore(JobStatus status, Instant before);

    @Query("SELECT p FROM ParseJob p WHERE p.status = :status "
            + "AND NOT EXISTS (SELECT i FROM IngestJob i WHERE i.fileId = p.fileId) "
            + "AND EXISTS (SELECT f FROM FileUpload f WHERE f.id = p.fileId AND f.corpusId IS NOT NULL) "
            + "ORDER BY p.createdAt ASC")
    List<ParseJob> findUnbridgedByStatus(@Param("status") JobStatus status, Pageable pageable);

    @Modifying
    @Query("DELETE FROM ParseJob p WHERE p.fileId IN "
            + "(SELECT f.id FROM FileUpload f WHERE f.corpusId = :corpusId)")
    int deleteAllByCorpusFiles(@Param("corpusId") String corpusId);
}
