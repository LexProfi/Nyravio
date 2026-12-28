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

public record MemoryExportEntry(
        String content,
        String category,
        String source,
        String projectId,
        String conversationId,
        Instant createdAt,
        Instant lastAccessedAt,
        String provenance,
        String singleValueKey
) {
    public MemoryExportEntry(String content, String category, String source, String projectId,
                             String conversationId, Instant createdAt, Instant lastAccessedAt) {
        this(content, category, source, projectId, conversationId, createdAt, lastAccessedAt, null, null);
    }

    public static MemoryExportEntry from(UserFact fact) {
        return new MemoryExportEntry(
                fact.getContent(),
                fact.getCategory(),
                fact.getSource(),
                fact.getProjectId(),
                fact.getConversationId(),
                fact.getCreatedAt(),
                fact.getLastAccessedAt(), fact.provenance(), fact.getSingleValueKey());
    }
}
