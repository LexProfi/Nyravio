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

    @Modifying
    @Query("DELETE FROM EventLogEntry e WHERE e.createdAt < :cutoff")
    int deleteOlderThan(@Param("cutoff") Instant cutoff);
}
