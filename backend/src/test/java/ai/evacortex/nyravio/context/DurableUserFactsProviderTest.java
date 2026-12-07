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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.memory.MemoryConflictResolver;
import ai.evacortex.nyravio.memory.MemoryModuleConfig;
import ai.evacortex.nyravio.memory.MemoryModuleConfigResolver;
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
    private MemoryModuleConfigResolver configResolver;
    private MemoryConflictResolver conflictResolver;
    private MemoryOperationPolicy operationPolicy;
    private DurableUserFactsProvider provider;

    @BeforeEach
    void setUp() {
        memoryService = mock(PersonalMemoryService.class);
        configResolver = mock(MemoryModuleConfigResolver.class);
        conflictResolver = mock(MemoryConflictResolver.class);
        operationPolicy = mock(MemoryOperationPolicy.class);
        when(configResolver.resolve(any())).thenReturn(defaultConfig());
        when(conflictResolver.resolve(any())).thenAnswer(inv -> inv.getArgument(0));
        when(operationPolicy.checkAutoRecall(any(), any()))
                .thenReturn(MemoryOperationPolicy.PolicyResult.OK);
        provider = new DurableUserFactsProvider(
                memoryService, configResolver, conflictResolver, operationPolicy);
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
        when(operationPolicy.checkAutoRecall(eq(TENANT), any()))
                .thenReturn(new MemoryOperationPolicy.PolicyResult(false,
                        "Memory auto-injection is disabled"));

        ContentBlock block = provider.provide(globalContext(), 500);

        assertThat(block.included()).isFalse();
        assertThat(block.degradationReason()).isEqualTo("auto-injection disabled");
        verify(memoryService, never()).retrieveForContext(any(), any(), any(), any(), eq(DEFAULT_TOP_K), any());
    }

    @Test
    void provideReturnsEmptyWhenModuleDisabled() {
        when(operationPolicy.checkAutoRecall(eq(TENANT), any()))
                .thenReturn(new MemoryOperationPolicy.PolicyResult(false,
                        "Memory module is disabled"));

        ContentBlock block = provider.provide(globalContext(), 500);

        assertThat(block.included()).isFalse();
        assertThat(block.degradationReason()).isEqualTo("auto-injection disabled");
    }

    @Test
    void providePassesChatIdAsConversationIdToPolicyCheck() {
        when(memoryService.retrieveForContext(any(), any(), any(), any(), eq(DEFAULT_TOP_K), any()))
                .thenReturn(List.of());

        provider.provide(globalContext(), 500);

        verify(operationPolicy).checkAutoRecall(TENANT, "chat");
    }

    @Test
    void provideReturnsEmptyWithZeroBudgetBeforeRetrieval() {
        ContentBlock block = provider.provide(globalContext(), 0);

        assertThat(block.included()).isFalse();
        assertThat(block.degradationReason()).isEqualTo("no context budget");
        verify(memoryService, never()).retrieveForContext(any(), any(), any(), any(), eq(DEFAULT_TOP_K), any());
    }

    @Test
    void provideReturnsEmptyWhenNoFactsStored() {
        when(memoryService.retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(),
                eq(DEFAULT_TOP_K), any()))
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
                eq(DEFAULT_TOP_K), any()))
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
        assertThat(content).contains("- Likes Java");
        assertThat(content).contains("- Lives in Berlin");
    }

    @Test
    void provideReportsCorrectItemCount() {
        UserFact a = new UserFact(TENANT, USER, "fact a", "general", null, null, null);
        UserFact b = new UserFact(TENANT, USER, "fact b", "general", null, null, null);

        when(memoryService.retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(),
                eq(DEFAULT_TOP_K), any()))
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
                eq(DEFAULT_TOP_K), any()))
                .thenReturn(List.of(fact));

        ContentBlock block = provider.provide(globalContext(), 500);

        assertThat(block.tokenCount()).isGreaterThan(0);
    }

    @Test
    void provideReducesFactsWhenOverBudget() {
        String longContent = "x".repeat(100);
        UserFact a = new UserFact(TENANT, USER, longContent, "general", null, null, null);
        UserFact b = new UserFact(TENANT, USER, longContent, "general", null, null, null);
        UserFact c = new UserFact(TENANT, USER, longContent, "general", null, null, null);

        when(memoryService.retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(),
                eq(DEFAULT_TOP_K), any()))
                .thenReturn(List.of(a, b, c));

        ContentBlock block = provider.provide(globalContext(), 150);

        assertThat(block.included()).isTrue();
        assertThat(block.itemCount()).isLessThan(3);
    }

    @Test
    void provideSingleFactExcludedWhenOverBudget() {
        String longContent = "x".repeat(400);
        UserFact fact = new UserFact(
                TENANT, USER, longContent, "general", null, null, null);

        when(memoryService.retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(),
                eq(DEFAULT_TOP_K), any()))
                .thenReturn(List.of(fact));

        ContentBlock block = provider.provide(globalContext(), 1);

        assertThat(block.included()).isFalse();
        assertThat(block.degradationReason())
                .isEqualTo("user facts do not fit context budget");
    }

    @Test
    void providePassesNullQueryWhenNoCurrentQuery() {
        when(memoryService.retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(),
                eq(DEFAULT_TOP_K), any()))
                .thenReturn(List.of());

        provider.provide(globalContext(), 500);

        verify(memoryService).retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(),
                eq(DEFAULT_TOP_K), any());
    }

    @Test
    void providePassesCurrentQueryFromContext() {
        when(memoryService.retrieveForContext(
                eq(TENANT), eq(USER), isNull(), eq("hello world"),
                eq(DEFAULT_TOP_K), any()))
                .thenReturn(List.of());

        AssemblyContext ctx = new AssemblyContext(
                TENANT, USER, null, "corr", "model", 8192, 1024, "chat", "hello world");

        provider.provide(ctx, 500);

        verify(memoryService).retrieveForContext(
                eq(TENANT), eq(USER), isNull(), eq("hello world"),
                eq(DEFAULT_TOP_K), any());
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
                eq(DEFAULT_TOP_K), any()))
                .thenReturn(List.of());

        provider.provide(projectContext(), 500);

        verify(memoryService).retrieveForContext(
                eq(TENANT), eq(USER), eq(PROJECT), isNull(),
                eq(DEFAULT_TOP_K), any());
    }

    @Test
    void provideWithProjectContextForwardsProjectId() {
        UserFact globalFact = new UserFact(TENANT, USER, "global", "general", null, null, null);
        UserFact projectFact = new UserFact(TENANT, USER, "project", "general", null, PROJECT, null);

        when(memoryService.retrieveForContext(
                eq(TENANT), eq(USER), eq(PROJECT), isNull(),
                eq(DEFAULT_TOP_K), any()))
                .thenReturn(List.of(globalFact, projectFact));

        ContentBlock block = provider.provide(projectContext(), 500);

        assertThat(block.included()).isTrue();
        assertThat(block.itemCount()).isEqualTo(2);
        String content = block.messages().getFirst().content();
        assertThat(content).contains("- global");
        assertThat(content).contains("- project");
    }

    @Test
    void provideWithGlobalContextPassesNullProjectId() {
        when(memoryService.retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(),
                eq(DEFAULT_TOP_K), any()))
                .thenReturn(List.of());

        provider.provide(globalContext(), 500);

        verify(memoryService).retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(),
                eq(DEFAULT_TOP_K), any());
    }

    @Test
    void provideIncludesFactIdsWithVersionInMetadata() {
        UserFact fact = new UserFact(TENANT, USER, "fact A", "general", null, null, null);

        when(memoryService.retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(),
                eq(DEFAULT_TOP_K), any()))
                .thenReturn(List.of(fact));

        ContentBlock block = provider.provide(globalContext(), 500);

        assertThat(block.metadata()).containsKey("fact_ids");
        String factIds = block.metadata().get("fact_ids");
        assertThat(factIds).matches("[a-f0-9\\-]+:\\d+");
    }

    @Test
    void provideUsesConfigTopK() {
        int customTopK = 5;
        when(configResolver.resolve(TENANT)).thenReturn(new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.ACTIVE, true, true, 500, customTopK, 0.2, 1.5, 0.92, 120, 300, 300, 500, true,
                "instruction", DEFAULT_OPENING, ""));
        when(memoryService.retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(), eq(customTopK), any()))
                .thenReturn(List.of());

        provider.provide(globalContext(), 500);

        verify(memoryService).retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(), eq(customTopK), any());
    }

    @Test
    void provideUsesConfigOpeningAndTrailingLines() {
        when(configResolver.resolve(TENANT)).thenReturn(new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.ACTIVE, true, true, 500, DEFAULT_TOP_K, 0.2, 1.5, 0.92, 120, 300, 300, 500, true,
                "instruction", "Custom opening:", "End of facts."));

        UserFact fact = new UserFact(TENANT, USER, "fact A", "general", null, null, null);
        when(memoryService.retrieveForContext(
                eq(TENANT), eq(USER), isNull(), isNull(), eq(DEFAULT_TOP_K), any()))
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
                MemoryModuleConfig.ConfigState.ACTIVE, true, true, 500, DEFAULT_TOP_K, 0.2, 1.5, 0.92, 120, 300, 300, 500,
                true, "instruction", DEFAULT_OPENING, "");
    }

    private static MemoryModuleConfig configWith(MemoryModuleConfig.ConfigState configState, boolean autoInjection) {
        return new MemoryModuleConfig(
                configState, autoInjection, true, 500, DEFAULT_TOP_K, 0.2, 1.5, 0.92,
                120, 300, 300, 500, true, "instruction", DEFAULT_OPENING, "");
    }
}
