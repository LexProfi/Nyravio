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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.PromptPipeline;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.RequestMetadata;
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

/**
 * Verification tests for dispatch revalidation: DB failure at revalidation,
 * monotonic exclusion between tool continuations, and correct SSE recall count.
 */
class MemoryDispatchRevalidationVerificationTest {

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
    void dbFailureAtRevalidationPropagatesAsRequired() {
        when(factRepository.findAllById(any()))
                .thenThrow(new RuntimeException("DB connection lost"));

        ChatCompletionRequest request = requestWithMemoryFacts("f1:1");

        // REQUIRED stage — exception should propagate (fail-closed)
        // The PromptPipeline catches and rethrows as IllegalStateException
        PromptPipeline pipeline = new PromptPipeline(List.of(stage));
        assertThatThrownBy(() -> pipeline.validateFinalRequest(request, route))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MemoryFactRevalidationStage");
    }

    @Test
    void monotonicallyExcludedFactStaysExcludedEvenIfReactivated() {
        // First dispatch: f1 valid, f2 forgotten → excluded
        UserFact f1 = activeFact("f1", 1);
        setField(f1, "content", "Fact one");
        UserFact f2Forgotten = activeFact("f2", 1);
        f2Forgotten.setForgotten(true);
        when(factRepository.findAllById(any()))
                .thenReturn(List.of(f1, f2Forgotten));

        ChatCompletionRequest req1 = requestWithMemoryFacts("f1:1,f2:1");
        ChatCompletionRequest result1 = stage.beforeModelDispatch(req1, route);

        // f2 should be excluded
        assertThat(result1.auxiliaryFields().get(
                MemoryFactRevalidationStage.EXCLUDED_FACT_IDS_AUX_KEY))
                .contains("f2");

        // Second dispatch (tool continuation): f2 is now "reactivated" (un-forgotten)
        // but monotonic exclusion must keep it out
        UserFact f2Reactivated = activeFact("f2", 2);
        setField(f2Reactivated, "content", "Fact two reactivated");
        when(factRepository.findAllById(any()))
                .thenReturn(List.of(f1, f2Reactivated));

        // Build second request with the excluded set from first dispatch
        Map<String, String> aux2 = new HashMap<>(result1.auxiliaryFields());
        // Re-add f2 to expected facts (simulating context engine re-assembly not happening)
        aux2.put(MemoryFactRevalidationStage.FACT_IDS_AUX_KEY, "f1:1,f2:2");
        aux2.put("chat_id", "chat-1");

        String memContent = DurableUserFactsProvider.FACTS_BOUNDARY_PREFIX + "\n"
                + DurableUserFactsProvider.FACTS_BEGIN + "\nFacts:\n- Fact one\n- Fact two\n"
                + DurableUserFactsProvider.FACTS_END;
        ChatCompletionRequest req2 = new ChatCompletionRequest(
                "model",
                List.of(
                        new MessageEntry(LlmRole.SYSTEM, "system", null, null),
                        new MessageEntry(LlmRole.USER, memContent, null, null,
                                null, DurableUserFactsProvider.MEMORY_BLOCK_NAME),
                        new MessageEntry(LlmRole.USER, "continue", null, null)),
                true, null, null, null, null, null, null,
                new RequestMetadata("u1", null, "corr"),
                Map.copyOf(aux2));

        ChatCompletionRequest result2 = stage.beforeModelDispatch(req2, route);

        // f2 must still be excluded (monotonic) even though it's now active
        assertThat(result2.auxiliaryFields().get(
                MemoryFactRevalidationStage.EXCLUDED_FACT_IDS_AUX_KEY))
                .contains("f2");
        // Only f1 should be in the fact IDs
        assertThat(result2.auxiliaryFields().get(
                MemoryFactRevalidationStage.FACT_IDS_AUX_KEY))
                .contains("f1:")
                .doesNotContain("f2:");
    }

