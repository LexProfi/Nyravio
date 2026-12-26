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

import ai.evacortex.nyravio.model.ModelCapability;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class PlatformSerializationTest {
    @Test
    void preservesInstructionOrderAndTransportsToolResultsOnlyInTheToolRound() {
        var mapper = new ObjectMapper();
        var messages = List.of(
                new MessageEntry(LlmRole.SYSTEM, "platform", null, null),
                new MessageEntry(LlmRole.DEVELOPER, "custom", null, null),
                new MessageEntry(LlmRole.USER, "question", null, null),
                new MessageEntry(LlmRole.ASSISTANT, null, null, """
                    [{"id":"test1","type":"function","function":{"name":"lookup","arguments":"{\\"q\\":\\"topic\\"}"}}]
                    """),
                new MessageEntry(LlmRole.TOOL, "data", "test1", null));
        var tools = List.of(new ToolDefinition("lookup", "Fetch data", """
                {"type":"object","properties":{"q":{"type":"string"}},"required":["q"]}
                """));
        for (LlmAdapter a : List.of(new GoogleAdapter(mapper), new AnthropicAdapter(mapper),
                new LocalAdapter(mapper), new OpenAiAdapter(mapper))) {
            for (boolean fc : List.of(true, false)) {
                var r = new ChatCompletionRequest("example", fc ? messages : messages.subList(0, 3),
                        true, null, 768, fc ? tools : null, null, null, null, null, null);
                String wire = a.translateRequest(r, null).toString();
                assertThat(wire).as(a.getClass().getSimpleName())
                        .containsSubsequence("platform", "custom", "question")
                        .containsOnlyOnce("platform").containsOnlyOnce("custom").containsOnlyOnce("question");
                assertThat(mapper.readTree(wire).has("tools")).isEqualTo(fc);
                assertThat(wire.contains("\"data\"")).isEqualTo(fc);
                assertThat(wire.contains("\"lookup\"")).isEqualTo(fc);
            }
        }
    }

    @Test
    void invalidToolSchemaAbortsTheWholePayload() {
        var mapper = new ObjectMapper();
        for (var adapter : List.of(new GoogleAdapter(mapper), new LocalAdapter(mapper),
                new OpenAiAdapter(mapper), new AnthropicAdapter(mapper))) {
            for (String schema : List.of("{", "[]", "null", "{} {}", "{\"type\":\"array\"}",
                    "{\"properties\":42}", "{\"required\":[true]}", "{\"type\":\"array\",\"type\":\"object\"}")) {
                var request = new ChatCompletionRequest("example", List.of(new MessageEntry(LlmRole.USER, "q", null, null)),
                        true, null, 512, List.of(new ToolDefinition("good", "", "{}"),
                        new ToolDefinition("bad", "", schema)), null, null, null, null, null);
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> adapter.translateRequest(request, null))
                        .isInstanceOf(IllegalArgumentException.class);
            }
        }
    }

    @Test
    void nativeObjectRestrictionsApplyOnlyToSchemaPositions() {
        var json = new ObjectMapper();
        var schema = json.readTree("""
                {"type":"object","additionalProperties":false,"properties":{"value":{"type":"integer"}},
                 "examples":[{"type":"object"}]}
                """);
        assertThat(SchemaDocument.supportsClosedObjects(schema, false)).isTrue();
        assertThat(SchemaDocument.supportsClosedObjects(schema, true)).isFalse();
        assertThat(SchemaDocument.supportsClosedObjects(json.readTree("""
                {"type":"object","additionalProperties":false,"properties":{"value":{"type":"object"}}}
                """), false)).isFalse();
    }

    @Test
    void googleRequiresIndependentSupportForFunctionDeclarationsAlongsideJson() {
        var adapter = new GoogleAdapter(new ObjectMapper());
        var flags = java.util.Set.of(ModelCapability.STRUCTURED_OUTPUT_SCHEMA, ModelCapability.FUNCTION_CALLING);
        for (boolean fallback : List.of(false, true)) {
            var format = new ResponseFormatConstraint(ResponseFormatType.JSON_SCHEMA, "{\"type\":\"object\"}", fallback);
            var request = new ChatCompletionRequest("model", List.of(new MessageEntry(LlmRole.USER, "q", null, null)),
                    true, null, 512, List.of(new ToolDefinition("lookup", "", null)), format,
                    null, null, new RequestMetadata("user", null, "trace").withCapabilities(flags), null);
            if (fallback) {
                assertThat(adapter.translateRequest(request, null)).containsOnlyOnce("Output schema")
                        .contains("functionDeclarations").doesNotContain("responseMimeType");
            } else {
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> adapter.translateRequest(request, null))
                        .isInstanceOf(ResponseFormatConstraint.InvalidFormat.class);
            }
        }
    }

    @Test
    void nativeOutputContractsSurviveToolResultsWithoutChangingSamplingOrLimits() {
        var mapper = new ObjectMapper();
        String schema = """
                {"type":"object","properties":{"total":{"type":"integer"}},"required":["total"],"additionalProperties":false}
                """;
        var messages = List.of(new MessageEntry(LlmRole.SYSTEM, "Return JSON.", null, null),
                new MessageEntry(LlmRole.USER, "Sum the values", null, null),
                new MessageEntry(LlmRole.ASSISTANT, null, null, """
                        [{"id":"a","type":"function","function":{"name":"values","arguments":"{}"}}]
                        """),
                new MessageEntry(LlmRole.TOOL, "[1,2]", "a", null));
        for (var adapter : List.of(new GoogleAdapter(mapper), new LocalAdapter(mapper),
                new OpenAiAdapter(mapper), new AnthropicAdapter(mapper))) {
            for (var type : ResponseFormatType.values()) {
                for (boolean supported : List.of(true, false)) {
                    var flags = java.util.EnumSet.of(ModelCapability.RESTRICTED_SAMPLING,
                            ModelCapability.STRUCTURED_OUTPUT_WITH_TOOLS);
                    if (supported) flags.add(type == ResponseFormatType.JSON_OBJECT
                            ? ModelCapability.STRUCTURED_OUTPUT_JSON : ModelCapability.STRUCTURED_OUTPUT_SCHEMA);
                    for (int count : List.of(2, 4)) {
                        var input = new ChatCompletionRequest("example", messages.subList(0, count), true,
                                new SamplingParameters(0.3, null, null, null, null, null), 512,
                                List.of(new ToolDefinition("values", "Get values", "{\"type\":\"object\"}")),
                                new ResponseFormatConstraint(type, type == ResponseFormatType.JSON_SCHEMA ? schema : null),
                                null, null, new RequestMetadata("owner", null, "request").withCapabilities(flags), null);
                        boolean nativeMode = supported && !(adapter instanceof AnthropicAdapter && type == ResponseFormatType.JSON_OBJECT);
                        if (!nativeMode) {
                            org.assertj.core.api.Assertions.assertThatThrownBy(() -> adapter.translateRequest(input, null))
                                    .isInstanceOf(ResponseFormatConstraint.InvalidFormat.class);
                        }
                        var fallback = new ChatCompletionRequest(input.modelIdentifier(), input.messages(), true,
                                input.samplingParameters(), 512, input.tools(),
                                new ResponseFormatConstraint(type, input.responseFormat().schema(), true),
                                null, null, input.metadata(), null);
                        var body = mapper.readTree(adapter.translateRequest(nativeMode ? input : fallback, null));
                        assertThat(body.toString()).doesNotContain("temperature").contains("512");
                        assertThat(body.has("tools")).isTrue();
                        if (!nativeMode) {
                            if (type == ResponseFormatType.JSON_SCHEMA) {
                                assertThat(body.toString()).containsOnlyOnce("Output schema").containsOnlyOnce("additionalProperties");
                                String path = adapter instanceof GoogleAdapter ? "/contents/0/role" :
                                        adapter instanceof AnthropicAdapter ? "/messages/0/role" : "/messages/1/role";
                                assertThat(body.at(path).asString()).isEqualTo("user");
                            }
                            assertThat(body.toString()).doesNotContain("responseMimeType", "output_config", "response_format");
                            continue;
                        }
                        var actual = switch (adapter.providerType()) {
                            case GOOGLE -> {
                                assertThat(body.at("/generationConfig/responseMimeType").asString()).isEqualTo("application/json");
                                yield body.at("/generationConfig/responseJsonSchema");
                            }
                            case ANTHROPIC -> {
                                assertThat(body.at("/output_config/format/type").asString()).isEqualTo("json_schema");
                                yield body.at("/output_config/format/schema");
                            }
                            default -> {
                                assertThat(body.at("/response_format/type").asString())
                                        .isEqualTo(type == ResponseFormatType.JSON_OBJECT ? "json_object" : "json_schema");
                                yield body.at("/response_format/json_schema/schema");
                            }
                        };
                        if (type == ResponseFormatType.JSON_SCHEMA) assertThat(actual).isEqualTo(mapper.readTree(schema));
                        else assertThat(actual.isMissingNode()).isTrue();
                    }
                }
            }
        }
    }
}
