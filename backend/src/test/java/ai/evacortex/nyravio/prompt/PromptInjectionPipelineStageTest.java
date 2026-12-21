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
package ai.evacortex.nyravio.prompt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.evacortex.nyravio.llm.AuthStrategy;
import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.PromptLibraryInput;
import ai.evacortex.nyravio.llm.ProviderConnection;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.ProviderType;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PromptInjectionPipelineStageTest {

    private final PromptInjectionPipelineStage stage = new PromptInjectionPipelineStage();

    @Test
    void libraryInputRetainsItsWireKeyAndLengthLimit() {
        assertThat(PromptLibraryInput.KEY).isEqualTo("prompt_system_component");
        PromptLibraryInput.validate("x".repeat(50_000));
        assertThatThrownBy(() -> PromptLibraryInput.validate("x".repeat(50_001)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Prompt Library instructions exceed the maximum length");
    }

    @Test
    void priorityRunsBeforeContextAssembly() {
        assertThat(stage.priority()).isEqualTo(4);
    }

    @Test
    void injectsComponentAsUserInstructions() {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "gpt-4o",
                List.of(new MessageEntry(LlmRole.USER, "Hello", null, null)),
                true, null, null, null, null, null,
                null, null,
                Map.of(PromptLibraryInput.KEY, "You are helpful."));

        ChatCompletionRequest result = stage.preDispatch(request, testRoute());

        assertThat(result.messages()).hasSize(2);
        assertThat(result.messages().get(0).role()).isEqualTo(LlmRole.USER);
        assertThat(result.messages().get(0).content()).contains("You are helpful.");
        assertThat(result.messages().get(1).role()).isEqualTo(LlmRole.USER);
        assertThat(result.messages().get(1).content()).isEqualTo("Hello");
    }

    @Test
    void noOpWhenAuxiliaryFieldsNull() {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "gpt-4o",
                List.of(new MessageEntry(LlmRole.USER, "Hello", null, null)),
                true, null, null, null, null, null,
                null, null, null);

        ChatCompletionRequest result = stage.preDispatch(request, testRoute());

        assertThat(result).isSameAs(request);
    }

    @Test
    void noOpWhenKeyMissing() {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "gpt-4o",
                List.of(new MessageEntry(LlmRole.USER, "Hello", null, null)),
                true, null, null, null, null, null,
                null, null, Map.of("other_key", "value"));

        ChatCompletionRequest result = stage.preDispatch(request, testRoute());

        assertThat(result).isSameAs(request);
    }

    @Test
    void noOpWhenSystemComponentBlank() {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "gpt-4o",
                List.of(new MessageEntry(LlmRole.USER, "Hello", null, null)),
                true, null, null, null, null, null,
                null, null,
                Map.of(PromptLibraryInput.KEY, "   "));

        ChatCompletionRequest result = stage.preDispatch(request, testRoute());

        assertThat(result).isSameAs(request);
    }

    @Test
    void injectsAfterExistingSystemMessages() {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "gpt-4o",
                List.of(
                        new MessageEntry(LlmRole.SYSTEM, "Base system prompt", null, null),
                        new MessageEntry(LlmRole.USER, "Hello", null, null)),
                true, null, null, null, null, null,
                null, null,
                Map.of(PromptLibraryInput.KEY, "Injected prompt"));

        ChatCompletionRequest result = stage.preDispatch(request, testRoute());

        assertThat(result.messages()).hasSize(3);
        assertThat(result.messages().get(0).role()).isEqualTo(LlmRole.SYSTEM);
        assertThat(result.messages().get(0).content()).isEqualTo("Base system prompt");
        assertThat(result.messages().get(1).role()).isEqualTo(LlmRole.USER);
        assertThat(result.messages().get(1).content()).contains("Injected prompt");
        assertThat(result.messages().get(2).role()).isEqualTo(LlmRole.USER);
        assertThat(result.messages().get(2).content()).isEqualTo("Hello");
    }

    @Test
    void preservesAllOtherRequestFields() {
        Map<String, String> auxFields = Map.of(
                PromptLibraryInput.KEY, "Injected",
                "extra", "preserved");
        ChatCompletionRequest request = new ChatCompletionRequest(
                "claude-3-opus",
                List.of(new MessageEntry(LlmRole.USER, "Hi", null, null)),
                false, null, 4096, null, null, 1000,
                null, null, auxFields);

        ChatCompletionRequest result = stage.preDispatch(request, testRoute());

        assertThat(result.modelIdentifier()).isEqualTo("claude-3-opus");
        assertThat(result.streaming()).isFalse();
        assertThat(result.maxOutputTokens()).isEqualTo(4096);
        assertThat(result.thinkingBudget()).isEqualTo(1000);
        assertThat(result.auxiliaryFields()).containsEntry("extra", "preserved");
        assertThat(result.auxiliaryFields())
                .doesNotContainKey(PromptLibraryInput.KEY);
        assertThat(result.samplingParameters()).isNull();
        assertThat(result.tools()).isNull();
        assertThat(result.responseFormat()).isNull();
        assertThat(result.routingHints()).isNull();
        assertThat(result.metadata()).isNull();
    }

    @Test
    void handlesMultipleSystemMessages() {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "gpt-4o",
                List.of(
                        new MessageEntry(LlmRole.SYSTEM, "First system", null, null),
                        new MessageEntry(LlmRole.USER, "User message 1", null, null),
                        new MessageEntry(LlmRole.ASSISTANT, "Response", null, null),
                        new MessageEntry(LlmRole.SYSTEM, "Second system", null, null),
                        new MessageEntry(LlmRole.USER, "User message 2", null, null)),
                true, null, null, null, null, null,
                null, null,
                Map.of(PromptLibraryInput.KEY, "Injected after last"));

        ChatCompletionRequest result = stage.preDispatch(request, testRoute());

        assertThat(result.messages()).hasSize(6);
        assertThat(result.messages().get(3).role()).isEqualTo(LlmRole.SYSTEM);
        assertThat(result.messages().get(3).content()).isEqualTo("Second system");
        assertThat(result.messages().get(4).role()).isEqualTo(LlmRole.USER);
        assertThat(result.messages().get(4).content()).contains("Injected after last");
        assertThat(result.messages().get(5).role()).isEqualTo(LlmRole.USER);
        assertThat(result.messages().get(5).content()).isEqualTo("User message 2");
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
