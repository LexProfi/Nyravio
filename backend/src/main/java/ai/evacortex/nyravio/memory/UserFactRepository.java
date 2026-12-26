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

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserFactRepository
        extends JpaRepository<UserFact, String>,
                JpaSpecificationExecutor<UserFact> {

    @Query("""
            select f from UserFact f where f.tenantId = :tenant and f.userId = :owner
              and f.persistentPreference = true and f.forgotten = false
              and (f.projectId is null or f.projectId = :project)
            order by case when f.projectId is null then 1 else 0 end, f.updatedAt desc, f.id
            """)
    List<UserFact> findPreferences(@Param("tenant") String tenant, @Param("owner") String owner,
                                   @Param("project") String project, Pageable page);

    // Two newest assertions per authority stratum suffice to detect a recency tie.
    @Query(value = """
            select f.* from user_facts f join (
                select id, row_number() over (
                    partition by single_value_key, project_id, last_modified_by
                    order by coalesce(updated_at, created_at) desc, id
                ) as position_in_group
                from user_facts
                where tenant_id = :tenant and user_id = :owner and not forgotten
                    and (project_id is null or project_id = :project)
                    and single_value_key in (:keys)
            ) contenders on contenders.id = f.id
            where contenders.position_in_group <= 2
            """, nativeQuery = true)
    List<UserFact> findContenders(@Param("tenant") String tenant, @Param("owner") String owner,
                                  @Param("project") String project, @Param("keys") List<String> keys);

    @Modifying
    @Query("update UserFact f set f.indexAttemptAt = instant where f.tenantId = :tenant "
            + "and f.userId = :owner and f.id in :ids and f.forgotten = false")
    void markIndexAttempt(@Param("tenant") String tenant, @Param("owner") String owner,
                          @Param("ids") List<String> ids);

    record ActiveFactKey(String projectId, String content, String singleValueKey) {
        public ActiveFactKey {
            singleValueKey = singleValueKey == null || singleValueKey.isBlank() ? null : singleValueKey.strip();
            content = content.strip().toLowerCase(Locale.ROOT);
        }
    }

    List<ActiveFactKey> findKeysByTenantIdAndUserIdAndForgottenFalse(
            String tenantId, String userId, Pageable pageable);

    long countByTenantIdAndUserIdAndForgottenFalse(String tenantId, String userId);

    List<UserFact> findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
            String tenantId, String userId, Pageable pageable);

    List<UserFact> findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
            String tenantId, String userId, String projectId, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_READ)
    Optional<UserFact> findForPublicationByIdAndTenantIdAndUserId(String id, String tenantId, String userId);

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

    List<UserFact> findAllByIdInAndTenantIdAndUserIdAndForgottenFalse(
            List<String> ids, String tenantId, String userId);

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

    @Modifying
    @Query(value = "UPDATE user_facts SET forgotten = true, forgotten_at = NOW() "
            + "WHERE project_id = :projectId AND tenant_id = :tenantId AND forgotten = false", nativeQuery = true)
    int forgetByProjectId(@Param("projectId") String projectId, @Param("tenantId") String tenantId);

    /**
     * Content-based dedup: finds active facts with identical content
     * (case-insensitive) in the same scope.
     */
    @Query("SELECT f FROM UserFact f WHERE f.tenantId = :tenantId AND f.userId = :userId "
            + "AND f.forgotten = false AND LOWER(f.content) = LOWER(:content) "
            + "AND ((:projectId IS NULL AND f.projectId IS NULL) "
            + "OR f.projectId = :projectId)")
    List<UserFact> findActiveByContentAndScope(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("content") String content,
            @Param("projectId") String projectId);

    /**
     * Listing with project access filtering: returns facts that are
     * either global (no project) or belong to one of the accessible projects.
     */
    @Query("SELECT f FROM UserFact f WHERE f.tenantId = :tenantId AND f.userId = :userId "
            + "AND f.forgotten = false "
            + "AND (f.projectId IS NULL OR f.projectId IN :accessibleProjectIds)")
    Page<UserFact> findAccessibleFacts(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("accessibleProjectIds") List<String> accessibleProjectIds,
            Pageable pageable);

    /** Distinct project IDs referenced by a user's active facts. */
    @Query("SELECT DISTINCT f.projectId FROM UserFact f "
            + "WHERE f.tenantId = :tenantId AND f.userId = :userId "
            + "AND f.projectId IS NOT NULL AND f.forgotten = false")
    List<String> findDistinctProjectIds(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId);

    /** Distinct project IDs including forgotten facts (for correction history). */
    @Query("SELECT DISTINCT f.projectId FROM UserFact f "
            + "WHERE f.tenantId = :tenantId AND f.userId = :userId "
            + "AND f.projectId IS NOT NULL")
    List<String> findDistinctProjectIdsIncludingForgotten(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId);

    /** Find an existing fact by operation identity (replay detection). */
    @Query("SELECT f FROM UserFact f WHERE f.tenantId = :tenantId "
            + "AND f.userId = :userId AND f.operationId = :operationId")
    Optional<UserFact> findByOperationId(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("operationId") String operationId);
}
