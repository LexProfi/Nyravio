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

import ai.evacortex.nyravio.identity.User;
import java.time.Instant;

public record ProfileResponse(
        String id,
        String email,
        String displayName,
        String role,
        boolean mfaEnabled,
        String avatarUrl,
        Instant createdAt
) {
    public static ProfileResponse from(User user) {
        String avatarUrl = user.getAvatarFileId() != null
                ? "/api/files/" + user.getAvatarFileId() + "/content"
                : null;
        return new ProfileResponse(
                user.getId(),
                user.getEmail(),
                user.getDisplayName(),
                user.getRole().name(),
                user.isMfaEnabled(),
                avatarUrl,
                user.getCreatedAt());
    }
}
