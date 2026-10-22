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
package ai.evacortex.nyravio.toolserver;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ToolTrustPreferenceRepository
        extends JpaRepository<ToolTrustPreference, String> {

    Optional<ToolTrustPreference> findByTenantIdAndUserIdAndQualifiedToolName(
            String tenantId, String userId, String qualifiedToolName);

    List<ToolTrustPreference> findAllByTenantIdAndUserId(
            String tenantId, String userId);

    void deleteByTenantIdAndUserIdAndQualifiedToolName(
            String tenantId, String userId, String qualifiedToolName);

    void deleteAllByTenantIdAndUserId(
            String tenantId, String userId);

    long countByTenantId(String tenantId);
}
