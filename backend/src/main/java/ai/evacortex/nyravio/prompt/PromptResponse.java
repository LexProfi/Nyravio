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

package ai.evacortex.nyravio.prompt;

import java.time.Instant;
import java.util.List;

public record PromptResponse(
    String id,
    String title,
    String description,
    String systemComponent,
    String userComponent,
    String category,
    String visibility,
    String projectId,
    String ownerId,
    boolean featured,
    Integer featuredPosition,
    List<PromptVariableDefinition> variables,
    Instant createdAt,
    Instant updatedAt
) {
    public static PromptResponse from(PromptTemplate prompt, List<PromptVariableDefinition> vars) {
        return new PromptResponse(
                prompt.getId(),
                prompt.getTitle(),
                prompt.getDescription(),
                prompt.getSystemComponent(),
                prompt.getUserComponent(),
                prompt.getCategory(),
                prompt.getVisibility().name(),
                prompt.getProjectId(),
                prompt.getOwnerId(),
                prompt.isFeatured(),
                prompt.getFeaturedPosition(),
                vars,
                prompt.getCreatedAt(),
                prompt.getUpdatedAt());
    }
}
