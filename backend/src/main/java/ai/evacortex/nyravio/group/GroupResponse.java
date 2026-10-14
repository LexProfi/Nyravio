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
package ai.evacortex.nyravio.group;

import java.time.Instant;

public record GroupResponse(
        String id,
        String name,
        String description,
        String createdBy,
        int memberCount,
        Instant createdAt,
        Instant updatedAt
) {
    public static GroupResponse from(Group group, int memberCount) {
        return new GroupResponse(
                group.getId(),
                group.getName(),
                group.getDescription(),
                group.getCreatedBy(),
                memberCount,
                group.getCreatedAt(),
                group.getUpdatedAt());
    }
}
