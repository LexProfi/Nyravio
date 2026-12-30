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
package ai.evacortex.nyravio.project;

import java.time.Instant;

public record ProjectResponse(
        String id,
        String ownerId,
        String name,
        String description,
        boolean archived,
        boolean deletionRequested,
        boolean managementOnly,
        String settings,
        String systemPrompt,
        long memberCount,
        Instant createdAt,
        Instant updatedAt) {

    public static ProjectResponse from(Project project, long memberCount) {
        return from(project, memberCount, false);
    }

    static ProjectResponse from(Project project, long memberCount, boolean managementOnly) {
        return new ProjectResponse(
                project.getId(),
                project.getOwnerId(),
                project.getName(),
                project.getDescription(),
                project.isArchived(),
                project.isDeletionRequested(),
                managementOnly,
                project.getSettings(),
                project.getSystemPrompt(),
                memberCount,
                project.getCreatedAt(),
                project.getUpdatedAt());
    }
}
