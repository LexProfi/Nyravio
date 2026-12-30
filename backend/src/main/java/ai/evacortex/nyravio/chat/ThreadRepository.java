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

    String SEARCH_SCOPE = """
            AND (ct.project_id IS NULL OR EXISTS (
                SELECT 1 FROM projects p JOIN users u ON u.id=ct.owner_id AND u.tenant_id=p.tenant_id
                WHERE p.id=ct.project_id AND p.tenant_id=ct.tenant_id AND u.enabled AND NOT p.archived
                AND (p.owner_id=ct.owner_id OR EXISTS (
                    SELECT 1 FROM project_members pm WHERE pm.project_id=p.id AND pm.user_id=ct.owner_id))))
            """;

    String VISIBLE = " (t.projectId is null or exists (select p.id from Project p "
            + "where p.id=t.projectId and p.tenantId=t.tenantId "
            + "and (p.ownerId=t.ownerId or exists (select m.id from ProjectMember m "
            + "where m.projectId=p.id and m.userId=t.ownerId)) "
            + "and exists (select u.id from User u where u.tenantId=t.tenantId and u.id=t.ownerId and u.enabled=true))) ";
    String OWNED = "select t from ChatThread t where t.tenantId=:tenantId and t.ownerId=:ownerId and " + VISIBLE;

    @Query("select t from ChatThread t where t.id=:id and t.tenantId=:tenantId and " + VISIBLE)
    Optional<ChatThread> findByIdAndTenantId(String id, String tenantId);

    @Query(OWNED + "and t.id=:id")
    Optional<ChatThread> findByIdAndTenantIdAndOwnerId(String id, String tenantId, String ownerId);

    // A receipt is not a conversation edit. Avoid the entity's updatedAt callback.
    @Modifying
    @Query("update ChatThread t set t.unreadAnswerId = null, t.readRevision = t.readRevision + 1 "
            + "where t.id = :id and t.tenantId = :tenant and t.ownerId = :owner and t.unreadAnswerId = :answer")
    int acknowledge(@Param("id") String id, @Param("tenant") String tenant,
                    @Param("owner") String owner, @Param("answer") String answer);

    /** Serialize managed turns for a thread across browser tabs and servers. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(OWNED + "and t.id=:id and (t.projectId is null or exists "
            + "(select p.id from Project p where p.id=t.projectId and p.archived=false))")
    Optional<ChatThread> lockOwned(@Param("id") String id,
            @Param("tenantId") String tenantId, @Param("ownerId") String ownerId);

    @Query(OWNED + "and t.archived=false order by t.updatedAt desc")
    Page<ChatThread> findAllByTenantIdAndOwnerIdAndArchivedFalseOrderByUpdatedAtDesc(
            String tenantId, String ownerId, Pageable pageable);

    @Query(OWNED + "and t.projectId=:projectId and t.archived=false order by t.updatedAt desc")
    Page<ChatThread> findAllByProjectIdAndTenantIdAndOwnerIdAndArchivedFalseOrderByUpdatedAtDesc(
            String projectId, String tenantId, String ownerId, Pageable pageable);

    @Query(OWNED + "and t.archived=true order by t.updatedAt desc")
    Page<ChatThread> findAllByTenantIdAndOwnerIdAndArchivedTrueOrderByUpdatedAtDesc(
            String tenantId, String ownerId, Pageable pageable);

    @Query(OWNED + "and t.id in :ids")
    List<ChatThread> findAllByIdInAndTenantIdAndOwnerId(
            Collection<String> ids, String tenantId, String ownerId);

}
