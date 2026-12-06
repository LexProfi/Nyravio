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
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MemoryToolInstructionStageTest {

    private static final String TENANT = "t1";
    private static final String INSTRUCTION = "Memory tool instruction text";

    private MemoryModuleConfigResolver configResolver;
    private MemoryOperationPolicy operationPolicy;
    private PersonalMemoryService memoryService;
    private MemoryUsageAccountingService usageAccountingService;
    private MemoryToolInstructionStage stage;
    private ProviderRoute route;

    @BeforeEach
    void setUp() {
        configResolver = mock(MemoryModuleConfigResolver.class);
        operationPolicy = mock(MemoryOperationPolicy.class);
        memoryService = mock(PersonalMemoryService.class);
        usageAccountingService = mock(MemoryUsageAccountingService.class);
        stage = new MemoryToolInstructionStage(
                configResolver, operationPolicy, memoryService, usageAccountingService);
        route = new ProviderRoute(
                mock(ProviderConnection.class), TENANT, "corr-1");

        when(configResolver.resolve(TENANT)).thenReturn(enabledConfig());
        when(operationPolicy.checkAutoRecall(any(), any()))
                .thenReturn(MemoryOperationPolicy.PolicyResult.OK);
        when(operationPolicy.checkAutoExtraction(any(), any()))
                .thenReturn(MemoryOperationPolicy.PolicyResult.OK);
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
    void stripsMemoryToolsWhenPolicyDenies() {
        when(operationPolicy.checkAutoExtraction(eq(TENANT), any()))
                .thenReturn(new MemoryOperationPolicy.PolicyResult(
                        false, "Memory management is currently disabled"));

        ChatCompletionRequest request = requestWithMemoryTools();

        ChatCompletionRequest result = stage.preDispatch(request, route);

        assertThat(result.tools()).noneMatch(
                t -> t.name().equals("remember") || t.name().equals("forget"));
        assertThat(result.tools()).hasSize(1);
        assertThat(result.tools().getFirst().name()).isEqualTo("other_tool");
    }

    @Test
    void stripsMemoryToolsWhenPolicyDeniesPerConversation() {
        String chatId = "thread-123";
        when(operationPolicy.checkAutoExtraction(TENANT, chatId))
                .thenReturn(new MemoryOperationPolicy.PolicyResult(
                        false, "Memory extraction is disabled for this conversation"));

        ChatCompletionRequest request = requestWithMemoryToolsAndChatId(chatId);

        ChatCompletionRequest result = stage.preDispatch(request, route);

        assertThat(result.tools()).noneMatch(
                t -> t.name().equals("remember") || t.name().equals("forget"));
    }

    @Test
    void injectsInstructionWhenPolicyAllows() {
        String chatId = "thread-456";

        ChatCompletionRequest request = requestWithMemoryToolsAndChatId(chatId);

        ChatCompletionRequest result = stage.preDispatch(request, route);

        assertThat(result.tools()).anyMatch(t -> t.name().equals("remember"));
        boolean hasInstruction = result.messages().stream()
                .anyMatch(m -> m.content().equals(INSTRUCTION));
        assertThat(hasInstruction).isTrue();
    }

    @Test
    void passesConversationIdToPolicy() {
        String chatId = "thread-789";
        ChatCompletionRequest request = requestWithMemoryToolsAndChatId(chatId);

        stage.preDispatch(request, route);

        verify(operationPolicy).checkAutoExtraction(TENANT, chatId);
    }

    @Test
    void passesNullChatIdWhenNoAuxFields() {
        ChatCompletionRequest request = requestWithMemoryTools();

        stage.preDispatch(request, route);

        verify(operationPolicy).checkAutoExtraction(eq(TENANT), any());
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
    void beforeModelDispatch_firstDispatch_verifiesFactsAndReturnsUnchangedWhenAllActive() {
        UserFact fact = stubFact("f1", "User likes Java");
        when(memoryService.verifyActiveByIds(eq(TENANT), eq("user-1"), org.mockito.ArgumentMatchers.isNull(), eq(List.of("f1"))))
                .thenReturn(List.of(fact));

        ChatCompletionRequest request = requestWithMemoryFacts(List.of(fact));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result).isSameAs(request);
        verify(memoryService).verifyActiveByIds(TENANT, "user-1", null, List.of("f1"));
    }

    @Test
    void beforeModelDispatch_factsUnchanged_returnsUnchanged() {
        UserFact fact = stubFact("f1", "User likes Java");
        when(memoryService.verifyActiveByIds(eq(TENANT), eq("user-1"), org.mockito.ArgumentMatchers.isNull(), eq(List.of("f1"))))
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

        when(memoryService.verifyActiveByIds(eq(TENANT), eq("user-1"), org.mockito.ArgumentMatchers.isNull(),
                eq(List.of("f1", "f2"))))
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
        when(memoryService.verifyActiveByIds(eq(TENANT), eq("user-1"), org.mockito.ArgumentMatchers.isNull(), eq(List.of("f1"))))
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
    void beforeModelDispatch_noUserMetadata_removesUnverifiedMemory() {
        UserFact fact = stubFact("f1", "User likes Java");
        ChatCompletionRequest request = requestWithToolResultsAndMemoryNoMeta(List.of(fact));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(MemoryToolInstructionStage.findMemoryFactsMessageIndex(result.messages()))
                .isEqualTo(-1);
        assertThat(result.auxiliaryFields()).doesNotContainKeys(
                "nyravio.memory_facts_count", "nyravio.memory_fact_ids");
    }

    @Test
    void beforeModelDispatch_factForgotten_updatesAuxiliaryFields() {
        UserFact fact1 = stubFact("f1", "User likes Java");
        UserFact fact2 = stubFact("f2", "User works at ACME");
        when(memoryService.verifyActiveByIds(eq(TENANT), eq("user-1"), org.mockito.ArgumentMatchers.isNull(),
                eq(List.of("f1", "f2"))))
                .thenReturn(List.of(fact1));

        ChatCompletionRequest request = requestWithToolResultsAndMemory(
                List.of(fact1, fact2));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.auxiliaryFields().get("nyravio.memory_facts_count"))
                .isEqualTo("1");
    }

    @Test
    void beforeModelDispatch_allFactsForgotten_removesAuxiliaryField() {
        when(memoryService.verifyActiveByIds(eq(TENANT), eq("user-1"), org.mockito.ArgumentMatchers.isNull(), eq(List.of("f1"))))
                .thenReturn(List.of());

        UserFact fact = stubFact("f1", "User likes Java");
        ChatCompletionRequest request = requestWithToolResultsAndMemory(List.of(fact));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.auxiliaryFields().containsKey("nyravio.memory_facts_count"))
                .isFalse();
    }

    @Test
    void beforeModelDispatch_verifiesFactsByIds() {
        UserFact fact1 = stubFact("f1", "User likes Java");
        UserFact fact2 = stubFact("f2", "User works at ACME");

        when(memoryService.verifyActiveByIds(eq(TENANT), eq("user-1"), org.mockito.ArgumentMatchers.isNull(),
                eq(List.of("f1", "f2"))))
                .thenReturn(List.of(fact1));

        ChatCompletionRequest request = requestWithToolResultsAndMemory(
                List.of(fact1, fact2));

        stage.beforeModelDispatch(request, route);

        verify(memoryService).verifyActiveByIds(
                eq(TENANT), eq("user-1"), org.mockito.ArgumentMatchers.isNull(), eq(List.of("f1", "f2")));
    }

    @Test
    void beforeModelDispatch_configDisabled_stripsMemoryTools() {
        when(configResolver.resolve(TENANT)).thenReturn(disabledConfig());
        when(operationPolicy.checkAutoRecall(eq(TENANT), any()))
                .thenReturn(new MemoryOperationPolicy.PolicyResult(false, "disabled"));
        when(operationPolicy.checkAutoExtraction(eq(TENANT), any()))
                .thenReturn(new MemoryOperationPolicy.PolicyResult(false, "disabled"));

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
    void beforeModelDispatch_recheckFailureAlsoRevokesMemoryTools() {
        when(configResolver.resolve(TENANT)).thenThrow(new RuntimeException("DB down"));
        UserFact fact = stubFact("f1", "User likes Java");
        ChatCompletionRequest request = requestWithToolResultsMemoryAndTools(List.of(fact));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(MemoryToolInstructionStage.findMemoryFactsMessageIndex(result.messages()))
                .isEqualTo(-1);
        assertThat(result.auxiliaryFields()).doesNotContainKeys(
                "nyravio.memory_facts_count", "nyravio.memory_fact_ids");
        assertThat(result.tools()).extracting(ToolDefinition::name)
                .containsExactly("other_tool");
    }

    @Test
    void beforeModelDispatch_emptySelectionMetadataCannotAuthorizeRecall() {
        UserFact fact = stubFact("f1", "User likes Java");
        ChatCompletionRequest request = requestWithMemoryFactsAndVersions(List.of(fact), "");

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(MemoryToolInstructionStage.findMemoryFactsMessageIndex(result.messages()))
                .isEqualTo(-1);
        assertThat(result.auxiliaryFields()).doesNotContainKeys(
                "nyravio.memory_facts_count", "nyravio.memory_fact_ids");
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
    void readAssembledFactRefs_skipsEmptySegments() {
        Map<String, String> aux = new HashMap<>();
        aux.put("nyravio.memory_fact_ids", "f1:0,,f2:1");
        ChatCompletionRequest request = new ChatCompletionRequest(
                "model", List.of(), true, null, null, List.of(), null, null, null,
                null, aux);

        var refs = MemoryToolInstructionStage.readAssembledFactRefs(request);

        assertThat(refs).hasSize(2);
        assertThat(refs.get(0).id()).isEqualTo("f1");
        assertThat(refs.get(0).version()).isEqualTo(0);
        assertThat(refs.get(1).id()).isEqualTo("f2");
        assertThat(refs.get(1).version()).isEqualTo(1);
    }

    @Test
    void readAssembledFactRefs_parsesVersionFormat() {
        Map<String, String> aux = new HashMap<>();
        aux.put("nyravio.memory_fact_ids", "f1:3,f2:7");
        ChatCompletionRequest request = new ChatCompletionRequest(
                "model", List.of(), true, null, null, List.of(), null, null, null,
                null, aux);

        var refs = MemoryToolInstructionStage.readAssembledFactRefs(request);

        assertThat(refs).hasSize(2);
        assertThat(refs.get(0)).isEqualTo(
                new MemoryToolInstructionStage.AssembledFactRef("f1", 3));
        assertThat(refs.get(1)).isEqualTo(
                new MemoryToolInstructionStage.AssembledFactRef("f2", 7));
    }

    @Test
    void readAssembledFactRefs_legacyFormatSetsNegativeVersion() {
        Map<String, String> aux = new HashMap<>();
        aux.put("nyravio.memory_fact_ids", "f1,f2");
        ChatCompletionRequest request = new ChatCompletionRequest(
                "model", List.of(), true, null, null, List.of(), null, null, null,
                null, aux);

        var refs = MemoryToolInstructionStage.readAssembledFactRefs(request);

        assertThat(refs).hasSize(2);
        assertThat(refs.get(0).version()).isEqualTo(-1);
        assertThat(refs.get(1).version()).isEqualTo(-1);
    }

    @Test
    void beforeModelDispatch_versionMismatch_excludesChangedFact() {
        UserFact fact = stubFactWithVersion("f1", "User likes Java", 2);
        when(memoryService.verifyActiveByIds(eq(TENANT), eq("user-1"), org.mockito.ArgumentMatchers.isNull(), eq(List.of("f1"))))
                .thenReturn(List.of(fact));

        // Aux says version 1, but fact has version 2 → mismatch → exclude
        ChatCompletionRequest request = requestWithMemoryFactsAndVersions(
                List.of(fact), "f1:1");

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result).isNotSameAs(request);
        // Changed fact is excluded (not substituted) — model hasn't seen the new version
        assertThat(result.auxiliaryFields().get("nyravio.memory_fact_ids"))
                .isNull();
    }

    @Test
    void beforeModelDispatch_configDisabled_clearsAuxWhenMemoryMessageNotFound() {
        when(configResolver.resolve(TENANT)).thenReturn(disabledConfig());

        // Aux fields with memory data, but NO memory message in the messages list
        Map<String, String> aux = new HashMap<>();
        aux.put("nyravio.memory_facts_count", "1");
        aux.put("nyravio.memory_fact_ids", "f1:0");
        List<MessageEntry> messages = List.of(
                new MessageEntry(LlmRole.SYSTEM, "system prompt", null, null),
                new MessageEntry(LlmRole.USER, "Hello", null, null));
        ChatCompletionRequest request = new ChatCompletionRequest(
                "model", messages, true, null, null, List.of(), null, null, null,
                new RequestMetadata("user-1", null, "corr"), aux);

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.auxiliaryFields().containsKey("nyravio.memory_facts_count"))
                .isFalse();
        assertThat(result.auxiliaryFields().containsKey("nyravio.memory_fact_ids"))
                .isFalse();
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

    // ── Policy independence regression tests ───────────────────────

    @Test
    void recallOnToolsOff_forgottenFactRemovedFromPayload() {
        when(operationPolicy.checkAutoRecall(eq(TENANT), any()))
                .thenReturn(MemoryOperationPolicy.PolicyResult.OK);
        when(operationPolicy.checkAutoExtraction(eq(TENANT), any()))
                .thenReturn(new MemoryOperationPolicy.PolicyResult(
                        false, "extraction disabled"));

        UserFact factA = stubFact("fA", "User lives in Hanoi");
        when(memoryService.verifyActiveByIds(eq(TENANT), eq("user-1"), org.mockito.ArgumentMatchers.isNull(), eq(List.of("fA"))))
                .thenReturn(List.of());

        ChatCompletionRequest request = requestWithToolResultsMemoryAndTools(List.of(factA));
        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.tools().stream().map(ToolDefinition::name).toList())
                .doesNotContain("remember", "forget");

        int memIdx = MemoryToolInstructionStage.findMemoryFactsMessageIndex(result.messages());
        assertThat(memIdx).isEqualTo(-1);
    }

    @Test
    void recallOnToolsOff_activeFactRetainedToolsStripped() {
        when(operationPolicy.checkAutoRecall(eq(TENANT), any()))
                .thenReturn(MemoryOperationPolicy.PolicyResult.OK);
        when(operationPolicy.checkAutoExtraction(eq(TENANT), any()))
                .thenReturn(new MemoryOperationPolicy.PolicyResult(
                        false, "extraction disabled"));

        UserFact fact = stubFact("f1", "Likes Java");
        when(memoryService.verifyActiveByIds(any(), any(), any(), any()))
                .thenReturn(List.of(fact));

        ChatCompletionRequest request = requestWithToolResultsMemoryAndTools(List.of(fact));
        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.tools().stream().map(ToolDefinition::name).toList())
                .doesNotContain("remember", "forget");

        int memIdx = MemoryToolInstructionStage.findMemoryFactsMessageIndex(result.messages());
        assertThat(memIdx).isGreaterThanOrEqualTo(0);
        assertThat(result.messages().get(memIdx).content()).contains("Likes Java");
    }

    @Test
    void recallOnToolsOff_preservesRecallBlockStripsTools() {
        MemoryModuleConfig config = enabledConfig();
        when(configResolver.resolve(TENANT)).thenReturn(config);
        when(operationPolicy.checkAutoRecall(eq(TENANT), any()))
                .thenReturn(MemoryOperationPolicy.PolicyResult.OK);
        when(operationPolicy.checkAutoExtraction(eq(TENANT), any()))
                .thenReturn(new MemoryOperationPolicy.PolicyResult(
                        false, "extraction disabled"));

        UserFact fact = stubFact("f1", "Likes Java");
        when(memoryService.verifyActiveByIds(any(), any(), any(), any()))
                .thenReturn(List.of(fact));

        ChatCompletionRequest request = requestWithToolResultsMemoryAndTools(List.of(fact));
        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.tools().stream().map(ToolDefinition::name).toList())
                .doesNotContain("remember", "forget");
        assertThat(result.tools()).isNotEmpty();

        int memIdx = MemoryToolInstructionStage.findMemoryFactsMessageIndex(result.messages());
        assertThat(memIdx).isGreaterThanOrEqualTo(0);
    }

    @Test
    void recallOffToolsOn_removesRecallBlockKeepsTools() {
        MemoryModuleConfig config = enabledConfig();
        when(configResolver.resolve(TENANT)).thenReturn(config);
        when(operationPolicy.checkAutoRecall(eq(TENANT), any()))
                .thenReturn(new MemoryOperationPolicy.PolicyResult(
                        false, "auto-injection disabled"));
        when(operationPolicy.checkAutoExtraction(eq(TENANT), any()))
                .thenReturn(MemoryOperationPolicy.PolicyResult.OK);

        UserFact fact = stubFact("f1", "Likes Java");
        ChatCompletionRequest request = requestWithToolResultsMemoryAndTools(List.of(fact));
        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        int memIdx = MemoryToolInstructionStage.findMemoryFactsMessageIndex(result.messages());
        assertThat(memIdx).isEqualTo(-1);

        assertThat(result.tools().stream().map(ToolDefinition::name).toList())
                .contains("remember", "forget");
    }

    @Test
    void bothRecallAndToolsOff_removesEverything() {
        MemoryModuleConfig config = enabledConfig();
        when(configResolver.resolve(TENANT)).thenReturn(config);
        when(operationPolicy.checkAutoRecall(eq(TENANT), any()))
                .thenReturn(new MemoryOperationPolicy.PolicyResult(false, "disabled"));
        when(operationPolicy.checkAutoExtraction(eq(TENANT), any()))
                .thenReturn(new MemoryOperationPolicy.PolicyResult(false, "disabled"));

        UserFact fact = stubFact("f1", "Likes Java");
        ChatCompletionRequest request = requestWithToolResultsMemoryAndTools(List.of(fact));
        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        int memIdx = MemoryToolInstructionStage.findMemoryFactsMessageIndex(result.messages());
        assertThat(memIdx).isEqualTo(-1);

        assertThat(result.tools().stream().map(ToolDefinition::name).toList())
                .doesNotContain("remember", "forget");
    }

    // ── recordDispatchedUsage ────────────────────────────────────────────

    @Test
    void recordDispatchedUsage_delegatesToAccountingService() {
        Map<String, String> aux = new HashMap<>();
        aux.put("nyravio.memory_fact_ids", "f1:0,f2:1");
        ChatCompletionRequest request = new ChatCompletionRequest(
                "model", List.of(), true, null, null, List.of(),
                null, null, null, null, aux);

        stage.recordDispatchedUsage(request, "req-123");

        verify(usageAccountingService).recordUsage(eq("req-123"), any());
    }

    @Test
    void recordDispatchedUsage_noAuxFields_doesNothing() {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "model", List.of(), true, null, null, List.of(),
                null, null, null, null, null);

        stage.recordDispatchedUsage(request, "req-123");

        verify(usageAccountingService, org.mockito.Mockito.never())
                .recordUsage(any(), any());
    }

    @Test
    void recordDispatchedUsage_noFactIds_doesNothing() {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "model", List.of(), true, null, null, List.of(),
                null, null, null, null, Map.of());

        stage.recordDispatchedUsage(request, "req-123");

        verify(usageAccountingService, org.mockito.Mockito.never())
                .recordUsage(any(), any());
    }

    @Test
    void recordDispatchedUsage_nullRequestId_doesNothing() {
        Map<String, String> aux = new HashMap<>();
        aux.put("nyravio.memory_fact_ids", "f1:0");
        ChatCompletionRequest request = new ChatCompletionRequest(
                "model", List.of(), true, null, null, List.of(),
                null, null, null, null, aux);

        stage.recordDispatchedUsage(request, null);

        verify(usageAccountingService, org.mockito.Mockito.never())
                .recordUsage(any(), any());
    }

    private ChatCompletionRequest requestWithMemoryFacts(List<UserFact> facts) {
        List<MessageEntry> messages = new ArrayList<>();
        messages.add(new MessageEntry(LlmRole.SYSTEM, "system prompt", null, null));
        String body = DurableUserFactsProvider.formatFactBlock(facts, enabledConfig());
        messages.add(new MessageEntry(LlmRole.USER, body, null, null));
        messages.add(new MessageEntry(LlmRole.USER, "Hello", null, null));
        Map<String, String> aux = new HashMap<>();
        aux.put("nyravio.memory_facts_count", String.valueOf(facts.size()));
        aux.put("nyravio.memory_fact_ids", factIds(facts));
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
        aux.put("nyravio.memory_fact_ids", factIds(facts));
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
        Map<String, String> aux = new HashMap<>();
        aux.put("nyravio.memory_fact_ids", factIds(facts));
        return new ChatCompletionRequest(
                "model", messages, true, null, null, List.of(), null, null, null,
                null, aux);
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
        aux.put("nyravio.memory_fact_ids", factIds(facts));
        return new ChatCompletionRequest(
                "model", messages, true, null, null,
                List.of(
                        new ToolDefinition("remember", "Remember a fact", "{}"),
                        new ToolDefinition("forget", "Forget a fact", "{}"),
                        new ToolDefinition("other_tool", "Other", "{}")),
                null, null, null,
                new RequestMetadata("user-1", null, "corr"), aux);
    }

    private static String factIds(List<UserFact> facts) {
        return facts.stream()
                .map(f -> f.getId() + ":" + f.getVersion())
                .collect(Collectors.joining(","));
    }

    private static UserFact stubFact(String id, String content) {
        return stubFactWithVersion(id, content, 0);
    }

    private static UserFact stubFactWithVersion(String id, String content, long version) {
        UserFact fact = new UserFact("t1", "user-1", content, "general", null, null, null);
        try {
            var idField = UserFact.class.getDeclaredField("id");
            idField.setAccessible(true);
            idField.set(fact, id);
            var versionField = UserFact.class.getDeclaredField("version");
            versionField.setAccessible(true);
            versionField.set(fact, version);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return fact;
    }

    private ChatCompletionRequest requestWithMemoryFactsAndVersions(
            List<UserFact> facts, String auxFactIds) {
        List<MessageEntry> messages = new ArrayList<>();
        messages.add(new MessageEntry(LlmRole.SYSTEM, "system prompt", null, null));
        String body = DurableUserFactsProvider.formatFactBlock(facts, enabledConfig());
        messages.add(new MessageEntry(LlmRole.USER, body, null, null));
        messages.add(new MessageEntry(LlmRole.USER, "Hello", null, null));
        Map<String, String> aux = new HashMap<>();
        aux.put("nyravio.memory_facts_count", String.valueOf(facts.size()));
        aux.put("nyravio.memory_fact_ids", auxFactIds);
        return new ChatCompletionRequest(
                "model", messages, true, null, null, List.of(), null, null, null,
                new RequestMetadata("user-1", null, "corr"), aux);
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
                MemoryModuleConfig.ConfigState.ACTIVE, true, true, 500, 10, 0.2, 1.5, 0.92, 120, 300, 300, 500, true,
                INSTRUCTION, "opening", "");
    }

    private MemoryModuleConfig disabledConfig() {
        return new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.EXPLICITLY_DISABLED, true, true, 500, 10, 0.2, 1.5, 0.92, 120, 300, 300, 500, true,
                INSTRUCTION, "opening", "");
    }
}
