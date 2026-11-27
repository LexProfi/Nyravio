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
package ai.evacortex.nyravio.folder;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface FolderMemberRepository extends JpaRepository<FolderMember, Long> {

    List<FolderMember> findAllByFolderIdOrderByPositionAscAddedAtAsc(String folderId);

    /** Batch fetch for all folders in one query — eliminates N+1. */
    List<FolderMember> findAllByFolderIdInOrderByFolderIdAscPositionAscAddedAtAsc(
            Collection<String> folderIds);

    Optional<FolderMember> findByFolderIdAndItemId(String folderId, String itemId);

    Optional<FolderMember> findByItemIdAndTenantId(String itemId, String tenantId);

    long countByFolderId(String folderId);

    @Modifying
    @Query("DELETE FROM FolderMember m WHERE m.folderId = :folderId "
            + "AND m.itemId = :itemId AND m.itemType = :itemType")
    int deleteByFolderIdAndItemIdAndItemType(@Param("folderId") String folderId,
                                              @Param("itemId") String itemId,
                                              @Param("itemType") String itemType);

    @Modifying
    @Query("DELETE FROM FolderMember m WHERE m.itemId = :itemId "
            + "AND m.tenantId = :tenantId AND m.ownerId = :ownerId")
    int deleteByItemIdAndTenantIdAndOwnerId(@Param("itemId") String itemId,
                                              @Param("tenantId") String tenantId,
                                              @Param("ownerId") String ownerId);

    @Modifying
    @Query("DELETE FROM FolderMember m WHERE m.itemId = :itemId "
            + "AND m.tenantId = :tenantId AND m.ownerId = :ownerId "
            + "AND m.itemType = :itemType")
    int deleteByItemIdAndTenantIdAndOwnerIdAndItemType(@Param("itemId") String itemId,
                                                        @Param("tenantId") String tenantId,
                                                        @Param("ownerId") String ownerId,
                                                        @Param("itemType") String itemType);

    Optional<FolderMember> findByItemIdAndTenantIdAndOwnerId(
            String itemId, String tenantId, String ownerId);

    @Modifying
    @Query("DELETE FROM FolderMember m WHERE m.itemId = :itemId "
            + "AND m.tenantId = :tenantId")
    int deleteByItemIdAndTenantId(@Param("itemId") String itemId,
                                   @Param("tenantId") String tenantId);

    @Modifying
    @Query("DELETE FROM FolderMember m WHERE m.folderId = :folderId")
    int deleteAllByFolderId(@Param("folderId") String folderId);
}
