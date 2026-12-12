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
package ai.evacortex.nyravio.context;

import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.PipelineStage;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.StageCategory;
import org.springframework.stereotype.Service;

@Service
public class ContextEnginePipelineStage implements PipelineStage {

    static final int PRIORITY = 90;

    private final ContextEngineProperties properties;
    private final ContextAssembler assembler;

    public ContextEnginePipelineStage(
            ContextEngineProperties properties,
            ContextAssembler assembler) {
        this.properties = properties;
        this.assembler = assembler;
    }

    @Override
    public int priority() {
        return PRIORITY;
    }

    @Override
    public StageCategory category() {
        return StageCategory.REQUIRED;
    }

    @Override
    public ChatCompletionRequest beforeModelDispatch(
            ChatCompletionRequest request, ProviderRoute route) {
        boolean hasManagedContent = request.messages() != null
                && request.messages().stream().anyMatch(message -> message.evidence() != null
                        || SystemPromptProvider.SYSTEM_INSTRUCTIONS.equals(message.name()));
        return properties.enabled() || hasManagedContent ? assembler.ensureWithinBudget(request, route) : request;
    }

    @Override
    public ChatCompletionRequest preDispatch(
            ChatCompletionRequest request, ProviderRoute route) {
        if (!properties.enabled()) {
            return assembler.assembleRetrievalOnly(request, route);
        }
        return assembler.assemble(request, route);
    }
}