    @Test
    void sseRecallCountMatchesActualDispatchedFacts() {
        // Two facts: one valid, one forgotten → count should be 1
        UserFact valid = activeFact("f1", 1);
        setField(valid, "content", "Valid fact");
        UserFact forgotten = activeFact("f2", 1);
        forgotten.setForgotten(true);
        when(factRepository.findAllById(any()))
                .thenReturn(List.of(valid, forgotten));

        ChatCompletionRequest request = requestWithMemoryFacts("f1:1,f2:1");
        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        // SSE count should match the actual dispatched fact count
        assertThat(result.auxiliaryFields().get(
                MemoryFactRevalidationStage.MEMORY_COUNT_AUX_KEY))
                .isEqualTo("1");

        // And the fact IDs should only contain the valid fact
        String factIds = result.auxiliaryFields().get(
                MemoryFactRevalidationStage.FACT_IDS_AUX_KEY);
        assertThat(factIds).contains("f1:");
        assertThat(factIds).doesNotContain("f2:");
    }

    @Test
    void allFactsStrippedReportsZeroCount() {
        UserFact forgotten = activeFact("f1", 1);
        forgotten.setForgotten(true);
        when(factRepository.findAllById(any())).thenReturn(List.of(forgotten));

        ChatCompletionRequest request = requestWithMemoryFacts("f1:1");
        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        // No fact IDs, no count
        assertThat(result.auxiliaryFields()).doesNotContainKey(
                MemoryFactRevalidationStage.FACT_IDS_AUX_KEY);
        assertThat(result.auxiliaryFields()).doesNotContainKey(
                MemoryFactRevalidationStage.MEMORY_COUNT_AUX_KEY);
    }

    @Test
    void revalidationUsesRequestMetadataForProjectAuth() {
        // The requesting user "u2" owns the fact but has had project access revoked
        UserFact f1 = activeFact("f1", 1);
        setField(f1, "content", "Project fact");
        setField(f1, "projectId", "proj-1");
        setField(f1, "userId", "u2");
        when(factRepository.findAllById(any())).thenReturn(List.of(f1));
        // Deny project access for the requesting user
        when(projectAccessPolicy.canAccess(TENANT, "u2", "proj-1")).thenReturn(false);

        Map<String, String> aux = new HashMap<>();
        aux.put(MemoryFactRevalidationStage.FACT_IDS_AUX_KEY, "f1:1");
        aux.put("chat_id", "chat-1");

        String memContent = DurableUserFactsProvider.FACTS_BOUNDARY_PREFIX + "\n"
                + DurableUserFactsProvider.FACTS_BEGIN + "\nFacts:\n- Project fact\n"
                + DurableUserFactsProvider.FACTS_END;
        ChatCompletionRequest request = new ChatCompletionRequest(
                "model",
                List.of(
                        new MessageEntry(LlmRole.SYSTEM, "system", null, null),
                        new MessageEntry(LlmRole.USER, memContent, null, null,
                                null, DurableUserFactsProvider.MEMORY_BLOCK_NAME),
                        new MessageEntry(LlmRole.USER, "continue", null, null)),
                true, null, null, null, null, null, null,
                new RequestMetadata("u2", "proj-1", "corr"),
                Map.copyOf(aux));

        ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

        // Fact should be excluded because requesting user u2 has no project access
        assertThat(result.messages()).noneMatch(m ->
                m.content() != null
                        && m.content().startsWith(
                                DurableUserFactsProvider.FACTS_BOUNDARY_PREFIX));
    }

    // ── Helpers ─────────────────────────────────────────────────────────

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
                        new MessageEntry(LlmRole.USER, memoryContent, null, null,
                                null, DurableUserFactsProvider.MEMORY_BLOCK_NAME),
                        new MessageEntry(LlmRole.USER, "hello", null, null)),
                true, null, null, null, null, null, null,
                new RequestMetadata("u1", null, "corr"),
                Map.copyOf(aux));
    }

    private UserFact activeFact(String id, int version) {
        UserFact fact = new UserFact(TENANT, "u1", "content", "general", null, null, null);
        setField(fact, "id", id);
        setField(fact, "version", version);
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
                "instruction", "Known facts:", "");
    }
}
