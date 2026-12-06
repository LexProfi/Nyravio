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
package ai.evacortex.nyravio.memory;

import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface MemoryOperationLedgerRepository
        extends JpaRepository<MemoryOperationLedgerEntry, String> {

    /**
     * Find non-tombstone entries that have expired — ready for tombstone transition.
     */
    List<MemoryOperationLedgerEntry> findByTenantIdAndTombstoneFalseAndExpiresAtBefore(
            String tenantId, Instant cutoff);

    /**
     * Delete tombstone entries whose tombstone retention has expired.
     */
    @Modifying
    @Query("DELETE FROM MemoryOperationLedgerEntry e "
            + "WHERE e.tenantId = :tenantId AND e.tombstone = true "
            + "AND e.tombstoneExpiresAt < :cutoff")
    int deleteByTenantIdAndTombstoneTrueAndTombstoneExpiresAtBefore(
            String tenantId, Instant cutoff);
}
