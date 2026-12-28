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
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.memory.MemoryConflictResolver;
import ai.evacortex.nyravio.memory.MemoryModuleConfig;
import ai.evacortex.nyravio.memory.MemoryOperationPolicy;
import ai.evacortex.nyravio.memory.PersonalMemoryService;
import ai.evacortex.nyravio.memory.UserFact;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DurableUserFactsProviderTest {

    private static final String TENANT = "t1";
    private static final String USER = "u1";
    private static final String PROJECT = "proj-1";
    private static final int DEFAULT_TOP_K = 10;
    private static final String DEFAULT_OPENING = "Known facts about the current user:";

    private PersonalMemoryService memoryService;
    private MemoryOperationPolicy operationPolicy;
    private MemoryConflictResolver conflictResolver;
    private DurableUserFactsProvider provider;

    @BeforeEach
    void setUp() {
        memoryService = mock(PersonalMemoryService.class);
        operationPolicy = mock(MemoryOperationPolicy.class);
        conflictResolver = new MemoryConflictResolver();
        when(operationPolicy.checkAutoRecall(anyString(), anyString()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(true, null));
        when(operationPolicy.resolveConfig()).thenReturn(defaultConfig());
        provider = new DurableUserFactsProvider(memoryService, operationPolicy, conflictResolver);
    }

    @Test
    void explicitPreferencesLeaveTheFullRetrievalDepthAvailable() {
        for (int count : new int[]{0, 1, DEFAULT_TOP_K, DEFAULT_TOP_K + 1}) {
            var pinned = java.util.stream.IntStream.range(0, count)
                    .mapToObj(i -> new UserFact(TENANT, USER, "Pinned " + i, "preference", null, null, null))
                    .toList();
            when(memoryService.persistentPreferences(eq(TENANT), eq(USER), isNull(), eq("chat"),
                    org.mockito.ArgumentMatchers.anyInt())).thenReturn(pinned);
            var ordinary = new UserFact(TENANT, USER, "Ordinary", "general", null, null, null);
            when(memoryService.retrieveForContext(eq(TENANT), eq(USER), isNull(), isNull(),
                    eq(DEFAULT_TOP_K), eq("chat"))).thenReturn(List.of(ordinary));
            var block = provider.provide(globalContext(), 2000);
            assertThat(block.messages().getFirst().content()).containsOnlyOnce("Ordinary");
            assertThat(block.metadata().get("facts_dispatched")).isEqualTo(String.valueOf(count + 1));
        }
    }

    @Test
    void targetClassIsDurableUserFacts() {
        assertThat(provider.targetClass())
                .isEqualTo(ContentClass.DURABLE_USER_FACTS);
    }

    @Test
    void provideReturnsEmptyWhenNoUserId() {
        AssemblyContext ctx = new AssemblyContext(
                TENANT, null, null, "corr", "model", 8192, 1024, "chat");

        ContentBlock block = provider.provide(ctx, 500);

        assertThat(block.included()).isFalse();
        assertThat(block.messages()).isEmpty();
        assertThat(block.degradationReason()).isEqualTo("no user context");
    }

    @Test
    void provideReturnsEmptyWhenAutoInjectionDisabled() {
        when(operationPolicy.checkAutoRecall(anyString(), anyString()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(false, "auto-injection disabled"));

        ContentBlock block = provider.provide(globalContext(), 500);

        assertThat(block.included()).isFalse();
        assertThat(block.degradationReason()).isEqualTo("auto-injection disabled");
        verify(memoryService, never()).retrieveForContext(any(), any(), any(), any(), eq(DEFAULT_TOP_K), any());
    }

    @Test
    void provideReturnsEmptyWhenModuleDisabled() {
        when(operationPolicy.checkAutoRecall(anyString(), anyString()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(false, "auto-injection disabled"));

        ContentBlock block = provider.provide(globalContext(), 500);

        assertThat(block.included()).isFalse();
        assertThat(block.degradationReason()).isEqualTo("auto-injection disabled");
    }

    @Test
    void provideReturnsEmptyWhenNoFactsStored() {
        when(memoryService.retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(),
                eq(DEFAULT_TOP_K), eq("chat")))
                .thenReturn(List.of());

        AssemblyContext ctx = globalContext();
        ContentBlock block = provider.provide(ctx, 500);

        assertThat(block.included()).isFalse();
        assertThat(block.messages()).isEmpty();
        assertThat(block.degradationReason()).isEqualTo("no facts stored");
    }

    @Test
    void provideFormatsFactsAsBulletedList() {
        UserFact a = new UserFact(TENANT, USER, "Likes Java", "preference", null, null, null);
        UserFact b = new UserFact(TENANT, USER, "Lives in Berlin", "location", null, null, null);

        when(memoryService.retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(),
                eq(DEFAULT_TOP_K), eq("chat")))
                .thenReturn(List.of(a, b));

        ContentBlock block = provider.provide(globalContext(), 500);

        assertThat(block.included()).isTrue();
        assertThat(block.messages()).hasSize(1);
        assertThat(block.messages().getFirst().role()).isEqualTo(LlmRole.USER);

        String content = block.messages().getFirst().content();
        assertThat(content).contains(DurableUserFactsProvider.FACTS_BOUNDARY_PREFIX);
        assertThat(content).contains(DurableUserFactsProvider.FACTS_BEGIN);
        assertThat(content).contains(DurableUserFactsProvider.FACTS_END);
        assertThat(content).contains(DEFAULT_OPENING);
        assertThat(content).contains("- [unknown, unconfirmed] Likes Java");
        assertThat(content).contains("- [unknown, unconfirmed] Lives in Berlin");
        ai.evacortex.nyravio.llm.EvidenceSerialization.assertUserData(block.messages(), "Lives in Berlin");
    }

    @Test
    void provideAssignsStructuralNameToMemoryMessage() {
        UserFact a = new UserFact(TENANT, USER, "Likes Java", "preference", null, null, null);

        when(memoryService.retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(),
                eq(DEFAULT_TOP_K), eq("chat")))
                .thenReturn(List.of(a));

        ContentBlock block = provider.provide(globalContext(), 500);

        assertThat(block.included()).isTrue();
        assertThat(block.messages().getFirst().name())
                .isEqualTo(DurableUserFactsProvider.MEMORY_BLOCK_NAME);
    }

    @Test
    void provideReportsCorrectItemCount() {
        UserFact a = new UserFact(TENANT, USER, "fact a", "general", null, null, null);
        UserFact b = new UserFact(TENANT, USER, "fact b", "general", null, null, null);

        when(memoryService.retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(),
                eq(DEFAULT_TOP_K), eq("chat")))
                .thenReturn(List.of(a, b));

        ContentBlock block = provider.provide(globalContext(), 500);

        assertThat(block.itemCount()).isEqualTo(2);
        assertThat(block.confidence()).isEqualTo(1.0);
    }

    @Test
    void provideEstimatesTokens() {
        UserFact fact = new UserFact(
                TENANT, USER, "fact", "general", null, null, null);

        when(memoryService.retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(),
                eq(DEFAULT_TOP_K), eq("chat")))
                .thenReturn(List.of(fact));

        ContentBlock block = provider.provide(globalContext(), 500);

        assertThat(block.tokenCount()).isGreaterThan(0);
    }

    @Test
    void provideSkipsFactsThatExceedBudget() {
        String longContent = "x".repeat(400);
        UserFact a = new UserFact(TENANT, USER, longContent, "general", null, null, null);
        UserFact b = new UserFact(TENANT, USER, longContent, "general", null, null, null);
        UserFact c = new UserFact(TENANT, USER, longContent, "general", null, null, null);

        when(memoryService.retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(),
                eq(DEFAULT_TOP_K), eq("chat")))
                .thenReturn(List.of(a, b, c));

        // Budget too small for any facts (whole-fact selection never truncates)
        ContentBlock block = provider.provide(globalContext(), 50);

        assertThat(block.included()).isFalse();
        assertThat(block.degradationReason())
                .isEqualTo("user facts do not fit context budget");
    }

    @Test
    void provideSelectsWholeFactsThatFitBudget() {
        UserFact a = new UserFact(TENANT, USER, "short A", "general", null, null, null);
        UserFact b = new UserFact(TENANT, USER, "short B", "general", null, null, null);
        String longContent = "x".repeat(400);
        UserFact c = new UserFact(TENANT, USER, longContent, "general", null, null, null);

        when(memoryService.retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(),
                eq(DEFAULT_TOP_K), eq("chat")))
                .thenReturn(List.of(a, b, c));

        // Large enough for the two short facts but not the long one
        ContentBlock block = provider.provide(globalContext(), 500);

        assertThat(block.included()).isTrue();
        assertThat(block.itemCount()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void providePassesNullQueryWhenNoCurrentQuery() {
        when(memoryService.retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(),
                eq(DEFAULT_TOP_K), eq("chat")))
                .thenReturn(List.of());

        provider.provide(globalContext(), 500);

        verify(memoryService).retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(),
                eq(DEFAULT_TOP_K), eq("chat"));
    }

    @Test
    void providePassesCurrentQueryFromContext() {
        when(memoryService.retrieveForContext(
                eq(TENANT), eq(USER), isNull(), eq("hello world"),
                eq(DEFAULT_TOP_K), eq("chat")))
                .thenReturn(List.of());

        AssemblyContext ctx = new AssemblyContext(
                TENANT, USER, null, "corr", "model", 8192, 1024, "chat", "hello world");

        provider.provide(ctx, 500);

        verify(memoryService).retrieveForContext(
                eq(TENANT), eq(USER), isNull(), eq("hello world"),
                eq(DEFAULT_TOP_K), eq("chat"));
    }

    @Test
    void provideContentClassMatchesDurableUserFactsProperties() {
        ContentClass cls = provider.targetClass();
        assertThat(cls.droppable()).isTrue();
        assertThat(cls.defaultBudgetTokens()).isEqualTo(500);
    }

    @Test
    void providePassesProjectIdFromContext() {
        when(memoryService.retrieveForContext(
                eq(TENANT), eq(USER), eq(PROJECT), isNull(),
                eq(DEFAULT_TOP_K), eq("chat")))
                .thenReturn(List.of());

        provider.provide(projectContext(), 500);

        verify(memoryService).retrieveForContext(
                eq(TENANT), eq(USER), eq(PROJECT), isNull(),
                eq(DEFAULT_TOP_K), eq("chat"));
    }

    @Test
    void provideWithProjectContextForwardsProjectId() {
        UserFact globalFact = new UserFact(TENANT, USER, "global", "general", null, null, null);
        UserFact projectFact = new UserFact(TENANT, USER, "project", "general", null, PROJECT, null);

        when(memoryService.retrieveForContext(
                eq(TENANT), eq(USER), eq(PROJECT), isNull(),
                eq(DEFAULT_TOP_K), eq("chat")))
                .thenReturn(List.of(globalFact, projectFact));

        ContentBlock block = provider.provide(projectContext(), 500);

        assertThat(block.included()).isTrue();
        assertThat(block.itemCount()).isEqualTo(2);
        String content = block.messages().getFirst().content();
        assertThat(content).contains("- [unknown, unconfirmed] global");
        assertThat(content).contains("- [unknown, unconfirmed] project");
    }

    @Test
    void provideWithGlobalContextPassesNullProjectId() {
        when(memoryService.retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(),
                eq(DEFAULT_TOP_K), eq("chat")))
                .thenReturn(List.of());

        provider.provide(globalContext(), 500);

        verify(memoryService).retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(),
                eq(DEFAULT_TOP_K), eq("chat"));
    }

    @Test
    void provideUsesConfigTopK() {
        int customTopK = 5;
        when(operationPolicy.checkAutoRecall(anyString(), anyString()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(true, null));
        when(operationPolicy.resolveConfig()).thenReturn(new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.ACTIVE,
                true, true, 500, customTopK, 0.0, true,
                "instruction", DEFAULT_OPENING, ""));
        when(memoryService.retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(), eq(customTopK), eq("chat")))
                .thenReturn(List.of());

        provider.provide(globalContext(), 500);

        verify(memoryService).retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(), eq(customTopK), eq("chat"));
    }

    @Test
    void provideUsesConfigOpeningAndTrailingLines() {
        when(operationPolicy.checkAutoRecall(anyString(), anyString()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(true, null));
        when(operationPolicy.resolveConfig()).thenReturn(new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.ACTIVE,
                true, true, 500, DEFAULT_TOP_K, 0.0, true,
                "instruction", "Custom opening:", "End of facts."));

        UserFact fact = new UserFact(TENANT, USER, "fact A", "general", null, null, null);
        when(memoryService.retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(), eq(DEFAULT_TOP_K), eq("chat")))
                .thenReturn(List.of(fact));

        ContentBlock block = provider.provide(globalContext(), 500);

        String content = block.messages().getFirst().content();
        assertThat(content).contains("Custom opening:");
        assertThat(content).contains("End of facts.");
        assertThat(content).endsWith(DurableUserFactsProvider.FACTS_END);
    }

    private AssemblyContext globalContext() {
        return new AssemblyContext(
                TENANT, USER, null, "corr", "model", 8192, 1024, "chat");
    }

    private AssemblyContext projectContext() {
        return new AssemblyContext(
                TENANT, USER, PROJECT, "corr", "model", 8192, 1024, "chat");
    }

    private static MemoryModuleConfig defaultConfig() {
        return new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.ACTIVE,
                true, true, 500, DEFAULT_TOP_K, 0.0, true,
                "instruction", DEFAULT_OPENING, "");
    }

    @Test
    void incrementalSelectionMatchesExactWholeBlockEstimates() {
        var config = defaultConfig();
        var facts = List.of("測試".repeat(120), "а".repeat(205), "a", "x();".repeat(90), "小")
                .stream().map(text -> new UserFact(TENANT, USER, text, "general", null, null, null)).toList();
        for (int budget = 1; budget <= 1024; budget++) {
            var expected = new java.util.ArrayList<UserFact>();
            for (var fact : facts) {
                expected.add(fact);
                if (TokenEstimator.estimate(DurableUserFactsProvider.formatFactBlock(expected, config)) > budget) {
                    expected.removeLast();
                }
            }
            assertThat(DurableUserFactsProvider.selectWholeFactBudget(facts, config, budget)).isEqualTo(expected);
        }
    }
}
