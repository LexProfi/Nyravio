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

public record ArtifactVersionSummary(
        String id,
        String artifactId,
        int version,
        String title,
        String createdBy,
        String createdAt
) {
    public static ArtifactVersionSummary from(Artifact a) {
        return new ArtifactVersionSummary(
                a.getId(),
                a.getArtifactId(),
                a.getVersion(),
                a.getTitle(),
                a.getCreatedBy(),
                a.getCreatedAt().toString()
        );
    }
}
