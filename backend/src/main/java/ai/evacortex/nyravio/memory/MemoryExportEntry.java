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

public record MemoryExportEntry(
        String content,
        String category,
        List<String> tags,
        String source,
        String projectId,
        String conversationId,
        Instant createdAt,
        Instant lastAccessedAt
) {
    public static MemoryExportEntry from(UserFact fact) {
        List<String> tagList = (fact.getTags() == null || fact.getTags().isEmpty())
                ? List.of()
                : List.of(fact.getTags().split(","));
        return new MemoryExportEntry(
                fact.getContent(),
                fact.getCategory(),
                tagList,
                fact.getSource(),
                fact.getProjectId(),
                fact.getConversationId(),
                fact.getCreatedAt(),
                fact.getLastAccessedAt());
    }
}
