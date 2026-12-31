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
package ai.evacortex.nyravio.project;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProjectRepository extends JpaRepository<Project, String> {

    Optional<Project> findByIdAndTenantId(String id, String tenantId);

    @Lock(LockModeType.PESSIMISTIC_READ)
    java.util.List<Project> findByTenantIdAndIdInOrderById(String tenantId, java.util.List<String> ids);

    // Serialize admission with archival until the thread insert commits.
    @Lock(LockModeType.PESSIMISTIC_READ)
    Optional<Project> findByIdAndTenantIdAndArchivedFalse(String id, String tenantId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Project> findForUpdateByIdAndTenantId(String id, String tenantId);

    @Query(value = "SELECT DISTINCT p FROM Project p LEFT JOIN ProjectMember pm ON pm.projectId = p.id "
            + "WHERE p.tenantId = :tenantId AND p.archived = false "
            + "AND (p.ownerId = :userId OR pm.userId = :userId) "
            + "ORDER BY p.updatedAt DESC",
            countQuery = "SELECT COUNT(DISTINCT p.id) FROM Project p LEFT JOIN ProjectMember pm ON pm.projectId = p.id "
                    + "WHERE p.tenantId = :tenantId AND p.archived = false "
                    + "AND (p.ownerId = :userId OR pm.userId = :userId)")
    Page<Project> findAccessibleProjects(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            Pageable pageable);

    @Query("""
            select p from Project p where p.tenantId=:tenant and p.archived=true
              and (p.ownerId=:user or exists (select m from ProjectMember m where m.projectId=p.id and m.userId=:user))
            order by p.updatedAt desc, p.id
            """)
    Page<Project> archived(@Param("tenant") String tenant, @Param("user") String user, Pageable pageable);

    Page<Project> findByTenantIdAndArchivedTrueAndDeletionRequestedTrueOrderByUpdatedAtAscIdAsc(
            String tenantId, Pageable pageable);
}
