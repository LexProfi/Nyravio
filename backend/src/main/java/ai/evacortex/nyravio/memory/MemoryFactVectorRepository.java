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
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface MemoryFactVectorRepository extends JpaRepository<MemoryFactVector, String> {

    List<MemoryFactVector> findAllByTenantId(String tenantId);

    List<MemoryFactVector> findAllByFactIdIn(List<String> factIds);

    @Modifying
    @Query("""
            delete from MemoryFactVector v where v.tenantId = :tenantId and v.factId in
                (select f.id from UserFact f where f.tenantId = :tenantId and f.projectId = :projectId)
            """)
    int deleteProjectVectors(String projectId, String tenantId);

    void deleteByFactId(String factId);
}
