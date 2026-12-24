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
package ai.evacortex.nyravio.chat;

import java.time.Instant;

public record ThreadResponse(
        String id,
        String ownerId,
        String projectId,
        String title,
        boolean pinned,
        boolean archived,
        String modelId,
        String shareId,
        Instant shareExpiresAt,
        String systemPromptOverride,
        boolean memoryExtractionEnabled,
        Instant createdAt,
        Instant updatedAt,
        String unreadAnswerId,
        long readRevision
) {
    public static ThreadResponse from(ChatThread thread) {
        return new ThreadResponse(
                thread.getId(),
                thread.getOwnerId(),
                thread.getProjectId(),
                thread.getTitle(),
                thread.isPinned(),
                thread.isArchived(),
                thread.getModelId(),
                thread.getShareId(),
                thread.getShareExpiresAt(),
                thread.getSystemPromptOverride(),
                thread.isMemoryExtractionEnabled(),
                thread.getCreatedAt(),
                thread.getUpdatedAt(), thread.getUnreadAnswerId(), thread.getReadRevision());
    }
}
