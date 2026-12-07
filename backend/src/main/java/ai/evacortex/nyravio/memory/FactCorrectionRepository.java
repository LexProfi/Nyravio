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

import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface FactCorrectionRepository extends JpaRepository<FactCorrection, String> {

    Page<FactCorrection> findAllByTenantIdAndUserIdOrderByCorrectedAtDesc(
            String tenantId, String userId, Pageable pageable);

    List<FactCorrection> findAllByOriginalFactIdAndTenantIdAndUserId(
            String factId, String tenantId, String userId, Pageable pageable);

    @Query("SELECT COUNT(c) FROM FactCorrection c "
            + "WHERE c.tenantId = :tenantId AND c.userId = :userId "
            + "AND c.originalFactId IN :factIds")
    long countByTenantIdAndUserIdAndOriginalFactIdIn(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("factIds") java.util.Collection<String> factIds);

    @Query("SELECT COUNT(c) > 0 FROM FactCorrection c "
            + "WHERE c.tenantId = :tenantId AND c.userId = :userId "
            + "AND LOWER(c.originalContent) = :contentLower "
            + "AND EXISTS (SELECT 1 FROM UserFact f "
            + "WHERE f.id = c.originalFactId AND f.tenantId = c.tenantId "
            + "AND f.userId = c.userId "
            + "AND ((:projectId IS NULL AND f.projectId IS NULL) OR f.projectId = :projectId))")
    boolean existsSupersededContentInScope(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("projectId") String projectId,
            @Param("contentLower") String contentLower);

    // Fail-closed: linked facts must exist AND not belong to excluded projects.
    // Previous version used only NOT EXISTS which failed open when the linked
    // fact was physically absent (the NOT EXISTS subquery found nothing → true).
    @Query("SELECT c FROM FactCorrection c "
            + "WHERE c.tenantId = :tenantId AND c.userId = :userId "
            + "AND EXISTS (SELECT 1 FROM UserFact f "
            + "WHERE f.id = c.originalFactId) "
            + "AND NOT EXISTS (SELECT 1 FROM UserFact f "
            + "WHERE f.id = c.originalFactId "
            + "AND f.projectId IN :excludedProjectIds) "
            + "AND (c.newFactId IS NULL "
            + "OR (EXISTS (SELECT 1 FROM UserFact f WHERE f.id = c.newFactId) "
            + "AND NOT EXISTS (SELECT 1 FROM UserFact f "
            + "WHERE f.id = c.newFactId "
            + "AND f.projectId IN :excludedProjectIds))) "
            + "ORDER BY c.correctedAt DESC")
    Page<FactCorrection> findAccessibleCorrections(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("excludedProjectIds") java.util.Collection<String> excludedProjectIds,
            Pageable pageable);

    // Fail-closed variant without project exclusion: ensures linked facts exist.
    @Query("SELECT c FROM FactCorrection c "
            + "WHERE c.tenantId = :tenantId AND c.userId = :userId "
            + "AND EXISTS (SELECT 1 FROM UserFact f "
            + "WHERE f.id = c.originalFactId) "
            + "AND (c.newFactId IS NULL "
            + "OR EXISTS (SELECT 1 FROM UserFact f WHERE f.id = c.newFactId)) "
            + "ORDER BY c.correctedAt DESC")
    Page<FactCorrection> findCorrectionsWithValidLinks(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            Pageable pageable);

    // Per-fact correction list with project exclusion and fail-closed on missing successor.
    @Query("SELECT c FROM FactCorrection c "
            + "WHERE c.originalFactId = :factId "
            + "AND c.tenantId = :tenantId AND c.userId = :userId "
            + "AND (c.newFactId IS NULL "
            + "OR (EXISTS (SELECT 1 FROM UserFact f WHERE f.id = c.newFactId) "
            + "AND NOT EXISTS (SELECT 1 FROM UserFact f "
            + "WHERE f.id = c.newFactId "
            + "AND f.projectId IN :excludedProjectIds))) "
            + "ORDER BY c.correctedAt DESC")
    List<FactCorrection> findAccessibleCorrectionsForFact(
            @Param("factId") String factId,
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("excludedProjectIds") java.util.Collection<String> excludedProjectIds);

    // Per-fact correction list with fail-closed on missing successor (no project exclusion).
    @Query("SELECT c FROM FactCorrection c "
            + "WHERE c.originalFactId = :factId "
            + "AND c.tenantId = :tenantId AND c.userId = :userId "
            + "AND (c.newFactId IS NULL "
            + "OR EXISTS (SELECT 1 FROM UserFact f WHERE f.id = c.newFactId)) "
            + "ORDER BY c.correctedAt DESC")
    List<FactCorrection> findCorrectionsForFactWithValidLinks(
            @Param("factId") String factId,
            @Param("tenantId") String tenantId,
            @Param("userId") String userId);
}
