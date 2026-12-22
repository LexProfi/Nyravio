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
package ai.evacortex.nyravio.artifact;

import java.util.List;

public record ArtifactSummaryResponse(
        String id,
        String artifactId,
        String threadId,
        String messageId,
        String type,
        String title,
        String language,
        int version,
        String createdAt,
        List<Reference> earlierMessages
) {
    public record Reference(String artifactId, String messageId, int version, String type,
                            String title, String language) {}

    public static ArtifactSummaryResponse from(Artifact a, List<Reference> references) {
        return new ArtifactSummaryResponse(
                a.getId(),
                a.getArtifactId(),
                a.getThreadId(),
                a.getMessageId(),
                a.getType(),
                a.getTitle(),
                a.getLanguage(),
                a.getVersion(),
                a.getCreatedAt().toString(),
                references.stream().filter(ref -> ref.version() < a.getVersion()).toList()
        );
    }
}
