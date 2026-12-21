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
package ai.evacortex.nyravio.account;

import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.User;
import java.time.Instant;

public record UserAdminResponse(
        String id,
        String email,
        String displayName,
        Role role,
        boolean enabled,
        boolean mfaEnabled,
        boolean locked,
        Instant lockedUntil,
        Instant lastActive,
        Instant createdAt,
        Instant updatedAt
) {
    static UserAdminResponse from(User user) {
        return new UserAdminResponse(
                user.getId(),
                user.getEmail(),
                user.getDisplayName(),
                user.getRole(),
                user.isEnabled(),
                user.isMfaEnabled(),
                user.isLockedAt(Instant.now()),
                user.getLockedUntil(),
                user.getLastActive(),
                user.getCreatedAt(),
                user.getUpdatedAt()
        );
    }
}
