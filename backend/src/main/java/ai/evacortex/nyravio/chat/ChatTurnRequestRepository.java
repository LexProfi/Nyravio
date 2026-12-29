/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package ai.evacortex.nyravio.chat;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ChatTurnRequestRepository extends JpaRepository<ChatTurnRequest, String> {
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query(value = """
            INSERT INTO chat_turn_requests (id, tenant_id, owner_id, status, created_at, updated_at)
            VALUES (:id, :tenant, :owner, 'FAILED', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int preventAdmission(String id, String tenant, String owner);

    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query("""
            update ChatTurnRequest r set r.partialProvenance = :metadata
            where r.id = :id and r.tenantId = :tenant and r.ownerId = :owner and r.status = 'FAILED'
              and r.partialKey is not null and r.keptMessageId is null and r.partialProvenance is null
            """)
    int retainProvenance(String id, String tenant, String owner, String metadata);

    Optional<ChatTurnRequest> findFirstByThreadIdOrderByCreatedAtDesc(String threadId);

    List<ChatTurnRequest> findAllByStatus(String status);

    Optional<ChatTurnRequest> findFirstByThreadIdAndStatusOrderByCreatedAtDesc(
            String threadId, String status);

    boolean existsByIdAndTenantIdAndOwnerIdAndStatusIn(
            String id, String tenantId, String ownerId, java.util.Collection<String> statuses);

    /** Database-authoritative check after acquiring the conversation row lock. */
    boolean existsByIdAndTenantIdAndOwnerIdAndStatus(
            String id, String tenantId, String ownerId, String status);
}
