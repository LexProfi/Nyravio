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

    @Query("SELECT COUNT(c) > 0 FROM FactCorrection c "
            + "WHERE c.tenantId = :tenantId AND c.userId = :userId "
            + "AND LOWER(c.originalContent) = :contentLower "
            + "AND EXISTS (SELECT 1 FROM UserFact f "
            + "WHERE f.id = c.originalFactId AND f.forgotten = true)")
    boolean existsSupersededContentOnForgottenFact(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("contentLower") String contentLower);
}
