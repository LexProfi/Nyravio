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

public record ImageGenerationRequest(
        String prompt,
        String size,
        String quality,
        String style,
        int count,
        String modelId,
        int callTimeoutSeconds, String format, ai.evacortex.nyravio.llm.ExecutionControl control
) {
    public ImageGenerationRequest(String prompt, String size, String quality, String style, int count, String modelId) {
        this(prompt, size, quality, style, count, modelId, ImageGenerationConfig.DEFAULT_CALL_TIMEOUT_SECONDS, "png", null);
    }
}
