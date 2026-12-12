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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.ThreadRepository;
import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.ProviderConnection;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.RequestMetadata;
import ai.evacortex.nyravio.llm.ToolDefinition;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MemoryToolInstructionStageTest {

    private static final String TENANT = "t1";
    private static final String INSTRUCTION = "Memory tool instruction text";

    private MemoryModuleConfigResolver configResolver;
    private ThreadRepository threadRepository;
    private MemoryToolInstructionStage stage;
    private ProviderRoute route;

    @BeforeEach
    void setUp() {
        configResolver = mock(MemoryModuleConfigResolver.class);
        threadRepository = mock(ThreadRepository.class);
        stage = new MemoryToolInstructionStage(configResolver, threadRepository);
        route = new ProviderRoute(
                mock(ProviderConnection.class), TENANT, "corr-1");

        when(configResolver.resolve()).thenReturn(enabledConfig());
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
                true, true, false, 500, 10, 0.0, true,
                INSTRUCTION, "opening", ""));

        ChatCompletionRequest request = requestWithMemoryTools();

        ChatCompletionRequest result = stage.preDispatch(request, route);

        assertThat(result.tools()).noneMatch(
                t -> t.name().equals("remember") || t.name().equals("forget"));
    }

    @Test
    void stripsMemoryToolsWhenPerConversationDisabled() {
        String chatId = "thread-123";
        ChatThread thread = new ChatThread(TENANT, "user-1", "title", null, null, null);
        thread.setMemoryExtractionEnabled(false);

        when(threadRepository.findByIdAndTenantId(chatId, TENANT)).thenReturn(Optional.of(thread));

        ChatCompletionRequest request = requestWithMemoryToolsAndChatId(chatId);

        ChatCompletionRequest result = stage.preDispatch(request, route);

        assertThat(result.tools()).noneMatch(
                t -> t.name().equals("remember") || t.name().equals("forget"));
    }

    @Test
    void injectsInstructionWhenPerConversationEnabled() {
        String chatId = "thread-456";
        ChatThread thread = new ChatThread(TENANT, "user-1", "title", null, null, null);
        thread.setMemoryExtractionEnabled(true);

        when(threadRepository.findByIdAndTenantId(chatId, TENANT)).thenReturn(Optional.of(thread));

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
        when(threadRepository.findByIdAndTenantId(chatId, TENANT))
                .thenThrow(new RuntimeException("DB error"));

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
        ChatThread thread = new ChatThread(TENANT, "user-1", "title", null, null, null);
        thread.setMemoryExtractionEnabled(false);
        when(threadRepository.findByIdAndTenantId(chatId, TENANT))
                .thenReturn(Optional.of(thread));

        ChatCompletionRequest request = requestWithMemoryToolsAndChatId(chatId);

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.tools()).noneMatch(
                t -> t.name().equals("remember") || t.name().equals("forget"));
        assertThat(result.tools()).hasSize(1);
    }

    @Test
    void beforeModelDispatchFailsClosedOnThreadLookupError() {
        String chatId = "thread-fail";
        when(threadRepository.findByIdAndTenantId(chatId, TENANT))
                .thenThrow(new RuntimeException("DB timeout"));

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
                true, true, true, 500, 10, 0.0, true,
                INSTRUCTION, "opening", "");
    }

    private MemoryModuleConfig disabledConfig() {
        return new MemoryModuleConfig(
                false, true, true, 500, 10, 0.0, true,
                INSTRUCTION, "opening", "");
    }
}
