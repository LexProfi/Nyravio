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
package ai.evacortex.nyravio.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.ProviderConnection;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.RequestMetadata;
import ai.evacortex.nyravio.llm.ToolDefinition;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MemoryToolInstructionStageTest {

    private static final String TENANT = "t1";
    private static final String INSTRUCTION = "Memory tool instruction text";

    private MemoryModuleConfigResolver configResolver;
    private MemoryOperationPolicy operationPolicy;
    private MemoryToolInstructionStage stage;
    private ProviderRoute route;

    @BeforeEach
    void setUp() {
        configResolver = mock(MemoryModuleConfigResolver.class);
        operationPolicy = mock(MemoryOperationPolicy.class);
        stage = new MemoryToolInstructionStage(operationPolicy, configResolver);
        route = new ProviderRoute(
                mock(ProviderConnection.class), TENANT, "corr-1");

        when(configResolver.resolve()).thenReturn(enabledConfig());
        when(operationPolicy.checkAutoExtraction(anyString(), any()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(true, null));
    }

    @Test
    void priorityIsEleven() {
        assertThat(stage.priority()).isEqualTo(11);
    }

    @Test
    void noOpWhenNoMemoryToolsPresent() {
        ChatCompletionRequest request = requestWith(
                List.of(new ToolDefinition("search_knowledge", "desc", "{}"))
        );

        ChatCompletionRequest result = stage.preDispatch(request, route);

        assertThat(result).isSameAs(request);
    }

    @Test
    void noOpWhenToolsNull() {
        ChatCompletionRequest request = requestWith(null);

        ChatCompletionRequest result = stage.preDispatch(request, route);

        assertThat(result).isSameAs(request);
    }

    @Test
    void noOpWhenToolsEmpty() {
        ChatCompletionRequest request = requestWith(List.of());

        ChatCompletionRequest result = stage.preDispatch(request, route);

        assertThat(result).isSameAs(request);
    }

    @Test
    void injectsInstructionWhenMemoryToolsPresent() {
        ChatCompletionRequest request = requestWithMemoryTools();

        ChatCompletionRequest result = stage.preDispatch(request, route);

        assertThat(result.tools()).isEqualTo(request.tools());
        boolean hasInstruction = result.messages().stream()
                .anyMatch(m -> m.role() == LlmRole.DEVELOPER
                        && m.content().equals(INSTRUCTION));
        assertThat(hasInstruction).isTrue();
    }

    @Test
    void stripsMemoryToolsWhenModuleDisabled() {
        when(configResolver.resolve()).thenReturn(disabledConfig());
        when(operationPolicy.checkAutoExtraction(anyString(), any()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(false, "memory_module_disabled"));

        ChatCompletionRequest request = requestWithMemoryTools();

        ChatCompletionRequest result = stage.preDispatch(request, route);

        assertThat(result.tools()).noneMatch(
                t -> t.name().equals("remember") || t.name().equals("forget"));
        assertThat(result.tools()).hasSize(1);
        assertThat(result.tools().getFirst().name()).isEqualTo("other_tool");
    }

    @Test
    void stripsMemoryToolsWhenToolExposureDisabled() {
        when(configResolver.resolve()).thenReturn(new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.ACTIVE, true, false, 500, 10, 0.0, true,
                INSTRUCTION, "opening", ""));
        when(operationPolicy.checkAutoExtraction(anyString(), any()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(false, "tool_exposure_disabled"));

        ChatCompletionRequest request = requestWithMemoryTools();

        ChatCompletionRequest result = stage.preDispatch(request, route);

        assertThat(result.tools()).noneMatch(
                t -> t.name().equals("remember") || t.name().equals("forget"));
    }

    @Test
    void stripsMemoryToolsWhenPerConversationDisabled() {
        String chatId = "thread-123";
        when(operationPolicy.checkAutoExtraction(TENANT, chatId))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(false, "conversation_extraction_disabled"));

        ChatCompletionRequest request = requestWithMemoryToolsAndChatId(chatId);

        ChatCompletionRequest result = stage.preDispatch(request, route);

        assertThat(result.tools()).noneMatch(
                t -> t.name().equals("remember") || t.name().equals("forget"));
    }

    @Test
    void injectsInstructionWhenPerConversationEnabled() {
        String chatId = "thread-456";
        when(operationPolicy.checkAutoExtraction(TENANT, chatId))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(true, null));

        ChatCompletionRequest request = requestWithMemoryToolsAndChatId(chatId);

        ChatCompletionRequest result = stage.preDispatch(request, route);

        assertThat(result.tools()).anyMatch(t -> t.name().equals("remember"));
        boolean hasInstruction = result.messages().stream()
                .anyMatch(m -> m.content().equals(INSTRUCTION));
        assertThat(hasInstruction).isTrue();
    }

    @Test
    void stripsMemoryToolsOnThreadLookupFailure() {
        String chatId = "thread-err";
        when(operationPolicy.checkAutoExtraction(TENANT, chatId))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(false, "conversation_toggle_unreadable"));

        ChatCompletionRequest request = requestWithMemoryToolsAndChatId(chatId);

        ChatCompletionRequest result = stage.preDispatch(request, route);

        assertThat(result.tools()).noneMatch(
                t -> t.name().equals("remember") || t.name().equals("forget"));
        assertThat(result.tools()).hasSize(1);
    }

    @Test
    void beforeModelDispatchNoOpWithoutMemoryTools() {
        ChatCompletionRequest request = requestWith(
                List.of(new ToolDefinition("search_knowledge", "desc", "{}")));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result).isSameAs(request);
    }

    @Test
    void beforeModelDispatchStripsWhenModuleDisabled() {
        when(configResolver.resolve()).thenReturn(disabledConfig());
        when(operationPolicy.checkAutoExtraction(anyString(), any()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(false, "memory_module_disabled"));

        ChatCompletionRequest request = requestWithMemoryTools();

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.tools()).noneMatch(
                t -> t.name().equals("remember") || t.name().equals("forget"));
        assertThat(result.tools()).hasSize(1);
    }

    @Test
    void beforeModelDispatchPassesThroughWhenEnabled() {
        ChatCompletionRequest request = requestWithMemoryTools();

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result).isSameAs(request);
    }

    @Test
    void beforeModelDispatchStripsWhenConversationPolicyDisabled() {
        String chatId = "thread-policy-change";
        when(operationPolicy.checkAutoExtraction(TENANT, chatId))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(false, "conversation_extraction_disabled"));

        ChatCompletionRequest request = requestWithMemoryToolsAndChatId(chatId);

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.tools()).noneMatch(
                t -> t.name().equals("remember") || t.name().equals("forget"));
        assertThat(result.tools()).hasSize(1);
    }

    @Test
    void beforeModelDispatchFailsClosedOnThreadLookupError() {
        String chatId = "thread-fail";
        when(operationPolicy.checkAutoExtraction(TENANT, chatId))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(false, "conversation_toggle_unreadable"));

        ChatCompletionRequest request = requestWithMemoryToolsAndChatId(chatId);

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.tools()).noneMatch(
                t -> t.name().equals("remember") || t.name().equals("forget"));
        assertThat(result.tools()).hasSize(1);
    }

    @Test
    void hasMemoryToolsDetectsRemember() {
        assertThat(MemoryToolInstructionStage.hasMemoryTools(
                List.of(new ToolDefinition("remember", "d", "{}")))).isTrue();
    }

    @Test
    void hasMemoryToolsDetectsForget() {
        assertThat(MemoryToolInstructionStage.hasMemoryTools(
                List.of(new ToolDefinition("forget", "d", "{}")))).isTrue();
    }

    @Test
    void hasMemoryToolsReturnsFalseForOthers() {
        assertThat(MemoryToolInstructionStage.hasMemoryTools(
                List.of(new ToolDefinition("search", "d", "{}")))).isFalse();
    }

    private ChatCompletionRequest requestWith(List<ToolDefinition> tools) {
        return new ChatCompletionRequest(
                "model", List.of(new MessageEntry(LlmRole.SYSTEM, "sys", null, null)),
                true, null, null, tools, null, null, null,
                new RequestMetadata("user-1", null, "corr"), Map.of());
    }

    private ChatCompletionRequest requestWithMemoryTools() {
        return requestWith(List.of(
                new ToolDefinition("remember", "Remember a fact", "{}"),
                new ToolDefinition("forget", "Forget a fact", "{}"),
                new ToolDefinition("other_tool", "Other", "{}")));
    }

    private ChatCompletionRequest requestWithMemoryToolsAndChatId(String chatId) {
        return new ChatCompletionRequest(
                "model", List.of(new MessageEntry(LlmRole.SYSTEM, "sys", null, null)),
                true, null, null,
                List.of(
                        new ToolDefinition("remember", "Remember a fact", "{}"),
                        new ToolDefinition("forget", "Forget a fact", "{}"),
                        new ToolDefinition("other_tool", "Other", "{}")),
                null, null, null,
                new RequestMetadata("user-1", null, "corr"),
                Map.of("chat_id", chatId));
    }

    private MemoryModuleConfig enabledConfig() {
        return new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.ACTIVE,
                true, true, 500, 10, 0.0, true,
                INSTRUCTION, "opening", "");
    }

    private MemoryModuleConfig disabledConfig() {
        return new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.EXPLICITLY_DISABLED,
                true, true, 500, 10, 0.0, true,
                INSTRUCTION, "opening", "");
    }

    @Test
    void preparingTheSameTurnAgainKeepsOneMemoryInstruction() {
        var first = stage.preDispatch(requestWithMemoryTools(), route);
        assertThat(stage.preDispatch(first, route).messages()).isEqualTo(first.messages());
    }
}
