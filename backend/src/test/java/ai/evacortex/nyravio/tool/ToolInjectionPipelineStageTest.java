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

import ai.evacortex.nyravio.llm.PipelineRequestKeys;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.corpus.KnowledgeRetrievalMode;
import ai.evacortex.nyravio.corpus.KnowledgeRetrievalModeResolver;
import ai.evacortex.nyravio.llm.AccumulatedToolCall;
import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.ToolCallResult;
import ai.evacortex.nyravio.llm.ToolDefinition;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import ai.evacortex.nyravio.toolserver.ExternalToolRegistry;
import ai.evacortex.nyravio.toolserver.PersonalToolRegistry;
import ai.evacortex.nyravio.toolserver.PersonalToolServerConfigService;
import ai.evacortex.nyravio.websearch.WebSearchConfig;
import ai.evacortex.nyravio.websearch.WebSearchService;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class ToolInjectionPipelineStageTest {

    private static final ProviderRoute ROUTE =
            new ProviderRoute(null, "test-tenant", "corr-1");

    private static BuiltInToolHandler stubHandler(String name) {
        return new BuiltInToolHandler() {
            @Override
            public String toolName() {
                return name;
            }

            @Override
            public ToolDefinition toolDefinition() {
                return new ToolDefinition(name,
                        "Desc " + name,
                        "{\"type\":\"object\"}");
            }

            @Override
            public ToolExecutionType executionType() {
                return ToolExecutionType.RESULT_BACK;
            }

            @Override
            public CompletableFuture<ToolCallResult> execute(
                    AccumulatedToolCall call,
                    ToolDispatchContext context) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Failure(
                                call.toolCallId(), call.name(),
                                "stub"));
            }
        };
    }

    private static ChatCompletionRequest requestWithTools(
            List<ToolDefinition> tools) {
        return new ChatCompletionRequest(
                "test-model",
                List.of(new MessageEntry(LlmRole.USER,
                        "Hello", null, null)),
                false, null, null,
                tools, null, null, null, null, Map.of(PipelineRequestKeys.MODEL_SUPPORTS_TOOLS, "true"));
    }

    private static ExternalToolRegistry emptyExternalRegistry() {
        ExternalToolRegistry reg = mock(ExternalToolRegistry.class);
        when(reg.getToolDefinitions(any(), any()))
                .thenReturn(Collections.emptyList());
        return reg;
    }

    private static KnowledgeRetrievalModeResolver defaultModeResolver() {
        KnowledgeRetrievalModeResolver resolver =
                mock(KnowledgeRetrievalModeResolver.class);
        when(resolver.resolve(any(), any(), any()))
                .thenReturn(KnowledgeRetrievalMode.BOTH);
        return resolver;
    }

    private static KnowledgeRetrievalModeResolver modeResolverReturning(
            KnowledgeRetrievalMode mode) {
        KnowledgeRetrievalModeResolver resolver =
                mock(KnowledgeRetrievalModeResolver.class);
        when(resolver.resolve(any(), any(), any())).thenReturn(mode);
        return resolver;
    }

    private static ToolInjectionPipelineStage stage(
            boolean enabled,
            List<BuiltInToolHandler> handlers) {
        return stage(enabled, handlers, emptyExternalRegistry(),
                defaultModeResolver());
    }

    private static ToolInjectionPipelineStage stage(
            boolean enabled,
            List<BuiltInToolHandler> handlers,
            ExternalToolRegistry externalToolRegistry) {
        return stage(enabled, handlers, externalToolRegistry,
                defaultModeResolver());
    }

    private static ToolInjectionPipelineStage stage(
            boolean enabled,
            List<BuiltInToolHandler> handlers,
            KnowledgeRetrievalModeResolver modeResolver) {
        return stage(enabled, handlers, emptyExternalRegistry(),
                modeResolver);
    }

    private static ToolInjectionPipelineStage stage(
            boolean enabled,
            List<BuiltInToolHandler> handlers,
            ExternalToolRegistry externalToolRegistry,
            KnowledgeRetrievalModeResolver modeResolver) {
        var props = new ToolInjectionProperties(enabled);
        var registry = new BuiltInToolRegistry(handlers);
        var personalReg = mock(PersonalToolRegistry.class);
        when(personalReg.getToolDefinitions(any(), any()))
                .thenReturn(Collections.emptyList());
        var configSvc = mock(PersonalToolServerConfigService.class);
        var webSearchSvc = mock(WebSearchService.class);
        when(webSearchSvc.resolveConfig())
                .thenReturn(WebSearchConfig.defaults());
        return new ToolInjectionPipelineStage(
                props, registry, externalToolRegistry,
                personalReg, configSvc, modeResolver,
                webSearchSvc);
    }

    @Test
    void discoveryFailureWithholdsCallerDefinitionsAndUnavailableExternalTools() {
        var external = emptyExternalRegistry();
        var discovered = new ToolDefinition("server::lookup", "Use server", "{}");
        when(external.getToolDefinitions(any(), any())).thenReturn(List.of(discovered))
                .thenThrow(new IllegalStateException("discovery unavailable"));
        var injection = stage(true, List.of(stubHandler("approved")), external);
        var original = requestWithTools(List.of(new ToolDefinition("caller", "Unapproved", "{}")));

        var prepared = injection.preDispatch(original, ROUTE);
        assertThat(prepared.tools()).extracting(ToolDefinition::name).containsExactly("approved", "server::lookup");
        assertThat(injection.beforeModelDispatch(prepared, ROUTE).tools())
                .extracting(ToolDefinition::name).containsExactly("approved");
    }

    @Test
    void priorityIsTen() {
        var stg = stage(true, List.of());
        assertThat(stg.priority())
                .isEqualTo(ToolInjectionPipelineStage.PRIORITY);
        assertThat(stg.priority()).isEqualTo(10);
    }

    @Test
    void priorityBetweenContextEngineAndReasoning() {
        var stg = stage(true, List.of());
        assertThat(stg.priority()).isGreaterThan(5);
        assertThat(stg.priority()).isLessThan(15);
    }

    @Test
    void enabledWithNullToolsInjectsBuiltIn() {
        var stg = stage(true, List.of(stubHandler("remember")));
        var request = new ChatCompletionRequest(
                "test-model",
                List.of(new MessageEntry(LlmRole.USER,
                        "Hello", null, null)),
                false, null, null,
                null, null, null, null, null, Map.of(PipelineRequestKeys.MODEL_SUPPORTS_TOOLS, "true"));

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.tools()).hasSize(1);
        assertThat(result.tools().getFirst().name())
                .isEqualTo("remember");
    }

    @Test
    void disabledRecordsPolicyWithoutExposingTools() {
        var stg = stage(false, List.of(stubHandler("remember")));
        var request = requestWithTools(List.of());

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.tools()).isEqualTo(request.tools());
    }

    @Test
    void enabledWithNoHandlersKeepsToolsEmpty() {
        var stg = stage(true, List.of());
        var request = requestWithTools(List.of());

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.tools()).isEqualTo(request.tools());
    }

    @Test
    void enabledInjectsBuiltInTools() {
        var stg = stage(true, List.of(
                stubHandler("remember"),
                stubHandler("forget")));
        var request = requestWithTools(List.of());

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result).isNotSameAs(request);
        assertThat(result.tools()).hasSize(2);
        assertThat(result.tools())
                .extracting(ToolDefinition::name)
                .containsExactly("remember", "forget");
    }

    @Test
    void backgroundGenerationNeverReceivesInteractiveTools() {
        var stg = stage(true, List.of(stubHandler("remember")));
        var request = new ChatCompletionRequest(
                "test-model", List.of(new MessageEntry(LlmRole.USER, "Hello", null, null)),
                false, null, null,
                List.of(new ToolDefinition("caller", "Unapproved", "{}")),
                null, null, null, null,
                Map.of(PipelineRequestKeys.BACKGROUND_TASK, "true", PipelineRequestKeys.MODEL_SUPPORTS_TOOLS, "true"));

        var prepared = stg.preDispatch(request, ROUTE);
        assertThat(prepared.tools()).isEmpty();
        assertThat(stg.beforeModelDispatch(prepared, ROUTE).tools()).isEmpty();
    }

    @Test
    void modelWithoutFunctionCallingReceivesNoTools() {
        var stg = stage(true, List.of(stubHandler("remember")));
        var request = new ChatCompletionRequest(
                "test-model", List.of(new MessageEntry(LlmRole.USER, "Hello", null, null)),
                false, null, null,
                List.of(new ToolDefinition("caller", "Unapproved", "{}")),
                null, null, null, null,
                Map.of(PipelineRequestKeys.MODEL_SUPPORTS_TOOLS, "false"));

        var prepared = stg.preDispatch(request, ROUTE);
        assertThat(prepared.tools()).isEmpty();
        assertThat(stg.beforeModelDispatch(prepared, ROUTE).tools()).isEmpty();
    }

    @Test
    void clientToolCannotGrantExecutableCapability() {
        var callerTool = new ToolDefinition(
                "custom_tool", "Custom", "{}");
        var stg = stage(true, List.of(stubHandler("remember")));
        var request = requestWithTools(List.of(callerTool));

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.tools()).hasSize(1);
        assertThat(result.tools())
                .extracting(ToolDefinition::name)
                .containsExactly("remember");
    }

    @Test
    void builtInTakesPrecedenceOverCaller() {
        var callerRemember = new ToolDefinition(
                "remember", "Caller version", "{}");
        var stg = stage(true, List.of(stubHandler("remember")));
        var request = requestWithTools(List.of(callerRemember));

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.tools()).hasSize(1);
        assertThat(result.tools().getFirst().description())
                .isEqualTo("Desc remember");
    }

    @Test
    void preservesNonToolFields() {
        var stg = stage(true, List.of(stubHandler("remember")));
        var request = requestWithTools(List.of());

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.modelIdentifier())
                .isEqualTo("test-model");
        assertThat(result.messages()).hasSize(1);
        assertThat(result.streaming()).isFalse();
    }

    @Test
    void preservesMessageContent() {
        var stg = stage(true, List.of(stubHandler("remember")));
        var request = requestWithTools(List.of());

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.messages().getFirst().content())
                .isEqualTo("Hello");
    }

    @Test
    void multipleDuplicatesFiltered() {
        var caller1 = new ToolDefinition(
                "remember", "Caller A", "{}");
        var caller2 = new ToolDefinition(
                "forget", "Caller B", "{}");
        var caller3 = new ToolDefinition(
                "unique", "Caller C", "{}");
        var stg = stage(true, List.of(
                stubHandler("remember"),
                stubHandler("forget")));
        var request = requestWithTools(
                List.of(caller1, caller2, caller3));

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.tools()).hasSize(2);
        assertThat(result.tools())
                .extracting(ToolDefinition::name)
                .containsExactly("remember", "forget");
        assertThat(result.tools().get(0).description())
                .isEqualTo("Desc remember");
        assertThat(result.tools().get(1).description())
                .isEqualTo("Desc forget");
    }

    @Test
    void resultToolsAreImmutable() {
        var stg = stage(true, List.of(stubHandler("remember")));
        var request = requestWithTools(List.of());

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.tools()).isUnmodifiable();
    }

    @Test
    void mergedResultToolsAreImmutable() {
        var callerTool = new ToolDefinition(
                "custom_tool", "Custom", "{}");
        var stg = stage(true, List.of(stubHandler("remember")));
        var request = requestWithTools(List.of(callerTool));

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.tools()).isUnmodifiable();
    }

    @Test
    void nullToolsResultIsImmutable() {
        var stg = stage(true, List.of(stubHandler("remember")));
        var request = new ChatCompletionRequest(
                "test-model",
                List.of(new MessageEntry(LlmRole.USER,
                        "Hello", null, null)),
                false, null, null,
                null, null, null, null, null, Map.of(PipelineRequestKeys.MODEL_SUPPORTS_TOOLS, "true"));

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.tools()).isUnmodifiable();
    }

    @Test
    void externalToolsInjected() {
        ExternalToolRegistry extReg = mock(ExternalToolRegistry.class);
        when(extReg.getToolDefinitions("test-tenant", null))
                .thenReturn(List.of(
                        new ToolDefinition(
                                "srv::search", "Search", "{}"),
                        new ToolDefinition(
                                "srv::index", "Index", "{}")));
        var stg = stage(true, List.of(), extReg);
        var request = requestWithTools(List.of());

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.tools()).hasSize(2);
        assertThat(result.tools())
                .extracting(ToolDefinition::name)
                .containsExactly("srv::search", "srv::index");
    }

    @Test
    void builtInPrecedenceOverExternal() {
        ExternalToolRegistry extReg = mock(ExternalToolRegistry.class);
        when(extReg.getToolDefinitions("test-tenant", null))
                .thenReturn(List.of(
                        new ToolDefinition(
                                "remember", "External ver", "{}")));
        var stg = stage(true,
                List.of(stubHandler("remember")), extReg);
        var request = requestWithTools(List.of());

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.tools()).hasSize(1);
        assertThat(result.tools().getFirst().description())
                .isEqualTo("Desc remember");
    }

    @Test
    void externalPrecedenceOverCaller() {
        ExternalToolRegistry extReg = mock(ExternalToolRegistry.class);
        when(extReg.getToolDefinitions("test-tenant", null))
                .thenReturn(List.of(
                        new ToolDefinition(
                                "shared_tool", "External ver",
                                "{}")));
        var callerTool = new ToolDefinition(
                "shared_tool", "Caller ver", "{}");
        var stg = stage(true, List.of(), extReg);
        var request = requestWithTools(List.of(callerTool));

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.tools()).hasSize(1);
        assertThat(result.tools().getFirst().description())
                .isEqualTo("External ver");
    }

    @Test
    void noExternalToolsWhenRegistryEmpty() {
        var stg = stage(true, List.of(stubHandler("remember")));
        var request = requestWithTools(List.of());

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.tools()).hasSize(1);
        assertThat(result.tools())
                .extracting(ToolDefinition::name)
                .containsExactly("remember");
    }

    @Test
    void externalToolsDisabledWhenInjectionDisabled() {
        ExternalToolRegistry extReg = mock(ExternalToolRegistry.class);
        when(extReg.getToolDefinitions("test-tenant", null))
                .thenReturn(List.of(
                        new ToolDefinition(
                                "srv::search", "Search", "{}")));
        var stg = stage(false, List.of(), extReg);
        var request = requestWithTools(List.of());

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.tools()).isEqualTo(request.tools());
    }

    @Test
    void mixedBuiltInExternalCallerMerged() {
        ExternalToolRegistry extReg = mock(ExternalToolRegistry.class);
        when(extReg.getToolDefinitions("test-tenant", null))
                .thenReturn(List.of(
                        new ToolDefinition(
                                "srv::search", "Ext search",
                                "{}")));
        var callerTool = new ToolDefinition(
                "custom_fn", "Caller fn", "{}");
        var stg = stage(true,
                List.of(stubHandler("remember")), extReg);
        var request = requestWithTools(List.of(callerTool));

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.tools()).hasSize(2);
        assertThat(result.tools())
                .extracting(ToolDefinition::name)
                .containsExactly(
                        "remember", "srv::search");
    }

    @Test
    void externalToolRegistryFailureGraceful() {
        ExternalToolRegistry extReg = mock(ExternalToolRegistry.class);
        when(extReg.getToolDefinitions("test-tenant", null))
                .thenThrow(new RuntimeException("catalogue down"));
        var stg = stage(true,
                List.of(stubHandler("remember")), extReg);
        var request = requestWithTools(List.of());

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.tools()).hasSize(1);
        assertThat(result.tools().getFirst().name())
                .isEqualTo("remember");
    }

    @Test
    void tenantIdExtractedFromRoute() {
        ExternalToolRegistry extReg = mock(ExternalToolRegistry.class);
        when(extReg.getToolDefinitions("test-tenant", null))
                .thenReturn(Collections.emptyList());
        var stg = stage(true,
                List.of(stubHandler("remember")), extReg);
        var request = requestWithTools(List.of());

        stg.preDispatch(request, ROUTE);

        verify(extReg).getToolDefinitions("test-tenant", null);
    }

    // --- Knowledge retrieval mode-aware tool filtering ---

    @Test
    void searchKnowledgeFilteredInAutomaticMode() {
        var resolver = modeResolverReturning(
                KnowledgeRetrievalMode.AUTOMATIC);
        var stg = stage(true, List.of(
                stubHandler("remember"),
                stubHandler("search_knowledge")),
                resolver);
        var request = requestWithTools(List.of());

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.tools()).hasSize(1);
        assertThat(result.tools())
                .extracting(ToolDefinition::name)
                .containsExactly("remember");
    }

    @Test
    void searchKnowledgeFilteredInOffMode() {
        var resolver = modeResolverReturning(
                KnowledgeRetrievalMode.OFF);
        var stg = stage(true, List.of(
                stubHandler("remember"),
                stubHandler("search_knowledge")),
                resolver);
        var request = requestWithTools(List.of());

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.tools()).hasSize(1);
        assertThat(result.tools())
                .extracting(ToolDefinition::name)
                .containsExactly("remember");
    }

    @Test
    void searchKnowledgeInjectedInToolMode() {
        var resolver = modeResolverReturning(
                KnowledgeRetrievalMode.TOOL);
        var stg = stage(true, List.of(
                stubHandler("remember"),
                stubHandler("search_knowledge")),
                resolver);
        var request = requestWithTools(List.of());

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.tools()).hasSize(2);
        assertThat(result.tools())
                .extracting(ToolDefinition::name)
                .containsExactly("remember", "search_knowledge");
    }

    @Test
    void searchKnowledgeInjectedInBothMode() {
        var resolver = modeResolverReturning(
                KnowledgeRetrievalMode.BOTH);
        var stg = stage(true, List.of(
                stubHandler("remember"),
                stubHandler("search_knowledge")),
                resolver);
        var request = requestWithTools(List.of());

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.tools()).hasSize(2);
        assertThat(result.tools())
                .extracting(ToolDefinition::name)
                .containsExactly("remember", "search_knowledge");
    }

    @Test
    void laterDispatchWithholdsKnowledgeToolWhenPolicyChanges() {
        var resolver = mock(KnowledgeRetrievalModeResolver.class);
        when(resolver.resolve(any(), any(), any())).thenReturn(
                KnowledgeRetrievalMode.BOTH, KnowledgeRetrievalMode.OFF);
        var stage = stage(true, List.of(stubHandler("remember"), stubHandler("search_knowledge")), resolver);
        var initial = stage.preDispatch(requestWithTools(List.of()), ROUTE);
        assertThat(initial.auxiliaryFields()).containsEntry(KnowledgeRetrievalModeResolver.REQUEST_MODE, "BOTH");
        assertThat(initial.tools()).extracting(ToolDefinition::name).contains("search_knowledge");

        var subsequent = stage.beforeModelDispatch(initial, ROUTE);
        assertThat(subsequent.tools()).extracting(ToolDefinition::name).containsExactly("remember");
    }

    @Test
    void modeResolverFailureWithholdsUnverifiedKnowledgeTool() {
        KnowledgeRetrievalModeResolver resolver =
                mock(KnowledgeRetrievalModeResolver.class);
        when(resolver.resolve(any(), any(), any()))
                .thenThrow(new RuntimeException("resolver down"));
        var stg = stage(true, List.of(
                stubHandler("remember"),
                stubHandler("search_knowledge")),
                resolver);
        var request = requestWithTools(List.of());

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.tools()).hasSize(1);
        assertThat(result.tools())
                .extracting(ToolDefinition::name)
                .containsExactly("remember");
    }

    @Test
    void automaticModeOnlyFiltersSearchKnowledge() {
        var resolver = modeResolverReturning(
                KnowledgeRetrievalMode.AUTOMATIC);
        var stg = stage(true, List.of(
                stubHandler("remember"),
                stubHandler("forget"),
                stubHandler("search_knowledge"),
                stubHandler("execute_code")),
                resolver);
        var request = requestWithTools(List.of());

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.tools()).hasSize(3);
        assertThat(result.tools())
                .extracting(ToolDefinition::name)
                .containsExactly("remember", "forget", "execute_code");
    }

    @Test
    void modeResolverReceivesCorrectContext() {
        KnowledgeRetrievalModeResolver resolver =
                mock(KnowledgeRetrievalModeResolver.class);
        when(resolver.resolve("test-tenant", "test-model", null))
                .thenReturn(KnowledgeRetrievalMode.BOTH);
        var stg = stage(true,
                List.of(stubHandler("remember")), resolver);
        var request = requestWithTools(List.of());

        stg.preDispatch(request, ROUTE);

        verify(resolver).resolve("test-tenant", "test-model", null);
    }

    @Test
    void unknownCapabilityDoesNotAuthorizeBuiltInsOrCallerDefinitions() {
        var input = new ChatCompletionRequest("model", List.of(new MessageEntry(LlmRole.USER, "Hello", null, null)),
                false, null, null, List.of(new ToolDefinition("caller", "Caller", "{}")),
                null, null, null, null, Map.of());
        var injection = stage(true, List.of(stubHandler("lookup")));
        assertThat(injection.preDispatch(input, ROUTE).tools()).isEmpty();
        assertThat(injection.beforeModelDispatch(input, ROUTE).tools()).isEmpty();
    }
}
