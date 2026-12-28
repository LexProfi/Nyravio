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

import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.RequestMetadata;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ContextEnginePipelineStageTest {
    @org.junit.jupiter.api.BeforeEach
    void bindRequestTenant() {
        ai.evacortex.nyravio.tenant.TenantContext.set("test-tenant");
    }

    @org.junit.jupiter.api.AfterEach
    void clearRequestTenant() {
        ai.evacortex.nyravio.tenant.TenantContext.clear();
    }


    private static final ProviderRoute ROUTE =
            new ProviderRoute(null, "test-tenant", "test-corr");

    private static ContextEngineProperties disabledProps() {
        return new ContextEngineProperties(
                false, 128_000, 4096, 20, 5,
                0.70, 0.85, 0.95,
                0.3, 0.3, 0.2, 2000, true, 2000,
                200, 3600);
    }

    private static ContextEngineProperties enabledProps() {
        return new ContextEngineProperties(
                true, 128_000, 4096, 20, 5,
                0.70, 0.85, 0.95,
                0.3, 0.3, 0.2, 2000, true, 2000,
                200, 3600);
    }

    private static ContextEngineProperties enabledProps(
            int totalBudget) {
        return new ContextEngineProperties(
                true, totalBudget, 4096, 20, 5,
                0.70, 0.85, 0.95,
                0.3, 0.3, 0.2, 2000, true, 2000,
                200, 3600);
    }

    private static ContextEnginePipelineStage stage(
            ContextEngineProperties props) {
        var planner = new BudgetPlanner(props);
        var buffer = new TelemetryRingBuffer(200, 3_600_000L);
        var assembler = new ContextAssembler(
                props, planner, buffer, List.of(), null);
        return new ContextEnginePipelineStage(props, assembler);
    }

    private static ChatCompletionRequest simpleRequest() {
        return new ChatCompletionRequest(
                "test-model",
                List.of(
                        new MessageEntry(LlmRole.SYSTEM,
                                "System", null, null),
                        new MessageEntry(LlmRole.USER,
                                "Hello", null, null)),
                false, null, null,
                List.of(), null, null, null,
                new RequestMetadata("u", "p", "c"),
                Map.of());
    }

    @Test
    void priorityIsAfterContextSources() {
        var stg = stage(disabledProps());
        assertThat(stg.priority())
                .isEqualTo(ContextEnginePipelineStage.PRIORITY);
        assertThat(stg.priority()).isEqualTo(90);
    }

    @Test
    void disabledStillAppliesTheOutputLimitWithoutChangingOtherFields() {
        var stg = stage(disabledProps());
        ChatCompletionRequest request = simpleRequest();

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.maxOutputTokens()).isEqualTo(4096);
        assertThat(result).usingRecursiveComparison().ignoringFields("maxOutputTokens").isEqualTo(request);
        assertThat(stg.preDispatch(result, ROUTE)).isSameAs(result);
    }

    @Test
    void enabledTransformsRequest() {
        var stg = stage(enabledProps());
        ChatCompletionRequest request = simpleRequest();

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result).isNotSameAs(request);
        assertThat(result.messages()).isNotEmpty();
    }

    @Test
    void enabledPreservesMessageContent() {
        var stg = stage(enabledProps());
        ChatCompletionRequest request = simpleRequest();

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.messages())
                .extracting(MessageEntry::content)
                .contains("System", "Hello");
    }

    @Test
    void enabledPreservesNonMessageFields() {
        var stg = stage(enabledProps());
        ChatCompletionRequest request = simpleRequest();

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.modelIdentifier())
                .isEqualTo("test-model");
        assertThat(result.streaming()).isFalse();
        assertThat(result.tools()).isEmpty();
    }

    @Test
    void disabledDoesNotEmitTelemetry() {
        var props = disabledProps();
        var buffer = new TelemetryRingBuffer(200, 3_600_000L);
        var assembler = new ContextAssembler(
                props, new BudgetPlanner(props), buffer,
                List.of(), null);
        var stg = new ContextEnginePipelineStage(props, assembler);

        stg.preDispatch(simpleRequest(), ROUTE);

        assertThat(buffer.recent(10)).isEmpty();
    }

    @Test
    void disabledEngineStillAdmitsBoundedAutomaticRetrieval() {
        var props = disabledProps();
        var excerpt = new MessageEntry(LlmRole.USER, "Retrieved document text", null, null);
        ContentProvider retrieval = new ContentProvider() {
            @Override
            public ContentClass targetClass() {
                return ContentClass.RETRIEVED_KNOWLEDGE;
            }

            @Override
            public boolean isApplicable(AssemblyContext context) {
                return "Hello".equals(context.currentQuery());
            }

            @Override
            public ContentBlock provide(AssemblyContext context, int budgetTokens) {
                assertThat(budgetTokens).isEqualTo(ContentClass.RETRIEVED_KNOWLEDGE.defaultBudgetTokens());
                return new ContentBlock(ContentClass.RETRIEVED_KNOWLEDGE, List.of(excerpt),
                        TokenEstimator.estimateMessage(excerpt), 1, 1, null, true);
            }
        };
        var assembler = new ContextAssembler(props, new BudgetPlanner(props),
                new TelemetryRingBuffer(200, 3_600_000L), List.of(retrieval), null);
        var result = new ContextEnginePipelineStage(props, assembler).preDispatch(simpleRequest(), ROUTE);

        assertThat(result.messages()).extracting(MessageEntry::content)
                .containsExactly("System", "Retrieved document text", "Hello");
    }

    @Test
    void enabledEmitsTelemetry() {
        var props = enabledProps();
        var buffer = new TelemetryRingBuffer(200, 3_600_000L);
        var assembler = new ContextAssembler(
                props, new BudgetPlanner(props), buffer,
                List.of(), null);
        var stg = new ContextEnginePipelineStage(props, assembler);

        stg.preDispatch(simpleRequest(), ROUTE);

        assertThat(buffer.recent(10)).hasSize(1);
    }

    @Test
    void priorityIsLessThanReasoningStage() {
        var stg = stage(disabledProps());
        assertThat(stg.priority()).isLessThan(95);
    }

    @Test
    void enabledHandlesEmptyMessages() {
        var stg = stage(enabledProps());
        var request = new ChatCompletionRequest(
                "model", List.of(), false, null, null,
                List.of(), null, null, null, null, Map.of());

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        assertThat(result.messages()).isEmpty();
    }

    @Test
    void enabledWithPressureInjectsNote() {
        // Large content triggers hard compression via measured demand
        String pad = "x".repeat(2400);
        var stg = stage(enabledProps(6_000));
        var request = new ChatCompletionRequest(
                "test-model",
                List.of(
                        new MessageEntry(LlmRole.SYSTEM,
                                "System", null, null),
                        new MessageEntry(LlmRole.USER,
                                pad, null, null),
                        new MessageEntry(LlmRole.ASSISTANT,
                                pad, null, null),
                        new MessageEntry(LlmRole.USER,
                                "Hello", null, null)),
                false, null, null,
                List.of(), null, null, null,
                new RequestMetadata("u", "p", "c"),
                Map.of());

        ChatCompletionRequest result =
                stg.preDispatch(request, ROUTE);

        boolean hasNote = result.messages().stream()
                .anyMatch(m -> m.role() == LlmRole.DEVELOPER
                        && m.content() != null
                        && m.content().equals(ContextAssembler.HARD_COMPRESSION_NOTE));
        assertThat(hasNote).isTrue();
    }
}
