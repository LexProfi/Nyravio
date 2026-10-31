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
package ai.evacortex.nyravio.imagegen;

import java.time.Instant;

public record GeneratedImageDto(
        String id,
        String prompt,
        String revisedPrompt,
        Integer width,
        Integer height,
        String mimeType,
        Long byteSize,
        String qualityTier,
        String styleHint,
        String providerId,
        Instant createdAt
) {

    public static GeneratedImageDto from(GeneratedImage entity) {
        return new GeneratedImageDto(
                entity.getId(),
                entity.getGenerationPrompt(),
                entity.getRevisedPrompt(),
                entity.getActualWidth(),
                entity.getActualHeight(),
                entity.getMimeType(),
                entity.getByteSize(),
                entity.getQualityTier(),
                entity.getStyleHint(),
                entity.getProviderId(),
                entity.getCreatedAt());
    }
}
