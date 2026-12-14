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

import java.util.Collection;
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

    /**
     * Corrections filtered to project-accessible facts before pagination.
     * Includes corrections for forgotten predecessors as long as the
     * original fact's project is accessible.
     */
    @Query("SELECT c FROM FactCorrection c WHERE c.tenantId = :tenantId "
            + "AND c.userId = :userId AND c.originalFactId IN "
            + "(SELECT f.id FROM UserFact f WHERE f.tenantId = :tenantId "
            + "AND f.userId = :userId "
            + "AND (f.projectId IS NULL OR f.projectId IN :accessibleProjectIds)) "
            + "ORDER BY c.correctedAt DESC")
    Page<FactCorrection> findAccessibleCorrections(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("accessibleProjectIds") Collection<String> accessibleProjectIds,
            Pageable pageable);
}
