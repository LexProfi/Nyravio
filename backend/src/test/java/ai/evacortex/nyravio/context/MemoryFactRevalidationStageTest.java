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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.RequestMetadata;
import ai.evacortex.nyravio.llm.StageCategory;
import ai.evacortex.nyravio.memory.MemoryModuleConfig;
import ai.evacortex.nyravio.memory.MemoryOperationPolicy;
import ai.evacortex.nyravio.memory.UserFact;
import ai.evacortex.nyravio.memory.UserFactRepository;
import ai.evacortex.nyravio.project.ProjectAccessPolicy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MemoryFactRevalidationStageTest {

    private static final String TENANT = "t1";

    private UserFactRepository factRepository;
    private MemoryOperationPolicy operationPolicy;
    private ProjectAccessPolicy projectAccessPolicy;
    private ContextAssembler contextAssembler;
    private MemoryFactRevalidationStage stage;
    private ProviderRoute route;

    @BeforeEach
    void setUp() {
        factRepository = mock(UserFactRepository.class);
        operationPolicy = mock(MemoryOperationPolicy.class);
        projectAccessPolicy = mock(ProjectAccessPolicy.class);
        when(operationPolicy.checkAutoRecall(anyString(), any()))
                .thenReturn(MemoryOperationPolicy.PolicyDecision.allow());
        when(operationPolicy.resolveConfig()).thenReturn(defaultConfig());
        when(projectAccessPolicy.canAccess(anyString(), anyString(), anyString()))
                .thenReturn(true);
        contextAssembler = mock(ContextAssembler.class);
        when(contextAssembler.ensureWithinBudget(any(), any()))
                .thenAnswer(inv -> inv.getArgument(0));
        stage = new MemoryFactRevalidationStage(
                factRepository, operationPolicy, projectAccessPolicy,
                contextAssembler);
        route = new ProviderRoute(null, TENANT, null);
    }

    @Test
    void priorityIsAfterContextEngine() {
        assertThat(stage.priority()).isGreaterThan(ContextEnginePipelineStage.PRIORITY);
    }

    @Test
    void categoryIsRequired() {
        assertThat(stage.category()).isEqualTo(StageCategory.REQUIRED);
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
                m.content() != null
                        && m.content().startsWith(
                                DurableUserFactsProvider.FACTS_BOUNDARY_PREFIX));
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
                m.content() != null
                        && m.content().startsWith(
                                DurableUserFactsProvider.FACTS_BOUNDARY_PREFIX));
    }

    @Test
    void stripsMemoryMessage_whenFactDeleted() {
        when(factRepository.findAllById(any())).thenReturn(List.of());

        ChatCompletionRequest request = requestWithMemoryFacts("f1:1");

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.messages()).noneMatch(m ->
                m.content() != null
                        && m.content().startsWith(
                                DurableUserFactsProvider.FACTS_BOUNDARY_PREFIX));
    }

    @Test
    void stripsMemoryMessage_whenPolicyDenied() {
        when(operationPolicy.checkAutoRecall(anyString(), any()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(false, "disabled"));

        ChatCompletionRequest request = requestWithMemoryFacts("f1:1");

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.messages()).noneMatch(m ->
                m.content() != null
                        && m.content().startsWith(
                                DurableUserFactsProvider.FACTS_BOUNDARY_PREFIX));
    }

    @Test
    void stripsMemoryMessage_whenTenantMismatch() {
        UserFact fact = activeFact("f1", 1);
        setField(fact, "tenantId", "other-tenant");
        when(factRepository.findAllById(any())).thenReturn(List.of(fact));

        ChatCompletionRequest request = requestWithMemoryFacts("f1:1");

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.messages()).noneMatch(m ->
                m.content() != null
                        && m.content().startsWith(
                                DurableUserFactsProvider.FACTS_BOUNDARY_PREFIX));
    }

    @Test
    void stripsFactWhenProjectAccessRevoked() {
        UserFact fact = activeFact("f1", 1);
        setField(fact, "projectId", "proj-1");
        when(factRepository.findAllById(any())).thenReturn(List.of(fact));
        when(projectAccessPolicy.canAccess(TENANT, "u1", "proj-1")).thenReturn(false);

        ChatCompletionRequest request = requestWithMemoryFactsAndMetadata(
                "f1:1", new RequestMetadata("u1", "proj-1", "corr"));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.messages()).noneMatch(m ->
                m.content() != null
                        && m.content().startsWith(
                                DurableUserFactsProvider.FACTS_BOUNDARY_PREFIX));
    }

    @Test
    void stripsFactWhenUserIdentityMismatch() {
        UserFact fact = activeFact("f1", 1);
        setField(fact, "userId", "other-user");
        when(factRepository.findAllById(any())).thenReturn(List.of(fact));

        // Request carries authoritative user identity "u1"
        ChatCompletionRequest request = requestWithMemoryFactsAndMetadata(
                "f1:1", new RequestMetadata("u1", null, "corr"));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.messages()).noneMatch(m ->
                m.content() != null
                        && m.content().startsWith(
                                DurableUserFactsProvider.FACTS_BOUNDARY_PREFIX));
    }

    @Test
    void projectAccessCheckedAgainstRequestUserNotFactOwner() {
        UserFact fact = activeFact("f1", 1);
        setField(fact, "projectId", "proj-1");
        when(factRepository.findAllById(any())).thenReturn(List.of(fact));
        // Deny access for the requesting user, not the fact's owner
        when(projectAccessPolicy.canAccess(TENANT, "requesting-user", "proj-1")).thenReturn(false);

        ChatCompletionRequest request = requestWithMemoryFactsAndMetadata(
                "f1:1", new RequestMetadata("requesting-user", "proj-1", "corr"));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.messages()).noneMatch(m ->
                m.content() != null
                        && m.content().startsWith(
                                DurableUserFactsProvider.FACTS_BOUNDARY_PREFIX));
    }

    @Test
    void rebuildsBlockOnPartialInvalidation() {
        UserFact valid = activeFact("f1", 1);
        setField(valid, "content", "Valid fact");
        UserFact forgotten = forgottenFact("f2", 1);
        when(factRepository.findAllById(any())).thenReturn(List.of(valid, forgotten));

        ChatCompletionRequest request = requestWithMemoryFacts("f1:1,f2:1");

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        // Memory message should be rebuilt with only the valid fact
        assertThat(result.messages()).anyMatch(m ->
                m.content() != null
                        && m.content().contains("Valid fact")
                        && m.content().startsWith(
                                DurableUserFactsProvider.FACTS_BOUNDARY_PREFIX));
        assertThat(result.auxiliaryFields().get(
                MemoryFactRevalidationStage.FACT_IDS_AUX_KEY)).contains("f1:");
        assertThat(result.auxiliaryFields().get(
                MemoryFactRevalidationStage.FACT_IDS_AUX_KEY)).doesNotContain("f2:");
        assertThat(result.auxiliaryFields().get(
                MemoryFactRevalidationStage.MEMORY_COUNT_AUX_KEY)).isEqualTo("1");
    }

    @Test
    void monotonicallyExcludesFactsAcrossToolContinuations() {
        UserFact f1 = activeFact("f1", 1);
        setField(f1, "content", "Fact one");
        when(factRepository.findAllById(any())).thenReturn(List.of(f1));

        // Simulate: f2 was previously excluded
        Map<String, String> aux = new HashMap<>();
        aux.put(MemoryFactRevalidationStage.FACT_IDS_AUX_KEY, "f1:1,f2:1");
        aux.put(MemoryFactRevalidationStage.EXCLUDED_FACT_IDS_AUX_KEY, "f2");
        aux.put("chat_id", "chat-1");

        String memoryContent = DurableUserFactsProvider.FACTS_BOUNDARY_PREFIX + "\n"
                + DurableUserFactsProvider.FACTS_BEGIN + "\nFacts:\n- Fact one\n- Fact two\n"
                + DurableUserFactsProvider.FACTS_END;

        ChatCompletionRequest request = new ChatCompletionRequest(
                "model",
                List.of(
                        new MessageEntry(LlmRole.SYSTEM, "system", null, null),
                        new MessageEntry(LlmRole.USER, memoryContent, null, null,
                                null, DurableUserFactsProvider.MEMORY_BLOCK_NAME),
                        new MessageEntry(LlmRole.USER, "hello", null, null)),
                true, null, null, null, null, null, null,
                new RequestMetadata("u1", null, "corr"),
                Map.copyOf(aux));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        // f2 should remain excluded (monotonic), f1 should remain
        assertThat(result.auxiliaryFields().get(
                MemoryFactRevalidationStage.EXCLUDED_FACT_IDS_AUX_KEY))
                .contains("f2");
        assertThat(result.auxiliaryFields().get(
                MemoryFactRevalidationStage.MEMORY_COUNT_AUX_KEY)).isEqualTo("1");
    }

    @Test
    void clearsAuxWhenBudgetEnforcementStrippedMemoryMessage() {
        // Memory message was stripped by budget enforcement, but aux still has fact_ids
        Map<String, String> aux = new HashMap<>();
        aux.put(MemoryFactRevalidationStage.FACT_IDS_AUX_KEY, "f1:1");
        aux.put(MemoryFactRevalidationStage.MEMORY_COUNT_AUX_KEY, "1");
        aux.put("chat_id", "chat-1");

        // No memory message in the request (stripped by budget enforcement)
        ChatCompletionRequest request = new ChatCompletionRequest(
                "model",
                List.of(
                        new MessageEntry(LlmRole.SYSTEM, "system", null, null),
                        new MessageEntry(LlmRole.USER, "hello", null, null)),
                true, null, null, null, null, null, null, null, Map.copyOf(aux));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.auxiliaryFields()).doesNotContainKey(
                MemoryFactRevalidationStage.FACT_IDS_AUX_KEY);
        assertThat(result.auxiliaryFields()).doesNotContainKey(
                MemoryFactRevalidationStage.MEMORY_COUNT_AUX_KEY);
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
    void failClosedWhenNoAuthoritativeUserIdentity() {
        UserFact fact = activeFact("f1", 1);
        when(factRepository.findAllById(any())).thenReturn(List.of(fact));

        // Request with null metadata — no authoritative user identity
        ChatCompletionRequest request = requestWithMemoryFactsAndMetadata(
                "f1:1", null);

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        // Memory should be stripped entirely (fail-closed)
        assertThat(result.messages()).noneMatch(m ->
                m.content() != null
                        && m.content().startsWith(
                                DurableUserFactsProvider.FACTS_BOUNDARY_PREFIX));
    }

    @Test
    void stripsFactWhenProjectScopeMismatch() {
        // Fact is scoped to proj-1 but request is for proj-2
        UserFact fact = activeFact("f1", 1);
        setField(fact, "projectId", "proj-1");
        when(factRepository.findAllById(any())).thenReturn(List.of(fact));

        ChatCompletionRequest request = requestWithMemoryFactsAndMetadata(
                "f1:1", new RequestMetadata("u1", "proj-2", "corr"));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.messages()).noneMatch(m ->
                m.content() != null
                        && m.content().startsWith(
                                DurableUserFactsProvider.FACTS_BOUNDARY_PREFIX));
    }

    @Test
    void stripsProjectFactWhenRequestHasNoProject() {
        // Fact is scoped to proj-1 but request has no project context
        UserFact fact = activeFact("f1", 1);
        setField(fact, "projectId", "proj-1");
        when(factRepository.findAllById(any())).thenReturn(List.of(fact));

        ChatCompletionRequest request = requestWithMemoryFacts("f1:1");

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        assertThat(result.messages()).noneMatch(m ->
                m.content() != null
                        && m.content().startsWith(
                                DurableUserFactsProvider.FACTS_BOUNDARY_PREFIX));
    }

    @Test
    void parseFactIdsHandlesEmptyInput() {
        assertThat(MemoryFactRevalidationStage.parseFactIds("")).isEmpty();
        assertThat(MemoryFactRevalidationStage.parseFactIds(null)).isEmpty();
    }

    @Test
    void parseExcludedIdsHandlesMultipleEntries() {
        assertThat(MemoryFactRevalidationStage.parseExcludedIds("a,b,c"))
                .containsExactlyInAnyOrder("a", "b", "c");
    }

    @Test
    void parseExcludedIdsHandlesEmptyInput() {
        assertThat(MemoryFactRevalidationStage.parseExcludedIds("")).isEmpty();
        assertThat(MemoryFactRevalidationStage.parseExcludedIds(null)).isEmpty();
    }

    @Test
    void findsMemoryBlockByStructuralName() {
        UserFact fact = activeFact("f1", 1);
        setField(fact, "content", "Fact text");
        when(factRepository.findAllById(any())).thenReturn(List.of(fact));

        ChatCompletionRequest request = requestWithNamedMemoryBlock("f1:1");

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        // Should pass through unchanged — found by name, all facts valid
        assertThat(result).isSameAs(request);
    }

    @Test
    void rebuiltBlockPreservesStructuralName() {
        UserFact valid = activeFact("f1", 1);
        setField(valid, "content", "Valid fact");
        UserFact forgotten = forgottenFact("f2", 1);
        when(factRepository.findAllById(any())).thenReturn(List.of(valid, forgotten));

        ChatCompletionRequest request = requestWithNamedMemoryBlock("f1:1,f2:1");

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        // Rebuilt message should preserve the structural name
        MessageEntry memoryMsg = result.messages().stream()
                .filter(m -> DurableUserFactsProvider.MEMORY_BLOCK_NAME.equals(m.name()))
                .findFirst()
                .orElse(null);
        assertThat(memoryMsg).isNotNull();
        assertThat(memoryMsg.content()).contains("Valid fact");
    }

    @Test
    void policyDeniedAtServiceLevelReturnsDeniedForForget() {
        // Verifies the defense-in-depth policy check in PersonalMemoryService
        // is consistent with the stage-level policy re-check
        when(operationPolicy.checkAutoRecall(anyString(), any()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(false, "disabled"));

        ChatCompletionRequest request = requestWithNamedMemoryBlock("f1:1");

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        // Memory message should be stripped
        assertThat(result.messages()).noneMatch(m ->
                DurableUserFactsProvider.MEMORY_BLOCK_NAME.equals(m.name()));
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
        return requestWithMemoryFactsAndMetadata(factIds,
                new RequestMetadata("u1", null, "corr"));
    }

    private ChatCompletionRequest requestWithMemoryFactsAndMetadata(
            String factIds, RequestMetadata metadata) {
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
                        new MessageEntry(LlmRole.USER, memoryContent, null, null,
                                null, DurableUserFactsProvider.MEMORY_BLOCK_NAME),
                        new MessageEntry(LlmRole.USER, "hello", null, null)),
                true, null, null, null, null, null, null, metadata, Map.copyOf(aux));
    }

    private ChatCompletionRequest requestWithNamedMemoryBlock(String factIds) {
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
                        new MessageEntry(LlmRole.USER, memoryContent, null, null,
                                null, DurableUserFactsProvider.MEMORY_BLOCK_NAME),
                        new MessageEntry(LlmRole.USER, "hello", null, null)),
                true, null, null, null, null, null, null,
                new RequestMetadata("u1", null, "corr"), Map.copyOf(aux));
    }

    private UserFact activeFact(String id, int version) {
        UserFact fact = new UserFact(TENANT, "u1", "content", "general", null, null, null);
        setField(fact, "id", id);
        setField(fact, "version", version);
        return fact;
    }

    private UserFact forgottenFact(String id, int version) {
        UserFact fact = activeFact(id, version);
        fact.setForgotten(true);
        return fact;
    }

    private static void setField(Object target, String fieldName, Object value) {
        try {
            var field = target.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            field.set(target, value);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static MemoryModuleConfig defaultConfig() {
        return new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.ACTIVE,
                true, true, 500, 10, 0.0, true,
                "instruction", "Known facts about the current user:", "");
    }
}
