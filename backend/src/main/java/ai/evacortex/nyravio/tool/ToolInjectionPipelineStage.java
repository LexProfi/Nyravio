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
package ai.evacortex.nyravio.tool;

import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.PipelineStage;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.ToolDefinition;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

@Service
public class ToolInjectionPipelineStage implements PipelineStage {

    static final int PRIORITY = 10;

    private final ToolInjectionProperties properties;
    private final BuiltInToolRegistry registry;

    public ToolInjectionPipelineStage(
            ToolInjectionProperties properties,
            BuiltInToolRegistry registry) {
        this.properties = properties;
        this.registry = registry;
    }

    @Override
    public int priority() {
        return PRIORITY;
    }

    @Override
    public ChatCompletionRequest preDispatch(
            ChatCompletionRequest request, ProviderRoute route) {

        if (!properties.enabled()) {
            return request;
        }

        List<ToolDefinition> builtIn = registry.toolDefinitions();
        if (builtIn.isEmpty()) {
            return request;
        }

        List<ToolDefinition> callerTools = request.tools();
        if (callerTools == null || callerTools.isEmpty()) {
            return new ChatCompletionRequest(
                    request.modelIdentifier(),
                    request.messages(),
                    request.streaming(),
                    request.samplingParameters(),
                    request.maxOutputTokens(),
                    List.copyOf(builtIn),
                    request.responseFormat(),
                    request.thinkingBudget(),
                    request.routingHints(),
                    request.metadata(),
                    request.auxiliaryFields());
        }

        Set<String> builtInNames = builtIn.stream()
                .map(ToolDefinition::name)
                .collect(Collectors.toSet());

        List<ToolDefinition> merged = new ArrayList<>(builtIn);
        for (ToolDefinition tool : callerTools) {
            if (!builtInNames.contains(tool.name())) {
                merged.add(tool);
            }
        }

        return new ChatCompletionRequest(
                request.modelIdentifier(),
                request.messages(),
                request.streaming(),
                request.samplingParameters(),
                request.maxOutputTokens(),
                List.copyOf(merged),
                request.responseFormat(),
                request.thinkingBudget(),
                request.routingHints(),
                request.metadata(),
                request.auxiliaryFields());
    }
}
