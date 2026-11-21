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
package ai.evacortex.nyravio.audit;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AuditRepository extends JpaRepository<AuditEntry, UUID> {

    List<AuditEntry> findByTenantIdAndCreatedAtBetweenOrderByCreatedAtDesc(
            String tenantId, Instant from, Instant to, Pageable pageable);

    List<AuditEntry> findByTenantIdOrderByCreatedAtDesc(String tenantId, Pageable pageable);

    List<AuditEntry> findByTenantIdAndResourceTypeAndResourceIdOrderByCreatedAtDesc(
            String tenantId, AuditResourceType resourceType, String resourceId,
            Pageable pageable);
}
