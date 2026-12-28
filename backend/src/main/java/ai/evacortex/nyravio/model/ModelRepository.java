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

    /**
     * DB-side visibility predicate for non-admin users. Excludes OPERATOR_ONLY,
     * restricts PRIVATE to owner, and restricts GROUP_RESTRICTED to owner or
     * users whose group membership intersects the model's access_group_ids JSON array.
     */
    String VISIBLE = "m.visibility <> ai.evacortex.nyravio.model.ModelVisibility.OPERATOR_ONLY "
            + "AND (m.visibility <> ai.evacortex.nyravio.model.ModelVisibility.PRIVATE "
            + "OR m.ownerId = :userId) "
            + "AND (m.visibility <> ai.evacortex.nyravio.model.ModelVisibility.GROUP_RESTRICTED "
            + "OR m.ownerId = :userId "
            + "OR EXISTS (SELECT gm FROM GroupMember gm "
            + "JOIN Group g ON g.id = gm.groupId "
            + "WHERE gm.userId = :userId AND g.tenantId = :tenantId "
            + "AND m.accessGroupIds LIKE CONCAT('%\"', gm.groupId, '\"%')))";

    Optional<RegisteredModel> findByIdAndTenantId(String id, String tenantId);

    boolean existsByTenantId(String tenantId);

    boolean existsByTenantIdAndDeletedFalse(String tenantId);

    long countByTenantIdAndDeletedFalse(String tenantId);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT COUNT(m) FROM RegisteredModel m "
            + "WHERE m.tenantId = :tenantId AND m.deleted = false")
    long countForUpdateByTenantId(@Param("tenantId") String tenantId);

    String ADMIN_FILTER = "WHERE m.tenantId = :tenantId AND (:includeDeleted = true OR m.deleted = false) ";

    @Query("SELECT m FROM RegisteredModel m " + ADMIN_FILTER)
    List<RegisteredModel> findAdminPage(@Param("tenantId") String tenantId,
                                        @Param("includeDeleted") boolean includeDeleted,
                                        Pageable pageable);

    @Query("SELECT m FROM RegisteredModel m " + ADMIN_FILTER
            + "AND (m.createdAt > :afterCreatedAt "
            + "OR (m.createdAt = :afterCreatedAt AND m.id > :afterId)) "
            + "ORDER BY m.createdAt ASC, m.id ASC")
    List<RegisteredModel> findPageAfterCursor(
            @Param("tenantId") String tenantId,
            @Param("includeDeleted") boolean includeDeleted,
            @Param("afterCreatedAt") Instant afterCreatedAt,
            @Param("afterId") String afterId,
            Pageable pageable);

    @Query("SELECT m FROM RegisteredModel m "
            + "WHERE m.tenantId = :tenantId AND m.deleted = false AND " + VISIBLE + " "
            + "ORDER BY m.createdAt ASC, m.id ASC")
    List<RegisteredModel> findVisiblePage(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            Pageable pageable);

    @Query("SELECT m FROM RegisteredModel m "
            + "WHERE m.tenantId = :tenantId AND m.deleted = false "
            + "AND (m.createdAt > :afterCreatedAt "
            + "OR (m.createdAt = :afterCreatedAt AND m.id > :afterId)) "
            + "AND " + VISIBLE + " "
            + "ORDER BY m.createdAt ASC, m.id ASC")
    List<RegisteredModel> findVisiblePageAfterCursor(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("afterCreatedAt") Instant afterCreatedAt,
            @Param("afterId") String afterId,
            Pageable pageable);

    @Query("SELECT m FROM RegisteredModel m "
            + "WHERE m.tenantId = :tenantId AND m.baseModelId = :baseModelId "
            + "AND m.deleted = false AND " + VISIBLE + " "
            + "ORDER BY m.createdAt ASC, m.id ASC")
    List<RegisteredModel> findVisibleByBaseModelId(
            @Param("tenantId") String tenantId,
            @Param("baseModelId") String baseModelId,
            @Param("userId") String userId,
            Pageable pageable);

    boolean existsByTenantIdAndDisplayNameAndDeletedFalse(String tenantId, String displayName);

    Optional<RegisteredModel> findFirstByTenantIdAndBaseModelIdAndDeletedFalseOrderByCreatedAtAsc(
            String tenantId, String baseModelId);

    @Modifying
    @Query("UPDATE RegisteredModel m SET m.defaultModel = false "
            + "WHERE m.tenantId = :tenantId AND m.defaultModel = true AND m.id <> :selected")
    int clearOtherDefaults(@Param("tenantId") String tenantId, @Param("selected") String selected);
}
