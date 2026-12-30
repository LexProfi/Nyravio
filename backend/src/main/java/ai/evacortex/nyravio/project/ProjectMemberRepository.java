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

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProjectMemberRepository extends JpaRepository<ProjectMember, String> {

    @Modifying
    @Query("""
            insert into ProjectMember (id, projectId, userId, roleLabel, joinedAt)
            values (:#{#member.id}, :#{#member.projectId}, :#{#member.userId},
                    :#{#member.roleLabel}, :#{#member.joinedAt})
            on conflict (projectId, userId) do nothing
            """)
    int insertIfAbsent(@Param("member") ProjectMember member);

    List<ProjectMember> findAllByProjectId(String projectId, Pageable pageable);

    Optional<ProjectMember> findByProjectIdAndUserId(String projectId, String userId);

    List<ProjectMember> findAllByProjectIdInAndUserIdIn(
            Collection<String> projectIds, Collection<String> userIds);

    boolean existsByProjectIdAndUserId(String projectId, String userId);

    interface MemberCount {
        String getProjectId();
        long getTotal();
    }

    @Query("select m.projectId as projectId, count(m) as total from ProjectMember m "
            + "join Project p on p.id=m.projectId where p.tenantId=:tenant and m.projectId in :ids group by m.projectId")
    List<MemberCount> counts(String tenant, List<String> ids);

    long countByProjectId(String projectId);

    @Query("SELECT pm.userId FROM ProjectMember pm WHERE pm.projectId = :projectId")
    List<String> findAllUserIdsByProjectId(@Param("projectId") String projectId);

    @Query("SELECT pm.projectId FROM ProjectMember pm "
            + "JOIN Project p ON p.id = pm.projectId "
            + "WHERE pm.userId = :userId AND p.tenantId = :tenantId")
    List<String> findProjectIdsByUserIdAndTenantId(
            @Param("userId") String userId,
            @Param("tenantId") String tenantId);

    @Modifying
    @Query("DELETE FROM ProjectMember pm WHERE pm.projectId = :projectId")
    void deleteAllByProjectId(@Param("projectId") String projectId);
}
