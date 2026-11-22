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
package ai.evacortex.nyravio.group;

import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface GroupMemberRepository extends JpaRepository<GroupMember, String> {

    List<GroupMember> findAllByGroupId(String groupId, Pageable pageable);

    Optional<GroupMember> findByGroupIdAndUserId(String groupId, String userId);

    boolean existsByGroupIdAndUserId(String groupId, String userId);

    @Query("SELECT gm.groupId FROM GroupMember gm JOIN Group g ON g.id = gm.groupId "
            + "WHERE gm.userId = :userId AND g.tenantId = :tenantId")
    List<String> findGroupIdsByUserIdAndTenantId(@Param("userId") String userId,
                                                  @Param("tenantId") String tenantId);

    @Query("SELECT gm.userId FROM GroupMember gm WHERE gm.groupId = :groupId")
    List<String> findUserIdsByGroupId(@Param("groupId") String groupId, Pageable pageable);

    @Query("SELECT gm.userId FROM GroupMember gm WHERE gm.groupId = :groupId")
    List<String> findAllUserIdsByGroupId(@Param("groupId") String groupId);

    long countByGroupId(String groupId);

    void deleteAllByGroupId(String groupId);
}
