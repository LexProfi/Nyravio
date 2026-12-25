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
package ai.evacortex.nyravio.llm;

import ai.evacortex.nyravio.model.ModelCapability;
import java.util.Set;
import java.util.List;
import java.util.Map;

public record ChatCompletionRequest(
        String modelIdentifier,
        List<MessageEntry> messages,
        boolean streaming,
        SamplingParameters samplingParameters,
        Integer maxOutputTokens,
        List<ToolDefinition> tools,
        ResponseFormatConstraint responseFormat,
        Integer thinkingBudget,
        RoutingHints routingHints,
        RequestMetadata metadata,
        Map<String, String> auxiliaryFields
) {
    Set<ModelCapability> capabilities() {
        return ModelCapability.parse(auxiliaryFields == null ? null : auxiliaryFields.get(PipelineRequestKeys.MODEL_CAPABILITIES));
    }

    /** Only the resolved registration can opt in. Raw routes and unknown capabilities use text. */
    public boolean supportsTools() {
        return !isBackgroundTask() && auxiliaryFields != null
                && "true".equals(auxiliaryFields.get(PipelineRequestKeys.MODEL_SUPPORTS_TOOLS));
    }

    /** Background text generation never authorizes an interactive action. */
    public boolean isBackgroundTask() {
        return auxiliaryFields != null && "true".equals(auxiliaryFields.get(PipelineRequestKeys.BACKGROUND_TASK));
    }
}
