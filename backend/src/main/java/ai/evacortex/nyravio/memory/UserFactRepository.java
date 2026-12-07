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
package ai.evacortex.nyravio.memory;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserFactRepository extends JpaRepository<UserFact, String>,
        JpaSpecificationExecutor<UserFact> {

    long countByTenantIdAndUserIdAndForgottenFalse(String tenantId, String userId);

    List<UserFact> findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
            String tenantId, String userId, Pageable pageable);

    List<UserFact> findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
            String tenantId, String userId, String projectId, Pageable pageable);

    Optional<UserFact> findByIdAndTenantIdAndUserId(String id, String tenantId, String userId);

    Page<UserFact> findAllByTenantIdAndUserIdAndForgottenFalse(
            String tenantId, String userId, Pageable pageable);

    Page<UserFact> findAllByTenantIdAndUserIdAndCategoryAndForgottenFalse(
            String tenantId, String userId, String category, Pageable pageable);

    @Query("SELECT f FROM UserFact f WHERE f.tenantId = :tenantId AND f.userId = :userId "
            + "AND f.forgotten = false AND LOWER(f.content) LIKE LOWER(CONCAT('%', :search, '%'))")
    Page<UserFact> searchByContent(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("search") String search,
            Pageable pageable);

    @Query("SELECT f FROM UserFact f WHERE f.tenantId = :tenantId AND f.userId = :userId "
            + "AND f.forgotten = false AND f.category = :category "
            + "AND LOWER(f.content) LIKE LOWER(CONCAT('%', :search, '%'))")
    Page<UserFact> searchByContentAndCategory(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("search") String search,
            @Param("category") String category,
            Pageable pageable);

    @Query("SELECT f.category, COUNT(f) FROM UserFact f "
            + "WHERE f.tenantId = :tenantId AND f.userId = :userId AND f.forgotten = false "
            + "GROUP BY f.category")
    List<Object[]> countByCategory(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId);

    @Query("SELECT f.category, COUNT(f) FROM UserFact f "
            + "WHERE f.tenantId = :tenantId AND f.userId = :userId "
            + "AND f.forgotten = false AND f.projectId IN :projectIds "
            + "GROUP BY f.category")
    List<Object[]> countByCategoryForProjects(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("projectIds") java.util.Collection<String> projectIds);

    List<UserFact> findAllByIdInAndTenantIdAndUserIdAndForgottenFalse(
            List<String> ids, String tenantId, String userId);

    List<UserFact> findAllByIdInAndTenantIdAndUserId(
            List<String> ids, String tenantId, String userId);

    @Query("SELECT f FROM UserFact f WHERE f.id IN :ids "
            + "AND f.tenantId = :tenantId AND f.userId = :userId AND f.forgotten = false "
            + "AND (f.projectId IS NULL OR f.projectId = :projectId)")
    List<UserFact> findActiveVisibleByIds(
            @Param("ids") List<String> ids,
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("projectId") String projectId);

    @Query("SELECT f FROM UserFact f WHERE f.tenantId = :tenantId AND f.userId = :userId "
            + "AND f.forgotten = false AND f.source = :source")
    Page<UserFact> findBySource(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("source") String source,
            Pageable pageable);

    long countByTenantIdAndUserIdAndForgottenFalseAndCreatedAtAfter(
            String tenantId, String userId, Instant after);

    @Query("SELECT COUNT(f) FROM UserFact f WHERE f.tenantId = :tenantId AND f.userId = :userId "
            + "AND f.forgotten = false AND f.lastAccessedAt > :after")
    long countRecentlyAccessed(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("after") Instant after);

    @Query("SELECT COUNT(f) > 0 FROM UserFact f WHERE f.tenantId = :tenantId "
            + "AND f.userId = :userId AND f.forgotten = false "
            + "AND f.projectId IS NULL AND LOWER(f.content) = :contentLower")
    boolean existsActiveGlobalWithContent(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("contentLower") String contentLower);

    @Query("SELECT f FROM UserFact f WHERE f.tenantId = :tenantId "
            + "AND f.userId = :userId AND f.forgotten = false "
            + "AND f.projectId IS NULL AND LOWER(f.content) = :contentLower")
    Optional<UserFact> findActiveGlobalWithContent(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("contentLower") String contentLower);

    @Query("SELECT COUNT(f) > 0 FROM UserFact f WHERE f.tenantId = :tenantId "
            + "AND f.userId = :userId AND f.forgotten = false "
            + "AND f.projectId = :projectId AND LOWER(f.content) = :contentLower")
    boolean existsActiveProjectWithContent(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("projectId") String projectId,
            @Param("contentLower") String contentLower);

    @Query("SELECT f FROM UserFact f WHERE f.tenantId = :tenantId "
            + "AND f.userId = :userId AND f.forgotten = false "
            + "AND f.projectId = :projectId AND LOWER(f.content) = :contentLower")
    Optional<UserFact> findActiveProjectWithContent(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("projectId") String projectId,
            @Param("contentLower") String contentLower);

    @Query("SELECT COUNT(f) > 0 FROM UserFact f WHERE f.tenantId = :tenantId "
            + "AND f.userId = :userId AND f.forgotten = true "
            + "AND ((:projectId IS NULL AND f.projectId IS NULL) OR f.projectId = :projectId) "
            + "AND LOWER(f.content) = :contentLower")
    boolean existsForgottenWithContent(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("projectId") String projectId,
            @Param("contentLower") String contentLower);

    @Query("SELECT COUNT(f) > 0 FROM UserFact f WHERE f.tenantId = :tenantId "
            + "AND f.userId = :userId AND f.forgotten = true "
            + "AND f.sourceMessageId = :sourceMessageId")
    boolean existsForgottenWithSourceMessageId(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("sourceMessageId") String sourceMessageId);

    @Query("SELECT COUNT(f) > 0 FROM UserFact f WHERE f.tenantId = :tenantId "
            + "AND f.userId = :userId AND f.forgotten = true "
            + "AND f.sourceMessageId = :sourceMessageId "
            + "AND ((:projectId IS NULL AND f.projectId IS NULL) "
            + "OR f.projectId = :projectId)")
    boolean existsForgottenWithSourceMessageIdInScope(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("sourceMessageId") String sourceMessageId,
            @Param("projectId") String projectId);

    @Modifying
    @Query(value = "UPDATE user_facts SET forgotten = true, forgotten_at = NOW(), "
            + "version = version + 1, forgotten_by = 'system' "
            + "WHERE project_id = :projectId AND tenant_id = :tenantId AND forgotten = false",
            nativeQuery = true)
    int forgetByProjectId(@Param("projectId") String projectId,
                          @Param("tenantId") String tenantId);

    @Modifying
    @Query(value = "UPDATE user_facts SET forgotten = true, forgotten_at = NOW(), "
            + "version = version + 1, forgotten_by = 'user' "
            + "WHERE project_id = :projectId AND tenant_id = :tenantId "
            + "AND user_id = :userId AND forgotten = false",
            nativeQuery = true)
    int forgetByProjectIdAndUser(@Param("projectId") String projectId,
                                 @Param("tenantId") String tenantId,
                                 @Param("userId") String userId);

    @Modifying
    @Query(value = "UPDATE user_facts SET forgotten = true, forgotten_at = NOW(), "
            + "version = version + 1, forgotten_by = 'user' "
            + "WHERE project_id IS NULL AND tenant_id = :tenantId "
            + "AND user_id = :userId AND forgotten = false",
            nativeQuery = true)
    int forgetGlobalByUser(@Param("tenantId") String tenantId,
                           @Param("userId") String userId);

    // ── Scope-deletion ID pre-fetch (for vector cleanup) ─────────────

    @Query("SELECT f.id FROM UserFact f WHERE f.projectId = :projectId "
            + "AND f.tenantId = :tenantId AND f.userId = :userId AND f.forgotten = false")
    List<String> findActiveIdsByProjectIdAndUser(
            @Param("projectId") String projectId,
            @Param("tenantId") String tenantId,
            @Param("userId") String userId);

    @Query("SELECT f.id FROM UserFact f WHERE f.projectId IS NULL "
            + "AND f.tenantId = :tenantId AND f.userId = :userId AND f.forgotten = false")
    List<String> findActiveGlobalIdsByUser(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId);

    // ── Project access filtering ───────────────────────────────────────

    @Query("SELECT DISTINCT f.projectId FROM UserFact f "
            + "WHERE f.tenantId = :tenantId AND f.userId = :userId "
            + "AND f.forgotten = false AND f.projectId IS NOT NULL")
    List<String> findDistinctProjectIds(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId);

    @Query("SELECT DISTINCT f.projectId FROM UserFact f "
            + "WHERE f.tenantId = :tenantId AND f.userId = :userId "
            + "AND f.projectId IS NOT NULL")
    List<String> findDistinctProjectIdsAll(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId);

    long countByTenantIdAndUserIdAndProjectIdInAndForgottenFalse(
            String tenantId, String userId, java.util.Collection<String> projectIds);

    // ── Scope/source filtered list queries ──────────────────────────────

    Page<UserFact> findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalse(
            String tenantId, String userId, Pageable pageable);

    Page<UserFact> findAllByTenantIdAndUserIdAndProjectIdIsNotNullAndForgottenFalse(
            String tenantId, String userId, Pageable pageable);

    Page<UserFact> findAllByTenantIdAndUserIdAndSourceAndForgottenFalse(
            String tenantId, String userId, String source, Pageable pageable);

    Page<UserFact> findAllByTenantIdAndUserIdAndProjectIdIsNullAndSourceAndForgottenFalse(
            String tenantId, String userId, String source, Pageable pageable);

    Page<UserFact> findAllByTenantIdAndUserIdAndProjectIdIsNotNullAndSourceAndForgottenFalse(
            String tenantId, String userId, String source, Pageable pageable);

    // ── Authorization-aware queries (exclude inaccessible projects) ────

    @Query("SELECT f FROM UserFact f WHERE f.tenantId = :tenantId AND f.userId = :userId "
            + "AND f.forgotten = false "
            + "AND (f.projectId IS NULL OR f.projectId NOT IN :excludedProjectIds)")
    Page<UserFact> findAccessibleFacts(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("excludedProjectIds") java.util.Collection<String> excludedProjectIds,
            Pageable pageable);

    @Query("SELECT f FROM UserFact f WHERE f.tenantId = :tenantId AND f.userId = :userId "
            + "AND f.forgotten = false AND f.category = :category "
            + "AND (f.projectId IS NULL OR f.projectId NOT IN :excludedProjectIds)")
    Page<UserFact> findAccessibleFactsByCategory(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("category") String category,
            @Param("excludedProjectIds") java.util.Collection<String> excludedProjectIds,
            Pageable pageable);

    @Query("SELECT f FROM UserFact f WHERE f.tenantId = :tenantId AND f.userId = :userId "
            + "AND f.forgotten = false "
            + "AND LOWER(f.content) LIKE LOWER(CONCAT('%', :search, '%')) "
            + "AND (f.projectId IS NULL OR f.projectId NOT IN :excludedProjectIds)")
    Page<UserFact> searchAccessibleByContent(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("search") String search,
            @Param("excludedProjectIds") java.util.Collection<String> excludedProjectIds,
            Pageable pageable);

    @Query("SELECT f FROM UserFact f WHERE f.tenantId = :tenantId AND f.userId = :userId "
            + "AND f.forgotten = false AND f.category = :category "
            + "AND LOWER(f.content) LIKE LOWER(CONCAT('%', :search, '%')) "
            + "AND (f.projectId IS NULL OR f.projectId NOT IN :excludedProjectIds)")
    Page<UserFact> searchAccessibleByContentAndCategory(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("search") String search,
            @Param("category") String category,
            @Param("excludedProjectIds") java.util.Collection<String> excludedProjectIds,
            Pageable pageable);

    @Query("SELECT f FROM UserFact f WHERE f.tenantId = :tenantId AND f.userId = :userId "
            + "AND f.forgotten = false AND f.projectId IS NOT NULL "
            + "AND f.projectId NOT IN :excludedProjectIds")
    Page<UserFact> findAccessibleProjectFacts(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("excludedProjectIds") java.util.Collection<String> excludedProjectIds,
            Pageable pageable);

    @Query("SELECT f FROM UserFact f WHERE f.tenantId = :tenantId AND f.userId = :userId "
            + "AND f.forgotten = false AND f.projectId IS NOT NULL "
            + "AND f.source = :source "
            + "AND f.projectId NOT IN :excludedProjectIds")
    Page<UserFact> findAccessibleProjectFactsBySource(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("source") String source,
            @Param("excludedProjectIds") java.util.Collection<String> excludedProjectIds,
            Pageable pageable);

    @Query("SELECT f FROM UserFact f WHERE f.tenantId = :tenantId AND f.userId = :userId "
            + "AND f.forgotten = false AND f.source = :source "
            + "AND (f.projectId IS NULL OR f.projectId NOT IN :excludedProjectIds)")
    Page<UserFact> findAccessibleFactsBySource(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("source") String source,
            @Param("excludedProjectIds") java.util.Collection<String> excludedProjectIds,
            Pageable pageable);

    // ── Authorization-aware counts (for stats) ──────────────────────────

    @Query("SELECT COUNT(f) FROM UserFact f WHERE f.tenantId = :tenantId AND f.userId = :userId "
            + "AND f.forgotten = false "
            + "AND (f.projectId IS NULL OR f.projectId NOT IN :excludedProjectIds) "
            + "AND f.createdAt > :after")
    long countAccessibleRecentlyAdded(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("excludedProjectIds") java.util.Collection<String> excludedProjectIds,
            @Param("after") Instant after);

    @Query("SELECT COUNT(f) FROM UserFact f WHERE f.tenantId = :tenantId AND f.userId = :userId "
            + "AND f.forgotten = false "
            + "AND (f.projectId IS NULL OR f.projectId NOT IN :excludedProjectIds) "
            + "AND f.lastAccessedAt > :after")
    long countAccessibleRecentlyAccessed(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("excludedProjectIds") java.util.Collection<String> excludedProjectIds,
            @Param("after") Instant after);

    /**
     * Atomically increments access_count and updates last_accessed_at without
     * touching the JPA version column. Used by usage accounting to avoid
     * optimistic lock conflicts with content mutations.
     */
    @Modifying
    @Query(value = "UPDATE user_facts SET access_count = access_count + 1, "
            + "last_accessed_at = CASE WHEN last_accessed_at IS NULL "
            + "OR last_accessed_at < :accessedAt THEN :accessedAt "
            + "ELSE last_accessed_at END "
            + "WHERE id = :factId AND forgotten = false",
            nativeQuery = true)
    int incrementAccessCount(@Param("factId") String factId,
                             @Param("accessedAt") Instant accessedAt);
}
