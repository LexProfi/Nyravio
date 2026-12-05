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
        String id,
        String content,
        String category,
        String source,
        String projectId,
        String conversationId,
        long version,
        int contentVersion,
        String originAuthor,
        String extractionMethod,
        String sourceMessageId,
        String sourceConversationId,
        Instant createdAt,
        Instant lastAccessedAt
) {
    public static MemoryExportEntry from(UserFact fact) {
        return new MemoryExportEntry(
                fact.getId(),
                fact.getContent(),
                fact.getCategory(),
                fact.getSource(),
                fact.getProjectId(),
                fact.getConversationId(),
                fact.getVersion(),
                fact.getContentVersion(),
                fact.getOriginAuthor(),
                fact.getExtractionMethod(),
                fact.getSourceMessageId(),
                fact.getSourceConversationId(),
                fact.getCreatedAt(),
                fact.getLastAccessedAt());
    }
}
