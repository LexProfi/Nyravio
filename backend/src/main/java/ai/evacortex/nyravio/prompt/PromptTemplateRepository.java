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
package ai.evacortex.nyravio.prompt;

import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PromptTemplateRepository extends JpaRepository<PromptTemplate, String> {

    Optional<PromptTemplate> findByIdAndTenantId(String id, String tenantId);

    long countByTenantIdAndOwnerIdAndVisibility(String tenantId, String ownerId, PromptVisibility visibility);

    long countByTenantIdAndProjectIdAndVisibility(String tenantId, String projectId, PromptVisibility visibility);

    long countByTenantIdAndVisibility(String tenantId, PromptVisibility visibility);

    Page<PromptTemplate> findAllByTenantIdAndOwnerIdAndVisibility(
            String tenantId, String ownerId, PromptVisibility visibility, Pageable pageable);

    Page<PromptTemplate> findAllByTenantIdAndProjectId(
            String tenantId, String projectId, Pageable pageable);

    Page<PromptTemplate> findAllByTenantIdAndVisibility(
            String tenantId, PromptVisibility visibility, Pageable pageable);

    @Query("SELECT p FROM PromptTemplate p WHERE p.tenantId = :tenantId "
            + "AND ((p.visibility = 'PRIVATE' AND p.ownerId = :userId) "
            + "OR p.visibility = 'TENANT' "
            + "OR (p.visibility = 'PROJECT' AND p.projectId IN :projectIds))")
    Page<PromptTemplate> findAllAccessible(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("projectIds") List<String> projectIds,
            Pageable pageable);

    @Query("SELECT p FROM PromptTemplate p WHERE p.tenantId = :tenantId "
            + "AND ((p.visibility = 'PRIVATE' AND p.ownerId = :userId) "
            + "OR p.visibility = 'TENANT' "
            + "OR (p.visibility = 'PROJECT' AND p.projectId IN :projectIds)) "
            + "AND LOWER(p.title) LIKE LOWER(CONCAT('%', :search, '%'))")
    Page<PromptTemplate> searchAccessible(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("projectIds") List<String> projectIds,
            @Param("search") String search,
            Pageable pageable);

    @Query("SELECT p FROM PromptTemplate p WHERE p.tenantId = :tenantId "
            + "AND ((p.visibility = 'PRIVATE' AND p.ownerId = :userId) "
            + "OR p.visibility = 'TENANT' "
            + "OR (p.visibility = 'PROJECT' AND p.projectId IN :projectIds)) "
            + "AND p.category = :category")
    Page<PromptTemplate> findAllAccessibleByCategory(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("projectIds") List<String> projectIds,
            @Param("category") String category,
            Pageable pageable);

    List<PromptTemplate> findAllByTenantIdAndFeaturedTrueOrderByFeaturedPositionAsc(String tenantId);

    long countByTenantIdAndFeaturedTrue(String tenantId);

    @Query("SELECT DISTINCT p.category FROM PromptTemplate p WHERE p.tenantId = :tenantId "
            + "AND ((p.visibility = 'PRIVATE' AND p.ownerId = :userId) "
            + "OR p.visibility = 'TENANT' "
            + "OR (p.visibility = 'PROJECT' AND p.projectId IN :projectIds)) "
            + "AND p.category IS NOT NULL "
            + "ORDER BY p.category")
    List<String> findDistinctCategories(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("projectIds") List<String> projectIds);
}
