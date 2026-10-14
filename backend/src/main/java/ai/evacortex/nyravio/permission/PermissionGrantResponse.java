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

import java.time.Instant;

public record PermissionGrantResponse(
        String id,
        GranteeType granteeType,
        String granteeId,
        Permission permission,
        GrantType grantType,
        Instant createdAt
) {
    public static PermissionGrantResponse from(PermissionGrant grant) {
        return new PermissionGrantResponse(
                grant.getId(),
                grant.getGranteeType(),
                grant.getGranteeId(),
                grant.getPermission(),
                grant.getGrantType(),
                grant.getCreatedAt());
    }
}
