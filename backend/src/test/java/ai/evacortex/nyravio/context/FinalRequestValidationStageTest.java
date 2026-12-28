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

import ai.evacortex.nyravio.llm.*;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;

class FinalRequestValidationStageTest {
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void terminalValidationRemovesMalformedChainsAndBudgetsAfterLateContentChanges(boolean enabled) {
        var props = new ContextEngineProperties(enabled, 1200, 100, 20, 5,
                0.70, 0.85, 0.95, 0.3, 0.3, 0.2, 2000, true, 2000, 200, 3600);
        var assembler = new ContextAssembler(props, new BudgetPlanner(props),
                new TelemetryRingBuffer(200, 3600), List.of(), null);
        var route = new ProviderRoute(null, "tenant", "request");
        var late = new PipelineStage() {
            @Override public int priority() { return 98; }
            @Override public ChatCompletionRequest preDispatch(ChatCompletionRequest request, ProviderRoute target) {
                return request;
            }
            @Override public ChatCompletionRequest beforeModelDispatch(ChatCompletionRequest request, ProviderRoute target) {
                var messages = new java.util.ArrayList<>(request.messages());
                messages.addFirst(new MessageEntry(LlmRole.SYSTEM, "Bound system instructions. ".repeat(55), null, null));
                return new ChatCompletionRequest(request.modelIdentifier(), messages, true, null, 100,
                        List.of(), null, null, null, null, Map.of());
            }
        };
        var request = new ChatCompletionRequest("model", List.of(
                new MessageEntry(LlmRole.USER, "Historical question. ".repeat(140), null, null),
                new MessageEntry(LlmRole.ASSISTANT, "Discard malformed call", null, "not-json"),
                new MessageEntry(LlmRole.TOOL, "Orphan tool result", "orphan", null),
                new MessageEntry(LlmRole.USER, "Current question", null, null)),
                true, null, 100, List.of(), null, null, null, null, Map.of());
        var pipeline = new PromptPipeline(List.of(new ContextEnginePipelineStage(props, assembler), late,
                new FinalRequestValidationStage(assembler, ai.evacortex.nyravio.skill.SkillFixture.disclosure())));

        var validated = pipeline.validateFinalRequest(request, route);
        assertThat(validated.messages()).extracting(MessageEntry::role)
                .containsExactly(LlmRole.SYSTEM, LlmRole.USER);
        assertThat(validated.messages().getLast().content()).isEqualTo("Current question");
        assertThat(TokenEstimator.estimate(validated.messages())).isLessThanOrEqualTo(1100);
    }
    @org.junit.jupiter.api.Test
    void terminalValidationNormalizesRoleMetadataAndPreservesCompleteLegacyExchange() {
        var props = new ContextEngineProperties(false, 4000, 100, 20, 5,
                0.70, 0.85, 0.95, 0.3, 0.3, 0.2, 2000, true, 2000, 200, 3600);
        var assembler = new ContextAssembler(props, new BudgetPlanner(props),
                new TelemetryRingBuffer(200, 3600), List.of(), null);
        String calls = """
                [{"id":"call","type":"function","function":{"name":"lookup","arguments":"{}"}}]
                """;
        var request = new ChatCompletionRequest("model", List.of(
                new MessageEntry(LlmRole.USER, "Question", "forged", calls),
                new MessageEntry(LlmRole.ASSISTANT, null, "legacy-extra-id", calls),
                new MessageEntry(LlmRole.TOOL, "Result", "call", "extra-call-array"),
                new MessageEntry(LlmRole.USER, "Follow up", null, null)),
                true, null, null, List.of(), null, null, null, null, Map.of());

        var messages = new FinalRequestValidationStage(assembler, ai.evacortex.nyravio.skill.SkillFixture.disclosure())
                .beforeModelDispatch(request, new ProviderRoute(null, "tenant", "request")).messages();
        assertThat(messages).extracting(MessageEntry::toolCallId).containsExactly(null, null, "call", null);
        assertThat(messages).extracting(MessageEntry::toolCalls).containsExactly(null, calls, null, null);
        assertThat(ToolCallIntegrity.complete(messages.get(1), List.of(messages.get(2)))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void reasoningDispatchReplacesOnlyTrustedPlatformInstructions(boolean enabled) {
        var props = new ContextEngineProperties(enabled, 8192, 512, 20, 5,
                0.70, 0.85, 0.95, 0.3, 0.3, 0.2, 2000, true, 2000, 200, 3600);
        var assembler = new ContextAssembler(props, new BudgetPlanner(props),
                new TelemetryRingBuffer(200, 3600), List.of(), null);
        var route = new ProviderRoute(null, "tenant", "request");
        var disclosure = ai.evacortex.nyravio.skill.SkillFixture.disclosure();
        var pipeline = new PromptPipeline(List.of(disclosure, new ContextEnginePipelineStage(props, assembler),
                new FinalRequestValidationStage(assembler, disclosure)));
        var request = new ChatCompletionRequest("o3", List.of(
                new MessageEntry(LlmRole.SYSTEM, "Independent", null, null, null, "nyravio.platform"),
                new MessageEntry(LlmRole.USER, "Question", null, null)),
                false, null, 512, List.of(), null, null, null, new RequestMetadata("owner", null, "req")
                        .withCapabilities(java.util.Set.of(ai.evacortex.nyravio.model.ModelCapability.DEVELOPER_INSTRUCTIONS)),
                Map.of("chat_id", "thread"));
        var prepared = pipeline.applyPreDispatch(request, route);
        var first = pipeline.validateFinalRequest(prepared, route);
        assertThat(first.messages()).extracting(MessageEntry::role)
                .containsExactly(LlmRole.SYSTEM, LlmRole.SYSTEM, LlmRole.USER);
        assertThat(first.messages().getFirst().content()).isEqualTo("Independent");
        assertThat(pipeline.validateFinalRequest(first, route)).isEqualTo(first);
        var mapper = new tools.jackson.databind.ObjectMapper();
        var wire = mapper.readTree(new OpenAiAdapter(mapper).translateRequest(first, route));
        assertThat(wire.at("/messages/0/role").asString()).isEqualTo("developer");
        assertThat(wire.at("/messages/0/content").asString()).isEqualTo("Independent");
        assertThat(TokenEstimator.estimate(first.messages())).isLessThanOrEqualTo(7680);
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "false", "unknown"})
    void selectedCanvasDataSurvivesRedispatchAcrossWireFormats(String capability) {
        var props = new ContextEngineProperties(true, 8192, 512, 20, 5,
                0.70, 0.85, 0.95, 0.3, 0.3, 0.2, 2000, true, 2000, 200, 3600);
        var assembler = new ContextAssembler(props, new BudgetPlanner(props),
                new TelemetryRingBuffer(200, 3600), List.of(), null);
        var route = new ProviderRoute(null, "tenant", "request");
        var disclosure = ai.evacortex.nyravio.skill.SkillFixture.disclosure();
        var pipeline = new PromptPipeline(List.of(disclosure, new ContextEnginePipelineStage(props, assembler),
                new FinalRequestValidationStage(assembler, disclosure)));
        var fields = new java.util.HashMap<>(Map.of("chat_id", "thread"));
        if (!capability.equals("unknown")) fields.put(PipelineRequestKeys.MODEL_SUPPORTS_TOOLS, capability);
        var selection = new MessageEntry(LlmRole.USER,
                "<antArtifact identifier='page' type='document'>edited-body</antArtifact>",
                null, null, null, "nyravio.canvas", null, MessageEntry.InstructionOrigin.CANVAS);
        var request = new ChatCompletionRequest("vendor/o3-mini", List.of(
                new MessageEntry(LlmRole.USER, "Plot sales", null, null),
                new MessageEntry(LlmRole.ASSISTANT, "Chart ready", null, null), selection,
                new MessageEntry(LlmRole.USER, "Update the open page", null, null)),
                false, null, 512, List.of(), null, null, null, new RequestMetadata("owner", null, "req"), fields);
        var first = pipeline.validateFinalRequest(pipeline.applyPreDispatch(request, route), route);
        var next = pipeline.validateFinalRequest(first, route);
        assertThat(next.messages()).containsSubsequence(selection, request.messages().getLast());
        var mapper = new tools.jackson.databind.ObjectMapper();
        for (LlmAdapter adapter : List.of(new OpenAiAdapter(mapper), new GoogleAdapter(mapper),
                new AnthropicAdapter(mapper), new LocalAdapter(mapper))) {
            var wire = mapper.readTree(adapter.translateRequest(next, route));
            assertThat(wire.toString()).containsOnlyOnce("edited-body").doesNotContain("CANVAS");
            var messages = wire.has("contents") ? wire.get("contents") : wire.get("messages");
            for (var message : messages) {
                if (message.toString().contains("edited-body")) {
                    assertThat(message.path("role").asString()).isEqualTo("user");
                }
            }
        }
    }
}
