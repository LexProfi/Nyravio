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
package ai.evacortex.nyravio.tenant;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TenantRepository extends JpaRepository<Tenant, String> {

    List<Tenant> findFirst2ByOrderByIdAsc();

    @Query("SELECT t.id FROM Tenant t WHERE t.status = :status ORDER BY t.id")
    List<String> findIdsByStatus(TenantStatus status);

    Optional<Tenant> findByIdAndStatus(String id, TenantStatus status);

    boolean existsByDbUrlAndStatusAndIdNot(String dbUrl, TenantStatus status, String excludeId);
}
