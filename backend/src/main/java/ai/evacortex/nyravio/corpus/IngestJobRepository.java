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
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface IngestJobRepository extends JpaRepository<IngestJob, String> {

    Optional<IngestJob> findByFileId(String fileId);

    boolean existsByFileId(String fileId);

    List<IngestJob> findByStatusOrderByCreatedAtAsc(JobStatus status, Pageable pageable);

    @Query("SELECT i FROM IngestJob i WHERE i.status = :status "
            + "AND (i.nextRetryAt IS NULL OR i.nextRetryAt <= :now) "
            + "ORDER BY i.createdAt ASC")
    List<IngestJob> findRetryablePending(@Param("status") JobStatus status,
                                          @Param("now") Instant now, Pageable pageable);

    List<IngestJob> findByStatusAndStartedAtBefore(JobStatus status, Instant before);

    List<IngestJob> findAllByCorpusId(String corpusId);
}
