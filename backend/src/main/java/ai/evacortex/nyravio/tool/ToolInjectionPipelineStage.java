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
import ai.evacortex.nyravio.llm.PipelineRequestKeys;
import ai.evacortex.nyravio.llm.PipelineStage;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.PromptPipeline;
import ai.evacortex.nyravio.llm.StageCategory;
import ai.evacortex.nyravio.llm.ToolDefinition;
import ai.evacortex.nyravio.llm.ToolNameRouter;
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
    public StageCategory category() {
        return StageCategory.REQUIRED;
    }

    @Override
    public ChatCompletionRequest preDispatch(
            ChatCompletionRequest request, ProviderRoute route) {

        if (request.isBackgroundTask()) return withoutCallerToolDefinitions(request);
        KnowledgeRetrievalMode mode = resolveKnowledgeMode(route, request);
        var auxiliary = new java.util.HashMap<>(request.auxiliaryFields() == null
                ? java.util.Map.<String, String>of() : request.auxiliaryFields());
        auxiliary.put(KnowledgeRetrievalModeResolver.REQUEST_MODE,
                mode == null ? KnowledgeRetrievalModeResolver.UNAVAILABLE : mode.name());
        request = new ChatCompletionRequest(
                request.modelIdentifier(), request.messages(), request.streaming(), request.samplingParameters(),
                request.maxOutputTokens(), request.tools(), request.responseFormat(), request.thinkingBudget(),
                request.routingHints(), request.metadata(), java.util.Collections.unmodifiableMap(auxiliary));
        if (!properties.enabled() || !request.supportsTools()) {
            return withoutCallerToolDefinitions(request);
        }

        return withTools(request, discoverTools(route, request, mode, null));
    }

    private ChatCompletionRequest withoutCallerToolDefinitions(ChatCompletionRequest request) {
        return withTools(request, List.of());
    }

    @Override
    public ChatCompletionRequest beforeModelDispatch(ChatCompletionRequest request, ProviderRoute route) {
        var existing = request.tools();
        if (existing == null || existing.isEmpty()) {
            return request;
        }
        if (!properties.enabled() || !request.supportsTools()) {
            return withoutCallerToolDefinitions(request);
        }
        boolean hasKnowledge = existing.stream().anyMatch(tool -> SearchKnowledgeToolHandler.TOOL_NAME.equals(tool.name()));
        var approved = new java.util.HashSet<>(discoverTools(route, request,
                hasKnowledge ? resolveKnowledgeMode(route, request) : null, existing));
        return withTools(request, existing.stream().filter(approved::contains).toList());
    }

    private List<ToolDefinition> discoverTools(ProviderRoute route, ChatCompletionRequest request,
                                               KnowledgeRetrievalMode mode, List<ToolDefinition> existing) {
        List<ToolDefinition> builtIn = filterByWebSearchMode(registry.toolDefinitions(), request)
                .stream().filter(tool -> registry.handler(tool.name())
                        .map(handler -> handler.availableFor(request, route)).orElse(true))
                .map(tool -> registry.handler(tool.name()).map(handler -> handler.definitionFor(request)).orElse(tool))
                .toList();
        boolean shared = existing == null || existing.stream().anyMatch(tool ->
                ToolNameRouter.parse(tool.name()).isExternal() && !PersonalToolRegistry.isPersonalTool(tool.name()));
        boolean personal = existing == null || existing.stream().anyMatch(tool ->
                PersonalToolRegistry.isPersonalTool(tool.name()));
        return filterByKnowledgeMode(mergeTools(builtIn, shared ? loadExternalTools(route, request) : List.of(),
                personal ? loadPersonalTools(route, request) : List.of()), mode);
    }

    private static ChatCompletionRequest withTools(ChatCompletionRequest request, List<ToolDefinition> tools) {
        return new ChatCompletionRequest(request.modelIdentifier(), request.messages(), request.streaming(),
                request.samplingParameters(), request.maxOutputTokens(), List.copyOf(tools), request.responseFormat(),
                request.thinkingBudget(), request.routingHints(), request.metadata(), request.auxiliaryFields());
    }

    private KnowledgeRetrievalMode resolveKnowledgeMode(ProviderRoute route, ChatCompletionRequest request) {
        String resolvedModelId = request.auxiliaryFields() == null ? null
                : request.auxiliaryFields().get(PipelineRequestKeys.RESOLVED_MODEL_ID);
        try {
            return modeResolver.resolve(route.tenantId(), request.modelIdentifier(), resolvedModelId);
        } catch (RuntimeException e) {
            PromptPipeline.preserveCancellation(e);
            log.warn("Knowledge retrieval policy unavailable before model dispatch");
            return null;
        }
    }

    private static List<ToolDefinition> filterByKnowledgeMode(
            List<ToolDefinition> tools, KnowledgeRetrievalMode mode) {
        return mode != null && mode.includesToolMode() ? tools : tools.stream()
                .filter(t -> !SearchKnowledgeToolHandler.TOOL_NAME.equals(t.name())).toList();
    }

    private List<ToolDefinition> filterByWebSearchMode(
            List<ToolDefinition> builtIn, ChatCompletionRequest request) {
        try {
            WebSearchConfig config =
                    webSearchService.resolveConfig();
            var trace = request.metadata() == null ? null : request.metadata().provenance();
            if (trace == null || !trace.searchTurn().bind(config) || !webSearchService.available(config)) {
                return builtIn.stream()
                        .filter(t -> !WebSearchToolHandler.TOOL_NAME
                                .equals(t.name()))
                        .toList();
            }
        } catch (Exception e) {
            PromptPipeline.preserveCancellation(e);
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
            PromptPipeline.preserveCancellation(e);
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
            PromptPipeline.preserveCancellation(e);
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
            List<ToolDefinition> personal) {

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

        return merged;
    }
}
