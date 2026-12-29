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

/**
 * Public projection of a shared thread — excludes ownerId, modelId,
 * systemPromptOverride and memoryExtractionEnabled to prevent leaking
 * internal configuration through the unauthenticated share endpoint.
 */
public record SharedThreadResponse(
        String id,
        String projectId,
        String title,
        boolean pinned,
        boolean archived,
        String shareId,
        Instant shareExpiresAt,
        Instant createdAt,
        Instant updatedAt
) {
    public static SharedThreadResponse from(ChatThread thread) {
        return new SharedThreadResponse(
                thread.getId(),
                null,
                SharedMessageResponse.publicText(thread.getTitle()),
                thread.isPinned(),
                thread.isArchived(),
                thread.getShareId(),
                thread.getShareExpiresAt(),
                thread.getCreatedAt(),
                thread.getUpdatedAt());
    }
}
