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
package ai.evacortex.nyravio.memory;

import java.time.Instant;
import java.util.List;

public record MemoryFactResponse(
        String id,
        String content,
        String category,
        List<String> tags,
        String source,
        String conversationId,
        String projectId,
        Double confidence,
        int accessCount,
        Instant lastAccessedAt,
        Instant createdAt,
        Instant updatedAt
) {
    public static MemoryFactResponse from(UserFact fact) {
        return new MemoryFactResponse(
                fact.getId(),
                fact.getContent(),
                fact.getCategory(),
                parseTags(fact.getTags()),
                fact.getSource(),
                fact.getConversationId(),
                fact.getProjectId(),
                fact.getConfidence(),
                fact.getAccessCount(),
                fact.getLastAccessedAt(),
                fact.getCreatedAt(),
                fact.getUpdatedAt());
    }

    private static List<String> parseTags(String raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        return List.of(raw.split(","));
    }
}
