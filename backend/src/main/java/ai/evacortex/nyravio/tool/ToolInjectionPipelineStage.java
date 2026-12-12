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

        KnowledgeRetrievalMode mode = resolveKnowledgeMode(route, request);
        var auxiliary = new java.util.HashMap<>(request.auxiliaryFields() == null
                ? java.util.Map.<String, String>of() : request.auxiliaryFields());
        auxiliary.put(KnowledgeRetrievalModeResolver.REQUEST_MODE,
                mode == null ? KnowledgeRetrievalModeResolver.UNAVAILABLE : mode.name());
        request = new ChatCompletionRequest(
                request.modelIdentifier(), request.messages(), request.streaming(), request.samplingParameters(),
                request.maxOutputTokens(), request.tools(), request.responseFormat(), request.thinkingBudget(),
                request.routingHints(), request.metadata(), java.util.Collections.unmodifiableMap(auxiliary));
        if (!properties.enabled()) {
            return withoutCallerToolDefinitions(request);
        }

        List<ToolDefinition> builtIn = filterByWebSearchMode(registry.toolDefinitions(), route);
        List<ToolDefinition> external = loadExternalTools(route, request);
        List<ToolDefinition> personal = loadPersonalTools(
                route, request);
        // Client-supplied definitions are not server-granted capabilities.
        List<ToolDefinition> callerTools = List.of();

        if (builtIn.isEmpty() && external.isEmpty()
                && personal.isEmpty()) {
            return withoutCallerToolDefinitions(request);
        }

        List<ToolDefinition> merged = filterByKnowledgeMode(
                mergeTools(builtIn, external, personal, callerTools), mode);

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

    @Override
    public ChatCompletionRequest beforeModelDispatch(ChatCompletionRequest request, ProviderRoute route) {
        if (request.tools() == null || request.tools().stream()
                .noneMatch(tool -> SearchKnowledgeToolHandler.TOOL_NAME.equals(tool.name()))) {
            return request;
        }
        List<ToolDefinition> tools = filterByKnowledgeMode(request.tools(), resolveKnowledgeMode(route, request));
        return tools == request.tools() ? request : new ChatCompletionRequest(
                request.modelIdentifier(), request.messages(), request.streaming(), request.samplingParameters(),
                request.maxOutputTokens(), tools, request.responseFormat(), request.thinkingBudget(),
                request.routingHints(), request.metadata(), request.auxiliaryFields());
    }

    private KnowledgeRetrievalMode resolveKnowledgeMode(ProviderRoute route, ChatCompletionRequest request) {
        String resolvedModelId = request.auxiliaryFields() == null ? null
                : request.auxiliaryFields().get("nyravio.resolved_model_id");
        try {
            return modeResolver.resolve(route.tenantId(), request.modelIdentifier(), resolvedModelId);
        } catch (RuntimeException e) {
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
