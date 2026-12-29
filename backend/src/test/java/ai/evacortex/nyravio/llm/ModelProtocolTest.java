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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.evacortex.nyravio.model.ModelCapability;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

class ModelProtocolTest {
    private final ObjectMapper mapper = new ObjectMapper();

    private ChatCompletionRequest request(String model, String capabilities, Integer budget) {
        return new ChatCompletionRequest(model, List.of(
                new MessageEntry(LlmRole.SYSTEM, "System", null, null),
                new MessageEntry(LlmRole.DEVELOPER, "Instructions", null, null),
                new MessageEntry(LlmRole.USER, "Question", null, null),
                new MessageEntry(LlmRole.ASSISTANT, "Answer", null, null),
                new MessageEntry(LlmRole.TOOL, "Output", "call", null)),
                true, new SamplingParameters(0.5, 0.9, 20, 0.1, 0.2, 42L), 2048, null, null, budget,
                null, new RequestMetadata("owner", null, "test").withCapabilities(ModelCapability.parse(capabilities)),
                Map.of("other", "kept"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"gateway/openai/o3-mini", "O1-Preview", "o3d-renderer", "custom"})
    void registrationControlsWireFormatWithoutChangingThePipeline(String model) {
        var adapter = new OpenAiAdapter(mapper);
        var plain = mapper.readTree(adapter.translateRequest(request(model, "", null), null));
        assertThat(plain.at("/messages/0/role").asString()).isEqualTo("system");
        assertThat(plain.at("/messages/1/role").asString()).isEqualTo("system");
        assertThat(plain.path("max_tokens").asInt()).isEqualTo(2048);
        assertThat(plain.has("max_completion_tokens")).isFalse();
        var registered = request(model, "developer_instructions, COMPLETION_TOKEN_LIMIT,RESTRICTED_SAMPLING", null);
        var wire = mapper.readTree(adapter.translateRequest(registered, null));
        assertThat(wire.at("/messages/0/role").asString()).isEqualTo("developer");
        assertThat(wire.at("/messages/1/role").asString()).isEqualTo("developer");
        assertThat(wire.at("/messages/2/role").asString()).isEqualTo("user");
        assertThat(wire.at("/messages/3/role").asString()).isEqualTo("assistant");
        assertThat(wire.at("/messages/4/tool_call_id").asString()).isEqualTo("call");
        assertThat(wire.path("max_completion_tokens").asInt()).isEqualTo(2048);
        assertThat(wire.toString()).doesNotContain("max_tokens", "temperature", "top_p", "seed", "penalty");
        assertThat(registered.maxOutputTokens()).isEqualTo(2048);
        assertThat(registered.messages().getFirst().role()).isEqualTo(LlmRole.SYSTEM);
        assertThat(registered.auxiliaryFields()).containsEntry("other", "kept");
    }

    @Test
    void localChatOmitsNonstandardTopKByDefault() {
        var local = new LocalAdapter(mapper);
        assertThat(local.translateRequest(request("local", "", null), null))
                .contains("max_tokens").doesNotContain("top_k", "stream_options");
    }

    @Test
    void thinkingModesRespectNativeLimits() {
        var messages = new AnthropicAdapter(mapper);
        var adaptive = mapper.readTree(messages.translateRequest(request("a", "ADAPTIVE_THINKING", null), null));
        assertThat(adaptive.at("/thinking/type").asString()).isEqualTo("adaptive");
        assertThat(adaptive.toString()).doesNotContain("budget_tokens", "temperature", "top_p", "top_k");
        for (int budget : List.of(1024, 2047)) {
            var manual = mapper.readTree(messages.translateRequest(request("a", "", budget), null));
            assertThat(manual.at("/thinking/budget_tokens").asInt()).isEqualTo(budget);
            assertThat(manual.path("max_tokens").asInt()).isEqualTo(2048);
        }
        for (int budget : List.of(0, 1023, 2048, 2049)) {
            assertThatThrownBy(() -> messages.translateRequest(request("a", "", budget), null))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        var google = new GoogleAdapter(mapper);
        var wire = mapper.readTree(google.translateRequest(request("b", "", 1024), null));
        assertThat(wire.at("/generationConfig/thinkingConfig/thinkingBudget").asInt()).isEqualTo(1024);
        assertThat(google.translateRequest(request("b", "THINKING_LEVEL", 1024), null))
                .doesNotContain("thinkingBudget");
    }

    @Test
    void capabilitySetsIgnoreOrderCaseDuplicatesAndUnknownFlags() {
        var flags = ModelCapability.parse("text_input, FUNCTION_CALLING ,Text_input, future");
        assertThat(flags).isEqualTo(ModelCapability.parse("function_calling,text_input"));
        assertThat(ModelCapability.allowsTools(flags)).isTrue();
        assertThat(ModelCapability.allowsTools(ModelCapability.parse("future"))).isFalse();
        assertThat(ModelCapability.parse(null)).isEmpty();
        assertThatThrownBy(flags::clear)
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void protocolHintsMatchSaveValidationAndDoNotEnableFeatures() {
        for (var type : ProviderType.values()) {
            var conn = new ProviderConnection(type, 0, "https://gateway.example", null,
                    AuthStrategy.NONE, true, null, null, null, null);
            var options = mapper.valueToTree(ProviderConnectionResponse.from(conn)).path("protocolOptions");
            assertThat(options.size()).isEqualTo(9);
            assertThat(options.toString()).contains("LOCAL_STREAM_USAGE");
            ProtocolOption.validate(type, java.util.Set.of());
            for (var option : options) {
                var flags = java.util.Set.of(ModelCapability.valueOf(option.path("flag").asString()));
                if (option.path("protocols").toString().contains(type.name())) {
                    ProtocolOption.validate(type, flags);
                } else {
                    assertThatThrownBy(() -> ProtocolOption.validate(type, flags))
                            .isInstanceOf(IllegalArgumentException.class);
                }
            }
        }
    }
}
