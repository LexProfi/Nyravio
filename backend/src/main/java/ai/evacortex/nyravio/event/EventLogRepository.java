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
package ai.evacortex.nyravio.event;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EventLogRepository extends JpaRepository<EventLogEntry, Long> {

    @Query("SELECT e FROM EventLogEntry e WHERE e.tenantId = :tenantId "
            + "AND e.sequenceNumber > :afterSequence "
            + "ORDER BY e.sequenceNumber ASC")
    List<EventLogEntry> findAfterSequence(@Param("tenantId") String tenantId,
                                          @Param("afterSequence") long afterSequence);

    @Query("SELECT e FROM EventLogEntry e WHERE e.tenantId = :tenantId "
            + "AND e.sequenceNumber > :afterSequence "
            + "ORDER BY e.sequenceNumber ASC")
    List<EventLogEntry> findAfterSequencePaged(@Param("tenantId") String tenantId,
                                               @Param("afterSequence") long afterSequence,
                                               Pageable pageable);

    default List<EventLogEntry> findAfterSequenceBounded(String tenantId, long afterSequence, int limit) {
        return findAfterSequencePaged(tenantId, afterSequence,
                org.springframework.data.domain.PageRequest.of(0, limit));
    }

    @Query("SELECT MIN(e.sequenceNumber) FROM EventLogEntry e WHERE e.tenantId = :tenantId")
    Optional<Long> findMinSequence(@Param("tenantId") String tenantId);

    @Modifying
    @Query("DELETE FROM EventLogEntry e WHERE e.createdAt < :cutoff")
    int deleteOlderThan(@Param("cutoff") Instant cutoff);

    @Modifying
    @Query(value = "DELETE FROM event_log WHERE id IN "
            + "(SELECT id FROM event_log WHERE created_at < :cutoff LIMIT :batchSize)",
            nativeQuery = true)
    int deleteOlderThanBatchPostgres(@Param("cutoff") Instant cutoff, @Param("batchSize") int batchSize);

    @Modifying
    @Query(value = "DELETE FROM event_log WHERE id IN "
            + "(SELECT id FROM event_log WHERE created_at < :cutoff FETCH FIRST :batchSize ROWS ONLY)",
            nativeQuery = true)
    int deleteOlderThanBatchH2(@Param("cutoff") Instant cutoff, @Param("batchSize") int batchSize);

    default int deleteOlderThanBatch(Instant cutoff, int batchSize) {
        try {
            return deleteOlderThanBatchPostgres(cutoff, batchSize);
        } catch (Exception e) {
            return deleteOlderThanBatchH2(cutoff, batchSize);
        }
    }
}
