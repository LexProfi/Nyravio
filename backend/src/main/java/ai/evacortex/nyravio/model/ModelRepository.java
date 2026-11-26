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
package ai.evacortex.nyravio.model;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ModelRepository extends JpaRepository<RegisteredModel, String> {

    Optional<RegisteredModel> findByIdAndTenantId(String id, String tenantId);

    List<RegisteredModel> findAllByTenantIdAndDeletedFalse(String tenantId, Pageable pageable);

    boolean existsByTenantIdAndDeletedFalse(String tenantId);

    long countByTenantIdAndDeletedFalse(String tenantId);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT COUNT(m) FROM RegisteredModel m "
            + "WHERE m.tenantId = :tenantId AND m.deleted = false")
    long countForUpdateByTenantId(@Param("tenantId") String tenantId);

    @Query("SELECT m FROM RegisteredModel m "
            + "WHERE m.tenantId = :tenantId AND m.deleted = false "
            + "AND (m.createdAt > :afterCreatedAt "
            + "OR (m.createdAt = :afterCreatedAt AND m.id > :afterId)) "
            + "ORDER BY m.createdAt ASC, m.id ASC")
    List<RegisteredModel> findPageAfterCursor(
            @Param("tenantId") String tenantId,
            @Param("afterCreatedAt") Instant afterCreatedAt,
            @Param("afterId") String afterId,
            Pageable pageable);

    boolean existsByTenantIdAndDisplayNameAndDeletedFalse(String tenantId, String displayName);

    Optional<RegisteredModel> findFirstByTenantIdAndBaseModelIdAndDeletedFalseOrderByCreatedAtAsc(
            String tenantId, String baseModelId);

    List<RegisteredModel> findAllByTenantIdAndBaseModelIdAndDeletedFalse(
            String tenantId, String baseModelId, Pageable pageable);

    @Modifying(clearAutomatically = true)
    @Query("UPDATE RegisteredModel m SET m.defaultModel = false "
            + "WHERE m.tenantId = :tenantId AND m.defaultModel = true")
    void clearDefaultForTenant(@Param("tenantId") String tenantId);
}
