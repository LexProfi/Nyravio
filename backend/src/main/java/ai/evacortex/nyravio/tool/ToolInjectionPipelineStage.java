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

import ai.evacortex.nyravio.corpus.KnowledgeRetrievalMode;
import ai.evacortex.nyravio.corpus.KnowledgeRetrievalModeResolver;
import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.PipelineStage;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.ToolDefinition;
import ai.evacortex.nyravio.toolserver.ExternalToolRegistry;
import ai.evacortex.nyravio.toolserver.PersonalToolRegistry;
import ai.evacortex.nyravio.toolserver.PersonalToolServerConfigService;
import ai.evacortex.nyravio.websearch.WebSearchConfig;
import ai.evacortex.nyravio.websearch.WebSearchService;
import ai.evacortex.nyravio.websearch.WebSearchToolHandler;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class ToolInjectionPipelineStage implements PipelineStage {

    private static final Logger log =
            LoggerFactory.getLogger(
                    ToolInjectionPipelineStage.class);

    static final int PRIORITY = 10;

    private final ToolInjectionProperties properties;
    private final BuiltInToolRegistry registry;
    private final ExternalToolRegistry externalToolRegistry;
    private final PersonalToolRegistry personalToolRegistry;
    private final PersonalToolServerConfigService configService;
    private final KnowledgeRetrievalModeResolver modeResolver;
    private final WebSearchService webSearchService;

    public ToolInjectionPipelineStage(
            ToolInjectionProperties properties,
            BuiltInToolRegistry registry,
            ExternalToolRegistry externalToolRegistry,
            PersonalToolRegistry personalToolRegistry,
            PersonalToolServerConfigService configService,
            KnowledgeRetrievalModeResolver modeResolver,
            WebSearchService webSearchService) {
        this.properties = properties;
        this.registry = registry;
        this.externalToolRegistry = externalToolRegistry;
        this.personalToolRegistry = personalToolRegistry;
        this.configService = configService;
        this.modeResolver = modeResolver;
        this.webSearchService = webSearchService;
    }

    @Override
    public int priority() {
        return PRIORITY;
    }

    @Override
    public ChatCompletionRequest preDispatch(
            ChatCompletionRequest request, ProviderRoute route) {

        if (!properties.enabled()) {
            return withoutCallerToolDefinitions(request);
        }

        List<ToolDefinition> builtIn = filterByWebSearchMode(
                filterByKnowledgeMode(
                        registry.toolDefinitions(), route, request),
                route);
        List<ToolDefinition> external = loadExternalTools(route, request);
        List<ToolDefinition> personal = loadPersonalTools(
                route, request);
        // Client-supplied definitions are not server-granted capabilities.
        List<ToolDefinition> callerTools = List.of();

        if (builtIn.isEmpty() && external.isEmpty()
                && personal.isEmpty()) {
            return withoutCallerToolDefinitions(request);
        }

        List<ToolDefinition> merged = mergeTools(
                builtIn, external, personal, callerTools);

        if (merged.isEmpty()) {
            return withoutCallerToolDefinitions(request);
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

    private ChatCompletionRequest withoutCallerToolDefinitions(
            ChatCompletionRequest request) {
        if (request.tools() == null || request.tools().isEmpty()) {
            return request;
        }
        return new ChatCompletionRequest(
                request.modelIdentifier(), request.messages(),
                request.streaming(), request.samplingParameters(),
                request.maxOutputTokens(), List.of(),
                request.responseFormat(), request.thinkingBudget(),
                request.routingHints(), request.metadata(),
                request.auxiliaryFields());
    }

    private List<ToolDefinition> filterByKnowledgeMode(
            List<ToolDefinition> builtIn,
            ProviderRoute route,
            ChatCompletionRequest request) {
        try {
            String resolvedModelId = request.auxiliaryFields() != null
                    ? request.auxiliaryFields()
                            .get("nyravio.resolved_model_id") : null;
            KnowledgeRetrievalMode mode = modeResolver.resolve(
                    route.tenantId(), request.modelIdentifier(),
                    resolvedModelId);
            if (!mode.includesToolMode()) {
                return builtIn.stream()
                        .filter(t -> !SearchKnowledgeToolHandler.TOOL_NAME
                                .equals(t.name()))
                        .toList();
            }
        } catch (Exception e) {
            log.warn("Failed to resolve knowledge retrieval mode; withholding tool");
            return builtIn.stream()
                    .filter(t -> !SearchKnowledgeToolHandler.TOOL_NAME.equals(t.name()))
                    .toList();
        }
        return builtIn;
    }

    private List<ToolDefinition> filterByWebSearchMode(
            List<ToolDefinition> builtIn,
            ProviderRoute route) {
        try {
            WebSearchConfig config =
                    webSearchService.resolveConfig();
            if (!config.enabled() || !config.toolModeEnabled()) {
                return builtIn.stream()
                        .filter(t -> !WebSearchToolHandler.TOOL_NAME
                                .equals(t.name()))
                        .toList();
            }
        } catch (Exception e) {
            log.warn("Failed to resolve web search config; withholding tool");
            return builtIn.stream()
                    .filter(t -> !WebSearchToolHandler.TOOL_NAME.equals(t.name()))
                    .toList();
        }
        return builtIn;
    }

    private List<ToolDefinition> loadExternalTools(
            ProviderRoute route, ChatCompletionRequest request) {
        try {
            return externalToolRegistry.getToolDefinitions(
                    route.tenantId(),
                    request.metadata() != null ? request.metadata().userId() : null);
        } catch (Exception e) {
            log.warn("Failed to load external tools (tenant={})",
                    route.tenantId());
            return Collections.emptyList();
        }
    }

    private List<ToolDefinition> loadPersonalTools(
            ProviderRoute route,
            ChatCompletionRequest request) {
        try {
            if (!configService.isEnabled()) {
                return Collections.emptyList();
            }
            if (request.metadata() == null
                    || request.metadata().userId() == null) {
                return Collections.emptyList();
            }
            return personalToolRegistry.getToolDefinitions(
                    route.tenantId(),
                    request.metadata().userId());
        } catch (Exception e) {
            log.warn("Failed to load personal tools "
                    + "(tenant={}, user={})",
                    route.tenantId(),
                    request.metadata() != null
                            ? request.metadata().userId() : "?");
            return Collections.emptyList();
        }
    }

    private List<ToolDefinition> mergeTools(
            List<ToolDefinition> builtIn,
            List<ToolDefinition> external,
            List<ToolDefinition> personal,
            List<ToolDefinition> caller) {

        Set<String> seenNames = new LinkedHashSet<>();
        List<ToolDefinition> merged = new ArrayList<>();

        for (ToolDefinition tool : builtIn) {
            if (seenNames.add(tool.name())) {
                merged.add(tool);
            }
        }

        for (ToolDefinition tool : external) {
            if (seenNames.add(tool.name())) {
                merged.add(tool);
            }
        }

        for (ToolDefinition tool : personal) {
            if (seenNames.add(tool.name())) {
                merged.add(tool);
            }
        }

        if (caller != null) {
            for (ToolDefinition tool : caller) {
                if (seenNames.add(tool.name())) {
                    merged.add(tool);
                }
            }
        }

        return merged;
    }
}
