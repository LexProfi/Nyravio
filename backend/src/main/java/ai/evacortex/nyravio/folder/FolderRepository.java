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

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface FolderRepository extends JpaRepository<Folder, String> {

    Optional<Folder> findByIdAndTenantId(String id, String tenantId);

    List<Folder> findAllByTenantIdAndOwnerId(String tenantId, String ownerId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT f FROM Folder f WHERE f.tenantId = :tenantId AND f.ownerId = :ownerId ORDER BY f.createdAt")
    List<Folder> findAllByTenantIdAndOwnerIdForUpdate(@Param("tenantId") String tenantId,
                                                       @Param("ownerId") String ownerId);

    long countByTenantIdAndOwnerId(String tenantId, String ownerId);
}
