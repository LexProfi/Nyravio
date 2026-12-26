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
package ai.evacortex.nyravio.chat;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ThreadRepository extends JpaRepository<ChatThread, String> {

    Optional<ChatThread> findByIdAndTenantId(String id, String tenantId);

    Optional<ChatThread> findByIdAndTenantIdAndOwnerId(String id, String tenantId, String ownerId);

    // A receipt is not a conversation edit. Avoid the entity's updatedAt callback.
    @Modifying
    @Query("update ChatThread t set t.unreadAnswerId = null, t.readRevision = t.readRevision + 1 "
            + "where t.id = :id and t.tenantId = :tenant and t.ownerId = :owner and t.unreadAnswerId = :answer")
    int acknowledge(@Param("id") String id, @Param("tenant") String tenant,
                    @Param("owner") String owner, @Param("answer") String answer);

    /** Serialize managed turns for a thread across browser tabs and servers. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM ChatThread t WHERE t.id = :id AND t.tenantId = :tenantId AND t.ownerId = :ownerId")
    Optional<ChatThread> lockOwned(@Param("id") String id,
            @Param("tenantId") String tenantId, @Param("ownerId") String ownerId);

    Page<ChatThread> findAllByTenantIdAndOwnerIdAndArchivedFalseOrderByUpdatedAtDesc(
            String tenantId, String ownerId, Pageable pageable);

    Page<ChatThread> findAllByProjectIdAndTenantIdAndOwnerIdAndArchivedFalseOrderByUpdatedAtDesc(
            String projectId, String tenantId, String ownerId, Pageable pageable);

    Page<ChatThread> findAllByTenantIdAndOwnerIdAndArchivedTrueOrderByUpdatedAtDesc(
            String tenantId, String ownerId, Pageable pageable);

    Optional<ChatThread> findByShareIdAndTenantId(String shareId, String tenantId);

    /** Resolve a shared thread by its globally unique share token (no tenant hint required). */
    Optional<ChatThread> findByShareId(String shareId);

    List<ChatThread> findAllByIdInAndTenantIdAndOwnerId(
            Collection<String> ids, String tenantId, String ownerId);

    @Modifying
    @Query("UPDATE ChatThread t SET t.projectId = null WHERE t.projectId = :projectId AND t.tenantId = :tenantId")
    int clearProjectId(@Param("projectId") String projectId,
                       @Param("tenantId") String tenantId);
}
