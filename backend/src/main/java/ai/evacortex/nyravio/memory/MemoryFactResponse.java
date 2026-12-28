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

public record MemoryFactResponse(
        String id,
        String content,
        String category,
        String source,
        String conversationId,
        String projectId,
        Double confidence,
        int accessCount,
        Instant lastAccessedAt,
        Instant createdAt,
        Instant updatedAt,
        int version,
        String originAuthor,
        String lastModifiedBy,
        String provenance,
        String singleValueKey,
        boolean persistentPreference
) {
    public static MemoryFactResponse from(UserFact fact) {
        return new MemoryFactResponse(
                fact.getId(),
                fact.getContent(),
                fact.getCategory(),
                fact.getSource(),
                fact.getConversationId(),
                fact.getProjectId(),
                fact.getConfidence(),
                fact.getAccessCount(),
                fact.getLastAccessedAt(),
                fact.getCreatedAt(),
                fact.getUpdatedAt(),
                fact.getVersion(),
                fact.getOriginAuthor() != null
                        ? fact.getOriginAuthor().name().toLowerCase() : "unknown",
                fact.getLastModifiedBy() != null
                        ? fact.getLastModifiedBy().name().toLowerCase() : "unknown", fact.provenance(), fact.getSingleValueKey(),
                fact.isPersistentPreference());
    }
}
