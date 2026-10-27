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
import ai.evacortex.nyravio.llm.ToolDefinition;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ToolBudgetEnforcementStageTest {

    private static final ProviderRoute ROUTE =
            new ProviderRoute(null, "test-tenant", "test-corr");

    private static ContextEngineProperties disabledProps() {
        return new ContextEngineProperties(
                false, 128_000, 4096, 20, 5,
                0.70, 0.85, 0.95,
                0.3, 0.3, 0.2, 2000, true, 2000,
                200, 3600);
    }

    private static ContextEngineProperties enabledProps(
            int toolBudget) {
        return new ContextEngineProperties(
                true, 128_000, 4096, 20, 5,
                0.70, 0.85, 0.95,
                0.3, 0.3, 0.2, 2000, true, toolBudget,
                200, 3600);
    }

    private static ToolDefinition tool(String name,
                                       String description,
                                       String schema) {
        return new ToolDefinition(name, description, schema);
    }

    private static int estimateToolTokens(ToolDefinition t) {
        return TokenEstimator.estimate(t.name())
                + TokenEstimator.estimate(t.description())
                + TokenEstimator.estimate(t.parametersSchema())
                + TokenEstimator.TOOL_OVERHEAD;
    }

    private static ChatCompletionRequest requestWithTools(
            List<MessageEntry> messages,
            List<ToolDefinition> tools) {
        return new ChatCompletionRequest(
                "test-model", messages, false, null, null,
                tools, null, null, null, null, Map.of());
    }

    @Test
    void priorityIsTwelve() {
        var stage = new ToolBudgetEnforcementStage(disabledProps());
        assertThat(stage.priority())
                .isEqualTo(ToolBudgetEnforcementStage.PRIORITY);
        assertThat(stage.priority()).isEqualTo(12);
    }

    @Test
    void priorityAfterToolInjectionBeforeReasoning() {
        var stage = new ToolBudgetEnforcementStage(disabledProps());
        assertThat(stage.priority()).isGreaterThan(10);
        assertThat(stage.priority()).isLessThan(15);
    }

    @Test
    void disabledReturnsRequestUnchanged() {
        var stage = new ToolBudgetEnforcementStage(disabledProps());
        var tools = List.of(tool("search", "S", "{}"));
        var request = requestWithTools(
                List.of(new MessageEntry(
                        LlmRole.USER, "Hello", null, null)),
                tools);

        ChatCompletionRequest result =
                stage.preDispatch(request, ROUTE);

        assertThat(result).isSameAs(request);
    }

    @Test
    void noToolsReturnsRequestUnchanged() {
        var stage = new ToolBudgetEnforcementStage(
                enabledProps(2000));
        var request = requestWithTools(
                List.of(new MessageEntry(
                        LlmRole.USER, "Hello", null, null)),
                List.of());

        ChatCompletionRequest result =
                stage.preDispatch(request, ROUTE);

        assertThat(result).isSameAs(request);
    }

    @Test
    void nullToolsReturnsRequestUnchanged() {
        var stage = new ToolBudgetEnforcementStage(
                enabledProps(2000));
        var request = new ChatCompletionRequest(
                "test-model",
                List.of(new MessageEntry(
                        LlmRole.USER, "Hello", null, null)),
                false, null, null,
                null, null, null, null, null, Map.of());

        ChatCompletionRequest result =
                stage.preDispatch(request, ROUTE);

        assertThat(result).isSameAs(request);
    }

    @Test
    void toolsWithinBudgetPassThrough() {
        var tools = List.of(
                tool("search", "Search", "{}"),
                tool("read", "Read", "{}"));
        int totalTokens =
                TokenEstimator.estimateToolDefinitions(tools);

        var stage = new ToolBudgetEnforcementStage(
                enabledProps(totalTokens + 100));
        var request = requestWithTools(
                List.of(new MessageEntry(
                        LlmRole.USER, "Hello", null, null)),
                tools);

        ChatCompletionRequest result =
                stage.preDispatch(request, ROUTE);

        assertThat(result).isSameAs(request);
    }

    @Test
    void toolsOverBudgetTruncated() {
        var t1 = tool("alpha", "Small desc", "{}");
        var t2 = tool("beta",
                "A much longer description for the second tool",
                "{\"type\":\"object\"}");
        int budgetForOne = estimateToolTokens(t1);

        var stage = new ToolBudgetEnforcementStage(
                enabledProps(budgetForOne));
        var messages = List.of(
                new MessageEntry(
                        LlmRole.USER, "Hello", null, null));
        var request = requestWithTools(
                messages, List.of(t1, t2));

        ChatCompletionRequest result =
                stage.preDispatch(request, ROUTE);

        assertThat(result).isNotSameAs(request);
        assertThat(result.tools()).hasSize(1);
        assertThat(result.tools().getFirst().name())
                .isEqualTo("alpha");
    }

    @Test
    void exclusionNoteInjectedForExcludedTools() {
        var t1 = tool("alpha", "Small", "{}");
        var t2 = tool("beta", "Also small", "{}");
        int budgetForOne = estimateToolTokens(t1);

        var stage = new ToolBudgetEnforcementStage(
                enabledProps(budgetForOne));
        var messages = List.of(
                new MessageEntry(
                        LlmRole.USER, "Hello", null, null));
        var request = requestWithTools(
                messages, List.of(t1, t2));

        ChatCompletionRequest result =
                stage.preDispatch(request, ROUTE);

        boolean hasNote = result.messages().stream()
                .anyMatch(m -> m.role() == LlmRole.DEVELOPER
                        && m.content() != null
                        && m.content().startsWith(
                        ToolBudgetEnforcementStage
                                .EXCLUDED_TOOLS_PREFIX));
        assertThat(hasNote).isTrue();
    }

    @Test
    void exclusionNoteContainsExcludedToolNames() {
        var t1 = tool("alpha", "A", "{}");
        var t2 = tool("beta", "B", "{}");
        var t3 = tool("gamma", "C", "{}");
        int budgetForOne = estimateToolTokens(t1);

        var stage = new ToolBudgetEnforcementStage(
                enabledProps(budgetForOne));
        var messages = List.of(
                new MessageEntry(
                        LlmRole.USER, "Hello", null, null));
        var request = requestWithTools(
                messages, List.of(t1, t2, t3));

        ChatCompletionRequest result =
                stage.preDispatch(request, ROUTE);

        String note = result.messages().stream()
                .filter(m -> m.role() == LlmRole.DEVELOPER)
                .map(MessageEntry::content)
                .filter(c -> c != null && c.startsWith(
                        ToolBudgetEnforcementStage
                                .EXCLUDED_TOOLS_PREFIX))
                .findFirst()
                .orElse("");
        assertThat(note).contains("beta");
        assertThat(note).contains("gamma");
        assertThat(note).doesNotContain("alpha");
    }

    @Test
    void nonMessageFieldsPreserved() {
        var t1 = tool("alpha", "A", "{}");
        var t2 = tool("beta", "Long tool description here", "{}");
        int budgetForOne = estimateToolTokens(t1);

        var stage = new ToolBudgetEnforcementStage(
                enabledProps(budgetForOne));
        var request = new ChatCompletionRequest(
                "gpt-4",
                List.of(new MessageEntry(
                        LlmRole.USER, "Hello", null, null)),
                true, null, 1000,
                List.of(t1, t2),
                null, null, null, null,
                Map.of("key", "val"));

        ChatCompletionRequest result =
                stage.preDispatch(request, ROUTE);

        assertThat(result.modelIdentifier()).isEqualTo("gpt-4");
        assertThat(result.streaming()).isTrue();
        assertThat(result.maxOutputTokens()).isEqualTo(1000);
        assertThat(result.auxiliaryFields())
                .containsEntry("key", "val");
    }

    @Test
    void noteInjectedAfterLastSystemDeveloperBlock() {
        var t1 = tool("alpha", "A", "{}");
        var t2 = tool("beta", "B", "{}");
        int budgetForOne = estimateToolTokens(t1);

        var stage = new ToolBudgetEnforcementStage(
                enabledProps(budgetForOne));
        var messages = List.of(
                new MessageEntry(
                        LlmRole.SYSTEM, "You are helpful.",
                        null, null),
                new MessageEntry(
                        LlmRole.DEVELOPER, "Be concise.",
                        null, null),
                new MessageEntry(
                        LlmRole.USER, "Hello", null, null));
        var request = requestWithTools(messages, List.of(t1, t2));

        ChatCompletionRequest result =
                stage.preDispatch(request, ROUTE);

        List<MessageEntry> msgs = result.messages();
        int noteIdx = -1;
        for (int i = 0; i < msgs.size(); i++) {
            if (msgs.get(i).role() == LlmRole.DEVELOPER
                    && msgs.get(i).content() != null
                    && msgs.get(i).content().startsWith(
                    ToolBudgetEnforcementStage
                            .EXCLUDED_TOOLS_PREFIX)) {
                noteIdx = i;
                break;
            }
        }
        assertThat(noteIdx).isGreaterThan(0);

        assertThat(msgs.get(noteIdx - 1).role())
                .isIn(LlmRole.SYSTEM, LlmRole.DEVELOPER);
        if (noteIdx + 1 < msgs.size()) {
            assertThat(msgs.get(noteIdx + 1).role())
                    .isNotIn(LlmRole.SYSTEM, LlmRole.DEVELOPER);
        }
    }

    @Test
    void noteInjectedFirstWhenNoSystemMessages() {
        var stage = new ToolBudgetEnforcementStage(
                enabledProps(1));
        var messages = List.of(
                new MessageEntry(
                        LlmRole.USER, "Hello", null, null),
                new MessageEntry(
                        LlmRole.ASSISTANT, "Hi", null, null));
        var tools = List.of(tool("search", "Search tool", "{}"));
        var request = requestWithTools(messages, tools);

        ChatCompletionRequest result =
                stage.preDispatch(request, ROUTE);

        assertThat(result.messages().getFirst().role())
                .isEqualTo(LlmRole.DEVELOPER);
        assertThat(result.messages().getFirst().content())
                .startsWith(ToolBudgetEnforcementStage
                        .EXCLUDED_TOOLS_PREFIX);
    }

    @Test
    void originalMessageOrderPreserved() {
        var t1 = tool("alpha", "A", "{}");
        var t2 = tool("beta", "B", "{}");
        int budgetForOne = estimateToolTokens(t1);

        var stage = new ToolBudgetEnforcementStage(
                enabledProps(budgetForOne));
        var messages = List.of(
                new MessageEntry(
                        LlmRole.SYSTEM, "System", null, null),
                new MessageEntry(
                        LlmRole.USER, "First", null, null),
                new MessageEntry(
                        LlmRole.ASSISTANT, "Reply", null, null),
                new MessageEntry(
                        LlmRole.USER, "Second", null, null));
        var request = requestWithTools(
                messages, List.of(t1, t2));

        ChatCompletionRequest result =
                stage.preDispatch(request, ROUTE);

        List<String> contents = result.messages().stream()
                .map(MessageEntry::content)
                .filter(c -> c != null
                        && !c.startsWith(ToolBudgetEnforcementStage
                        .EXCLUDED_TOOLS_PREFIX))
                .toList();
        assertThat(contents)
                .containsExactly("System", "First",
                        "Reply", "Second");
    }

    @Test
    void resultMessagesAreImmutable() {
        var t1 = tool("alpha", "A", "{}");
        var t2 = tool("beta", "B", "{}");
        int budgetForOne = estimateToolTokens(t1);

        var stage = new ToolBudgetEnforcementStage(
                enabledProps(budgetForOne));
        var messages = List.of(
                new MessageEntry(
                        LlmRole.USER, "Hello", null, null));
        var request = requestWithTools(
                messages, List.of(t1, t2));

        ChatCompletionRequest result =
                stage.preDispatch(request, ROUTE);

        assertThat(result.messages()).isUnmodifiable();
    }
}
