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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.StageCategory;
import ai.evacortex.nyravio.memory.MemoryOperationPolicy;
import ai.evacortex.nyravio.memory.UserFact;
import ai.evacortex.nyravio.memory.UserFactRepository;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MemoryFactRevalidationStageTest {

    private static final String TENANT = "t1";

    private UserFactRepository factRepository;
    private MemoryOperationPolicy operationPolicy;
    private MemoryFactRevalidationStage stage;
    private ProviderRoute route;

    @BeforeEach
    void setUp() {
        factRepository = mock(UserFactRepository.class);
        operationPolicy = mock(MemoryOperationPolicy.class);
        when(operationPolicy.checkAutoRecall(anyString(), anyString()))
                .thenReturn(MemoryOperationPolicy.PolicyDecision.allow());
        stage = new MemoryFactRevalidationStage(factRepository, operationPolicy);
        route = new ProviderRoute(null, TENANT, null);
    }

    @Test
    void priorityIsAfterContextEngine() {
        assertThat(stage.priority()).isGreaterThan(ContextEnginePipelineStage.PRIORITY);
    }

    @Test
    void categoryIsOptional() {
        assertThat(stage.category()).isEqualTo(StageCategory.OPTIONAL);
    }

    @Test
    void passesThrough_whenNoAuxiliaryFields() {
        ChatCompletionRequest request = requestWithoutFacts();

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result).isSameAs(request);
    }

    @Test
    void passesThrough_whenNoFactIds() {
        ChatCompletionRequest request = requestWithAux(Map.of("chat_id", "c1"));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result).isSameAs(request);
    }

    @Test
    void passesThrough_whenAllFactsValid() {
        UserFact fact = activeFact("f1", 1);
        when(factRepository.findAllById(any())).thenReturn(List.of(fact));

        ChatCompletionRequest request = requestWithMemoryFacts("f1:1");

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result).isSameAs(request);
    }

    @Test
    void stripsMemoryMessage_whenFactForgotten() {
        UserFact fact = forgottenFact("f1", 1);
        when(factRepository.findAllById(any())).thenReturn(List.of(fact));

        ChatCompletionRequest request = requestWithMemoryFacts("f1:1");

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.messages()).noneMatch(m ->
                m.content() != null && m.content().contains(DurableUserFactsProvider.FACTS_BEGIN));
        assertThat(result.auxiliaryFields()).doesNotContainKey(
                MemoryFactRevalidationStage.FACT_IDS_AUX_KEY);
    }

    @Test
    void stripsMemoryMessage_whenFactVersionChanged() {
        UserFact fact = activeFact("f1", 2); // version changed from 1 to 2
        when(factRepository.findAllById(any())).thenReturn(List.of(fact));

        ChatCompletionRequest request = requestWithMemoryFacts("f1:1");

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.messages()).noneMatch(m ->
                m.content() != null && m.content().contains(DurableUserFactsProvider.FACTS_BEGIN));
    }

    @Test
    void stripsMemoryMessage_whenFactDeleted() {
        when(factRepository.findAllById(any())).thenReturn(List.of());

        ChatCompletionRequest request = requestWithMemoryFacts("f1:1");

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.messages()).noneMatch(m ->
                m.content() != null && m.content().contains(DurableUserFactsProvider.FACTS_BEGIN));
    }

    @Test
    void stripsMemoryMessage_whenPolicyDenied() {
        when(operationPolicy.checkAutoRecall(anyString(), anyString()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(false, "disabled"));

        ChatCompletionRequest request = requestWithMemoryFacts("f1:1");

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.messages()).noneMatch(m ->
                m.content() != null && m.content().contains(DurableUserFactsProvider.FACTS_BEGIN));
    }

    @Test
    void parseFactIdsHandlesMultipleEntries() {
        Map<String, Integer> parsed = MemoryFactRevalidationStage.parseFactIds("a:1,b:2,c:3");
        assertThat(parsed).hasSize(3);
        assertThat(parsed.get("a")).isEqualTo(1);
        assertThat(parsed.get("b")).isEqualTo(2);
        assertThat(parsed.get("c")).isEqualTo(3);
    }

    @Test
    void parseFactIdsHandlesEmptyInput() {
        assertThat(MemoryFactRevalidationStage.parseFactIds("")).isEmpty();
        assertThat(MemoryFactRevalidationStage.parseFactIds(null)).isEmpty();
    }

    // ── Helpers ─────────────────────────────────────────────────────────

    private ChatCompletionRequest requestWithoutFacts() {
        return new ChatCompletionRequest(
                "model", List.of(new MessageEntry(LlmRole.USER, "hello", null, null)),
                true, null, null, null, null, null, null, null, null);
    }

    private ChatCompletionRequest requestWithAux(Map<String, String> aux) {
        return new ChatCompletionRequest(
                "model", List.of(new MessageEntry(LlmRole.USER, "hello", null, null)),
                true, null, null, null, null, null, null, null, Map.copyOf(aux));
    }

    private ChatCompletionRequest requestWithMemoryFacts(String factIds) {
        String memoryContent = DurableUserFactsProvider.FACTS_BOUNDARY_PREFIX + "\n"
                + DurableUserFactsProvider.FACTS_BEGIN + "\nKnown facts:\n- Fact\n"
                + DurableUserFactsProvider.FACTS_END;
        Map<String, String> aux = new HashMap<>();
        aux.put(MemoryFactRevalidationStage.FACT_IDS_AUX_KEY, factIds);
        aux.put("chat_id", "chat-1");
        return new ChatCompletionRequest(
                "model",
                List.of(
                        new MessageEntry(LlmRole.SYSTEM, "system prompt", null, null),
                        new MessageEntry(LlmRole.USER, memoryContent, null, null),
                        new MessageEntry(LlmRole.USER, "hello", null, null)),
                true, null, null, null, null, null, null, null, Map.copyOf(aux));
    }

    private UserFact activeFact(String id, int version) {
        UserFact fact = new UserFact(TENANT, "u1", "content", "general", null, null, null);
        try {
            var idField = UserFact.class.getDeclaredField("id");
            idField.setAccessible(true);
            idField.set(fact, id);
            var vField = UserFact.class.getDeclaredField("version");
            vField.setAccessible(true);
            vField.set(fact, version);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return fact;
    }

    private UserFact forgottenFact(String id, int version) {
        UserFact fact = activeFact(id, version);
        fact.setForgotten(true);
        return fact;
    }
}
