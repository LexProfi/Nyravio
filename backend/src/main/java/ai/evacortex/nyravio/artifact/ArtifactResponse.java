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

public record ArtifactResponse(
        String id,
        String artifactId,
        String threadId,
        String messageId,
        String type,
        String title,
        String language,
        int version,
        String content,
        String createdAt
) {
    public static ArtifactResponse from(Artifact a) {
        return new ArtifactResponse(
                a.getId(),
                a.getArtifactId(),
                a.getThreadId(),
                a.getMessageId(),
                a.getType(),
                a.getTitle(),
                a.getLanguage(),
                a.getVersion(),
                a.getContent(),
                a.getCreatedAt().toString()
        );
    }
}
