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
package ai.evacortex.nyravio.llm;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ReasoningModelAdaptationStageTest {

    private final ReasoningModelAdaptationStage stage =
            new ReasoningModelAdaptationStage();

    @Test
    void qualifiedProviderNameUsesReasoningRolesButUnrelatedPrefixesDoNot() {
        var qualified = minimalRequest("gateway/openai/o3-mini");
        assertThat(stage.preDispatch(qualified, testRoute())).isNotSameAs(qualified);
        var standard = minimalRequest("o3d-renderer");
        assertThat(stage.preDispatch(standard, testRoute())).isSameAs(standard);
    }

    @Test
    void priorityRunsAfterContextAssembly() {
        assertThat(stage.priority()).isEqualTo(95);
    }

    @Test
    void nonReasoningModelReturnsRequestUnchanged() {
        ChatCompletionRequest request = minimalRequest("gpt-4o");

        ChatCompletionRequest result =
                stage.preDispatch(request, testRoute());

        assertThat(result).isSameAs(request);
    }

    @Test
    void nonReasoningModelClaudeReturnsUnchanged() {
        ChatCompletionRequest request =
                minimalRequest("claude-3-opus-20240229");

        ChatCompletionRequest result =
                stage.preDispatch(request, testRoute());

        assertThat(result).isSameAs(request);
    }

    @Test
    void o1ModelRewritesSystemToDeveloper() {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "o1-preview",
                List.of(
                        new MessageEntry(LlmRole.SYSTEM,
                                "You are helpful", null, null),
                        new MessageEntry(LlmRole.USER,
                                "Hello", null, null)),
                true, null, null, null, null, null,
                null, null, null);

        ChatCompletionRequest result =
                stage.preDispatch(request, testRoute());

        assertThat(result.messages()).hasSize(2);
        assertThat(result.messages().get(0).role())
                .isEqualTo(LlmRole.DEVELOPER);
        assertThat(result.messages().get(0).content())
                .isEqualTo("You are helpful");
        assertThat(result.messages().get(1).role())
                .isEqualTo(LlmRole.USER);
    }

    @Test
    void o3MiniModelRewritesSystemToDeveloper() {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "o3-mini",
                List.of(
                        new MessageEntry(LlmRole.SYSTEM,
                                "Be concise", null, null),
                        new MessageEntry(LlmRole.USER,
                                "Hi", null, null)),
                true, null, null, null, null, null,
                null, null, null);

        ChatCompletionRequest result =
                stage.preDispatch(request, testRoute());

        assertThat(result.messages().get(0).role())
                .isEqualTo(LlmRole.DEVELOPER);
        assertThat(result.messages().get(0).content())
                .isEqualTo("Be concise");
    }

    @Test
    void caseInsensitiveModelDetection() {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "O1-Preview",
                List.of(
                        new MessageEntry(LlmRole.SYSTEM,
                                "System", null, null),
                        new MessageEntry(LlmRole.USER,
                                "Hello", null, null)),
                true, null, null, null, null, null,
                null, null, null);

        ChatCompletionRequest result =
                stage.preDispatch(request, testRoute());

        assertThat(result.messages().get(0).role())
                .isEqualTo(LlmRole.DEVELOPER);
    }

    @Test
    void maxOutputTokensMovedToAuxiliaryFields() {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "o1",
                List.of(new MessageEntry(
                        LlmRole.USER, "Hello", null, null)),
                true, null, 2000, null, null, null,
                null, null, null);

        ChatCompletionRequest result =
                stage.preDispatch(request, testRoute());

        assertThat(result.maxOutputTokens()).isNull();
        assertThat(result.auxiliaryFields())
                .containsEntry("reasoning.max_completion_tokens",
                        "2000");
    }

    @Test
    void nullMaxOutputTokensNoAuxiliaryField() {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "o1",
                List.of(new MessageEntry(
                        LlmRole.USER, "Hello", null, null)),
                true, null, null, null, null, null,
                null, null, null);

        ChatCompletionRequest result =
                stage.preDispatch(request, testRoute());

        assertThat(result.maxOutputTokens()).isNull();
        assertThat(result.auxiliaryFields()).isNull();
    }

    @Test
    void existingAuxiliaryFieldsPreserved() {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "o1",
                List.of(new MessageEntry(
                        LlmRole.USER, "Hello", null, null)),
                true, null, 1000, null, null, null,
                null, null, Map.of("custom", "value"));

        ChatCompletionRequest result =
                stage.preDispatch(request, testRoute());

        assertThat(result.auxiliaryFields())
                .containsEntry("custom", "value")
                .containsEntry("reasoning.max_completion_tokens",
                        "1000");
    }

    @Test
    void developerMessagesNotDoubleRewritten() {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "o1",
                List.of(
                        new MessageEntry(LlmRole.DEVELOPER,
                                "Already developer", null, null),
                        new MessageEntry(LlmRole.SYSTEM,
                                "System prompt", null, null),
                        new MessageEntry(LlmRole.USER,
                                "Hello", null, null)),
                true, null, null, null, null, null,
                null, null, null);

        ChatCompletionRequest result =
                stage.preDispatch(request, testRoute());

        assertThat(result.messages()).hasSize(3);
        assertThat(result.messages().get(0).role())
                .isEqualTo(LlmRole.DEVELOPER);
        assertThat(result.messages().get(0).content())
                .isEqualTo("Already developer");
        assertThat(result.messages().get(1).role())
                .isEqualTo(LlmRole.DEVELOPER);
        assertThat(result.messages().get(1).content())
                .isEqualTo("System prompt");
        assertThat(result.messages().get(2).role())
                .isEqualTo(LlmRole.USER);
    }

    @Test
    void nullModelIdentifierReturnsUnchanged() {
        ChatCompletionRequest request = new ChatCompletionRequest(
                null,
                List.of(new MessageEntry(
                        LlmRole.USER, "Hello", null, null)),
                true, null, null, null, null, null,
                null, null, null);

        ChatCompletionRequest result =
                stage.preDispatch(request, testRoute());

        assertThat(result).isSameAs(request);
    }

    @Test
    void nullMessagesPreserved() {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "o1", null, true, null, null, null, null, null,
                null, null, null);

        ChatCompletionRequest result =
                stage.preDispatch(request, testRoute());

        assertThat(result.messages()).isNull();
    }

    @Test
    void assistantAndToolMessagesUnchanged() {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "o1",
                List.of(
                        new MessageEntry(LlmRole.SYSTEM,
                                "System", null, null),
                        new MessageEntry(LlmRole.USER,
                                "Hello", null, null),
                        new MessageEntry(LlmRole.ASSISTANT,
                                "Hi there", null, null),
                        new MessageEntry(LlmRole.TOOL,
                                "Result", "call_1", null)),
                true, null, null, null, null, null,
                null, null, null);

        ChatCompletionRequest result =
                stage.preDispatch(request, testRoute());

        assertThat(result.messages().get(0).role())
                .isEqualTo(LlmRole.DEVELOPER);
        assertThat(result.messages().get(1).role())
                .isEqualTo(LlmRole.USER);
        assertThat(result.messages().get(2).role())
                .isEqualTo(LlmRole.ASSISTANT);
        assertThat(result.messages().get(3).role())
                .isEqualTo(LlmRole.TOOL);
    }

    private static ChatCompletionRequest minimalRequest(String model) {
        return new ChatCompletionRequest(
                model,
                List.of(new MessageEntry(
                        LlmRole.USER, "Hello", null, null)),
                true, null, null, null, null, null,
                null, null, null);
    }

    private static ProviderRoute testRoute() {
        return new ProviderRoute(
                new ProviderConnection(
                        ProviderType.OPENAI_COMPATIBLE, 0,
                        "https://api.openai.com", "sk-test",
                        AuthStrategy.BEARER_TOKEN, true,
                        null, null, null, null),
                "test-tenant", "corr-123");
    }
}
