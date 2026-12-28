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
package ai.evacortex.nyravio.corpus;

import java.time.Instant;

public record CorpusResponse(
        String id,
        String ownerId,
        String projectId,
        String name,
        String description,
        CorpusScope scope,
        boolean enabled,
        Instant createdAt,
        Instant updatedAt,
        long fileCount,
        long totalSizeBytes,
        long chunkCount,
        Boolean hasPendingFiles
) {

    public static CorpusResponse from(Corpus corpus) {
        return from(corpus, 0L, 0L, 0L);
    }

    public static CorpusResponse from(Corpus corpus, long fileCount,
                                       long totalSizeBytes, long chunkCount) {
        return from(corpus, fileCount, totalSizeBytes, chunkCount, null);
    }

    public static CorpusResponse from(Corpus corpus, long fileCount, long totalSizeBytes,
                                      long chunkCount, Boolean hasPendingFiles) {
        return new CorpusResponse(
                corpus.getId(),
                corpus.getOwnerId(),
                corpus.getProjectId(),
                corpus.getName(),
                corpus.getDescription(),
                corpus.getScope(),
                corpus.isEnabled(),
                corpus.getCreatedAt(),
                corpus.getUpdatedAt(),
                fileCount,
                totalSizeBytes,
                chunkCount,
                hasPendingFiles
        );
    }
}
