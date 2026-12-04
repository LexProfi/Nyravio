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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.ThreadRepository;
import ai.evacortex.nyravio.context.DurableUserFactsProvider;
import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.ProviderConnection;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.RequestMetadata;
import ai.evacortex.nyravio.llm.StageCategory;
import ai.evacortex.nyravio.llm.ToolDefinition;
import java.util.ArrayList;
import java.util.HashMap;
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
    private PersonalMemoryService memoryService;
    private MemoryToolInstructionStage stage;
    private ProviderRoute route;

    @BeforeEach
    void setUp() {
        configResolver = mock(MemoryModuleConfigResolver.class);
        threadRepository = mock(ThreadRepository.class);
        memoryService = mock(PersonalMemoryService.class);
        stage = new MemoryToolInstructionStage(configResolver, threadRepository, memoryService);
        route = new ProviderRoute(
                mock(ProviderConnection.class), TENANT, "corr-1");

        when(configResolver.resolve(TENANT)).thenReturn(enabledConfig());
    }

    @Test
    void priorityIsEleven() {
        assertThat(stage.priority()).isEqualTo(11);
    }

    @Test
    void categoryIsRequired() {
        assertThat(stage.category()).isEqualTo(StageCategory.REQUIRED);
        assertThat(stage.category().isFailClosed()).isTrue();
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
        when(configResolver.resolve(TENANT)).thenReturn(disabledConfig());

        ChatCompletionRequest request = requestWithMemoryTools();

        ChatCompletionRequest result = stage.preDispatch(request, route);

        assertThat(result.tools()).noneMatch(
                t -> t.name().equals("remember") || t.name().equals("forget"));
        assertThat(result.tools()).hasSize(1);
        assertThat(result.tools().getFirst().name()).isEqualTo("other_tool");
    }

    @Test
    void stripsMemoryToolsWhenToolExposureDisabled() {
        when(configResolver.resolve(TENANT)).thenReturn(new MemoryModuleConfig(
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
    void threadLookupFailure_stripsMemoryTools_failClosed() {
        String chatId = "thread-err";
        when(threadRepository.findByIdAndTenantId(chatId, TENANT))
                .thenThrow(new RuntimeException("DB error"));

        ChatCompletionRequest request = requestWithMemoryToolsAndChatId(chatId);

        ChatCompletionRequest result = stage.preDispatch(request, route);

        assertThat(result.tools()).noneMatch(
                t -> t.name().equals("remember") || t.name().equals("forget"));
        assertThat(result.tools()).hasSize(1);
        assertThat(result.tools().getFirst().name()).isEqualTo("other_tool");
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

    // ── beforeModelDispatch / in-flight recheck ───────────────────────

    @Test
    void beforeModelDispatch_noToolResults_returnsUnchanged() {
        ChatCompletionRequest request = requestWithMemoryFacts(List.of("fact-1"));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result).isSameAs(request);
    }

    @Test
    void beforeModelDispatch_factsUnchanged_returnsUnchanged() {
        UserFact fact = stubFact("f1", "User likes Java");
        when(memoryService.verifyActiveByContent(eq(TENANT), eq("user-1"), any(), any()))
                .thenReturn(List.of(fact));

        ChatCompletionRequest request = requestWithToolResultsAndMemory(
                List.of(fact));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result).isSameAs(request);
    }

    @Test
    void beforeModelDispatch_factForgotten_rebuildsMemoryBlock() {
        UserFact fact1 = stubFact("f1", "User likes Java");
        UserFact fact2 = stubFact("f2", "User works at ACME");

        // Originally both facts in context, now only fact1 is active
        when(memoryService.verifyActiveByContent(eq(TENANT), eq("user-1"), any(), any()))
                .thenReturn(List.of(fact1));

        ChatCompletionRequest request = requestWithToolResultsAndMemory(
                List.of(fact1, fact2));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result).isNotSameAs(request);
        int memIdx = MemoryToolInstructionStage.findMemoryFactsMessageIndex(result.messages());
        assertThat(memIdx).isGreaterThanOrEqualTo(0);
        String content = result.messages().get(memIdx).content();
        assertThat(content).contains("User likes Java");
        assertThat(content).doesNotContain("User works at ACME");
    }

    @Test
    void beforeModelDispatch_allFactsForgotten_removesMemoryMessage() {
        when(memoryService.verifyActiveByContent(eq(TENANT), eq("user-1"), any(), any()))
                .thenReturn(List.of());

        UserFact fact = stubFact("f1", "User likes Java");
        ChatCompletionRequest request = requestWithToolResultsAndMemory(List.of(fact));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result).isNotSameAs(request);
        int memIdx = MemoryToolInstructionStage.findMemoryFactsMessageIndex(result.messages());
        assertThat(memIdx).isEqualTo(-1);
    }

    @Test
    void beforeModelDispatch_configDisabled_removesMemoryMessage() {
        when(configResolver.resolve(TENANT)).thenReturn(disabledConfig());

        UserFact fact = stubFact("f1", "User likes Java");
        ChatCompletionRequest request = requestWithToolResultsAndMemory(List.of(fact));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result).isNotSameAs(request);
        int memIdx = MemoryToolInstructionStage.findMemoryFactsMessageIndex(result.messages());
        assertThat(memIdx).isEqualTo(-1);
    }

    @Test
    void beforeModelDispatch_noUserMetadata_returnsUnchanged() {
        UserFact fact = stubFact("f1", "User likes Java");
        ChatCompletionRequest request = requestWithToolResultsAndMemoryNoMeta(List.of(fact));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result).isSameAs(request);
    }

    @Test
    void beforeModelDispatch_factForgotten_updatesAuxiliaryFields() {
        UserFact fact1 = stubFact("f1", "User likes Java");
        when(memoryService.verifyActiveByContent(eq(TENANT), eq("user-1"), any(), any()))
                .thenReturn(List.of(fact1));

        ChatCompletionRequest request = requestWithToolResultsAndMemory(
                List.of(fact1, stubFact("f2", "User works at ACME")));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.auxiliaryFields().get("nyravio.memory_facts_count"))
                .isEqualTo("1");
    }

    @Test
    void beforeModelDispatch_allFactsForgotten_removesAuxiliaryField() {
        when(memoryService.verifyActiveByContent(eq(TENANT), eq("user-1"), any(), any()))
                .thenReturn(List.of());

        UserFact fact = stubFact("f1", "User likes Java");
        ChatCompletionRequest request = requestWithToolResultsAndMemory(List.of(fact));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.auxiliaryFields().containsKey("nyravio.memory_facts_count"))
                .isFalse();
    }

    @Test
    void beforeModelDispatch_verifiesExistingFactsByContent_notTopK() {
        UserFact fact1 = stubFact("f1", "User likes Java");
        UserFact fact2 = stubFact("f2", "User works at ACME");

        // verifyActiveByContent returns only fact1 (fact2 was forgotten)
        when(memoryService.verifyActiveByContent(eq(TENANT), eq("user-1"), any(),
                eq(List.of("User likes Java", "User works at ACME"))))
                .thenReturn(List.of(fact1));

        ChatCompletionRequest request = requestWithToolResultsAndMemory(
                List.of(fact1, fact2));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        // Verify content-based verification was used, not topK re-query
        verify(memoryService).verifyActiveByContent(
                eq(TENANT), eq("user-1"), any(), any());
    }

    @Test
    void beforeModelDispatch_configDisabled_stripsMemoryTools() {
        when(configResolver.resolve(TENANT)).thenReturn(disabledConfig());

        UserFact fact = stubFact("f1", "User likes Java");
        ChatCompletionRequest request = requestWithToolResultsMemoryAndTools(List.of(fact));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.tools()).noneMatch(
                t -> t.name().equals("remember") || t.name().equals("forget"));
        assertThat(result.tools()).hasSize(1);
        assertThat(result.tools().getFirst().name()).isEqualTo("other_tool");
    }

    @Test
    void beforeModelDispatch_configDisabled_removesAuxiliaryField() {
        when(configResolver.resolve(TENANT)).thenReturn(disabledConfig());

        UserFact fact = stubFact("f1", "User likes Java");
        ChatCompletionRequest request = requestWithToolResultsMemoryAndTools(List.of(fact));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.auxiliaryFields().containsKey("nyravio.memory_facts_count"))
                .isFalse();
    }

    @Test
    void beforeModelDispatch_recheckException_removesMemory_failClosed() {
        when(configResolver.resolve(TENANT)).thenThrow(new RuntimeException("DB down"));

        UserFact fact = stubFact("f1", "User likes Java");
        ChatCompletionRequest request = requestWithToolResultsAndMemory(List.of(fact));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result).isNotSameAs(request);
        int memIdx = MemoryToolInstructionStage.findMemoryFactsMessageIndex(result.messages());
        assertThat(memIdx).isEqualTo(-1);
        assertThat(result.auxiliaryFields().containsKey("nyravio.memory_facts_count"))
                .isFalse();
    }

    @Test
    void findMemoryFactsMessageIndex_ignoresNonUserMessages() {
        String factsContent = DurableUserFactsProvider.formatFactBlock(
                List.of(stubFact("f1", "fact")), enabledConfig());
        List<MessageEntry> messages = List.of(
                new MessageEntry(LlmRole.SYSTEM, factsContent, null, null),
                new MessageEntry(LlmRole.USER, "Hello", null, null));

        assertThat(MemoryToolInstructionStage.findMemoryFactsMessageIndex(messages))
                .isEqualTo(-1);
    }

    @Test
    void findMemoryFactsMessageIndex_ignoresUserMessageWithoutPrefix() {
        List<MessageEntry> messages = List.of(
                new MessageEntry(LlmRole.USER,
                        "Some text with " + DurableUserFactsProvider.FACTS_BEGIN,
                        null, null));

        assertThat(MemoryToolInstructionStage.findMemoryFactsMessageIndex(messages))
                .isEqualTo(-1);
    }

    @Test
    void readAssembledFactsCount_missingField_returnsZero() {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "model", List.of(), true, null, null, List.of(), null, null, null,
                null, Map.of());

        assertThat(MemoryToolInstructionStage.readAssembledFactsCount(request))
                .isEqualTo(0);
    }

    @Test
    void readAssembledFactsCount_validField_returnsCount() {
        Map<String, String> aux = new HashMap<>();
        aux.put("nyravio.memory_facts_count", "5");
        ChatCompletionRequest request = new ChatCompletionRequest(
                "model", List.of(), true, null, null, List.of(), null, null, null,
                null, aux);

        assertThat(MemoryToolInstructionStage.readAssembledFactsCount(request))
                .isEqualTo(5);
    }

    @Test
    void readAssembledFactsCount_invalidField_returnsZero() {
        Map<String, String> aux = new HashMap<>();
        aux.put("nyravio.memory_facts_count", "not-a-number");
        ChatCompletionRequest request = new ChatCompletionRequest(
                "model", List.of(), true, null, null, List.of(), null, null, null,
                null, aux);

        assertThat(MemoryToolInstructionStage.readAssembledFactsCount(request))
                .isEqualTo(0);
    }

    private ChatCompletionRequest requestWithMemoryFacts(List<String> factContents) {
        List<MessageEntry> messages = new ArrayList<>();
        messages.add(new MessageEntry(LlmRole.SYSTEM, "system prompt", null, null));
        List<UserFact> facts = factContents.stream()
                .map(c -> stubFact("id", c)).toList();
        String body = DurableUserFactsProvider.formatFactBlock(facts, enabledConfig());
        messages.add(new MessageEntry(LlmRole.USER, body, null, null));
        messages.add(new MessageEntry(LlmRole.USER, "Hello", null, null));
        Map<String, String> aux = new HashMap<>();
        aux.put("nyravio.memory_facts_count", String.valueOf(facts.size()));
        return new ChatCompletionRequest(
                "model", messages, true, null, null, List.of(), null, null, null,
                new RequestMetadata("user-1", null, "corr"), aux);
    }

    private ChatCompletionRequest requestWithToolResultsAndMemory(List<UserFact> facts) {
        List<MessageEntry> messages = new ArrayList<>();
        messages.add(new MessageEntry(LlmRole.SYSTEM, "system prompt", null, null));
        String body = DurableUserFactsProvider.formatFactBlock(facts, enabledConfig());
        messages.add(new MessageEntry(LlmRole.USER, body, null, null));
        messages.add(new MessageEntry(LlmRole.USER, "Hello", null, null));
        messages.add(new MessageEntry(LlmRole.ASSISTANT, null, null,
                "[{\"id\":\"tc1\",\"name\":\"remember\",\"arguments\":\"{}\"}]"));
        messages.add(new MessageEntry(LlmRole.TOOL, "{\"status\":\"ok\"}", "tc1", null));
        Map<String, String> aux = new HashMap<>();
        aux.put("nyravio.memory_facts_count", String.valueOf(facts.size()));
        return new ChatCompletionRequest(
                "model", messages, true, null, null, List.of(), null, null, null,
                new RequestMetadata("user-1", null, "corr"), aux);
    }

    private ChatCompletionRequest requestWithToolResultsAndMemoryNoMeta(List<UserFact> facts) {
        List<MessageEntry> messages = new ArrayList<>();
        messages.add(new MessageEntry(LlmRole.SYSTEM, "system prompt", null, null));
        String body = DurableUserFactsProvider.formatFactBlock(facts, enabledConfig());
        messages.add(new MessageEntry(LlmRole.USER, body, null, null));
        messages.add(new MessageEntry(LlmRole.USER, "Hello", null, null));
        messages.add(new MessageEntry(LlmRole.TOOL, "{\"status\":\"ok\"}", "tc1", null));
        return new ChatCompletionRequest(
                "model", messages, true, null, null, List.of(), null, null, null,
                null, Map.of());
    }

    private ChatCompletionRequest requestWithToolResultsMemoryAndTools(
            List<UserFact> facts) {
        List<MessageEntry> messages = new ArrayList<>();
        messages.add(new MessageEntry(LlmRole.SYSTEM, "system prompt", null, null));
        String body = DurableUserFactsProvider.formatFactBlock(facts, enabledConfig());
        messages.add(new MessageEntry(LlmRole.USER, body, null, null));
        messages.add(new MessageEntry(LlmRole.USER, "Hello", null, null));
        messages.add(new MessageEntry(LlmRole.ASSISTANT, null, null,
                "[{\"id\":\"tc1\",\"name\":\"remember\",\"arguments\":\"{}\"}]"));
        messages.add(new MessageEntry(LlmRole.TOOL, "{\"status\":\"ok\"}", "tc1", null));
        Map<String, String> aux = new HashMap<>();
        aux.put("nyravio.memory_facts_count", String.valueOf(facts.size()));
        return new ChatCompletionRequest(
                "model", messages, true, null, null,
                List.of(
                        new ToolDefinition("remember", "Remember a fact", "{}"),
                        new ToolDefinition("forget", "Forget a fact", "{}"),
                        new ToolDefinition("other_tool", "Other", "{}")),
                null, null, null,
                new RequestMetadata("user-1", null, "corr"), aux);
    }

    private static UserFact stubFact(String id, String content) {
        UserFact fact = new UserFact("t1", "user-1", content, "general", null, null, null);
        return fact;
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
