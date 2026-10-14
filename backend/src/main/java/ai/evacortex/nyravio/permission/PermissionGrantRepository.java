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
package ai.evacortex.nyravio.permission;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PermissionGrantRepository extends JpaRepository<PermissionGrant, String> {

    List<PermissionGrant> findAllByTenantIdAndGranteeTypeAndGranteeId(
            String tenantId, GranteeType granteeType, String granteeId);

    List<PermissionGrant> findAllByTenantIdAndGranteeTypeAndGranteeIdIn(
            String tenantId, GranteeType granteeType, List<String> granteeIds);

    Optional<PermissionGrant> findByTenantIdAndGranteeTypeAndGranteeIdAndPermission(
            String tenantId, GranteeType granteeType, String granteeId, Permission permission);

    void deleteAllByTenantIdAndGranteeTypeAndGranteeId(
            String tenantId, GranteeType granteeType, String granteeId);
}
