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

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class OpenAiAdapterTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final OpenAiAdapter adapter = new OpenAiAdapter(objectMapper);

    @Test
    void providerTypeIsOpenAiCompatible() {
        assertThat(adapter.providerType()).isEqualTo(ProviderType.OPENAI_COMPATIBLE);
    }

    @Test
    void resolveEndpointReturnsCorrectPath() {
        ProviderRoute route = testRoute();
        assertThat(adapter.resolveEndpoint(route, null))
                .isEqualTo("/v1/chat/completions");
    }

    @Test
    void translateRequestMinimal() throws Exception {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "gpt-4o",
                List.of(new MessageEntry(LlmRole.USER, "Hello", null, null)),
                true, null, null, null, null, null, null, null, null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("model").asString()).isEqualTo("gpt-4o");
        assertThat(node.get("stream").asBoolean()).isTrue();
        assertThat(node.get("stream_options").get("include_usage").asBoolean())
                .isTrue();
        assertThat(node.get("messages")).hasSize(1);
        assertThat(node.get("messages").get(0).get("role").asString())
                .isEqualTo("user");
        assertThat(node.get("messages").get(0).get("content").asString())
                .isEqualTo("Hello");
    }

    @Test
    void translateRequestWithSamplingParams() throws Exception {
        SamplingParameters params = new SamplingParameters(
                0.7, 0.9, null, 0.5, -0.3, 42L);
        ChatCompletionRequest request = new ChatCompletionRequest(
                "gpt-4o",
                List.of(new MessageEntry(LlmRole.USER, "Hi", null, null)),
                true, params, 1000, null, null, null, null, null, null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("temperature").asDouble()).isEqualTo(0.7);
        assertThat(node.get("top_p").asDouble()).isEqualTo(0.9);
        assertThat(node.get("frequency_penalty").asDouble()).isEqualTo(0.5);
        assertThat(node.get("presence_penalty").asDouble()).isEqualTo(-0.3);
        assertThat(node.get("seed").asLong()).isEqualTo(42L);
        assertThat(node.get("max_completion_tokens").asInt()).isEqualTo(1000);
    }

    @Test
    void translateRequestPreservesMultipleSystemMessages() throws Exception {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "gpt-4o",
                List.of(
                        new MessageEntry(LlmRole.SYSTEM, "You are helpful", null, null),
                        new MessageEntry(LlmRole.SYSTEM, "Use formal language", null, null),
                        new MessageEntry(LlmRole.SYSTEM, "Knowledge base context", null, null),
                        new MessageEntry(LlmRole.USER, "Hello", null, null)),
                true, null, null, null, null, null, null, null, null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("messages")).hasSize(4);
        assertThat(node.get("messages").get(0).get("role").asString()).isEqualTo("system");
        assertThat(node.get("messages").get(0).get("content").asString())
                .isEqualTo("You are helpful");
        assertThat(node.get("messages").get(1).get("role").asString()).isEqualTo("system");
        assertThat(node.get("messages").get(1).get("content").asString())
                .isEqualTo("Use formal language");
        assertThat(node.get("messages").get(2).get("role").asString()).isEqualTo("system");
        assertThat(node.get("messages").get(2).get("content").asString())
                .isEqualTo("Knowledge base context");
    }

    @Test
    void translateRequestWithTools() throws Exception {
        List<ToolDefinition> tools = List.of(
                new ToolDefinition("get_weather", "Get weather info",
                        "{\"type\":\"object\",\"properties\":{\"location\":{\"type\":\"string\"}}}"));
        ChatCompletionRequest request = new ChatCompletionRequest(
                "gpt-4o",
                List.of(new MessageEntry(LlmRole.USER, "Weather?", null, null)),
                true, null, null, tools, null, null, null, null, null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("tools")).hasSize(1);
        JsonNode tool = node.get("tools").get(0);
        assertThat(tool.get("type").asString()).isEqualTo("function");
        assertThat(tool.get("function").get("name").asString()).isEqualTo("get_weather");
        assertThat(tool.get("function").get("description").asString())
                .isEqualTo("Get weather info");
        assertThat(tool.get("function").get("parameters").get("type").asString())
                .isEqualTo("object");
    }

    @Test
    void translateStreamContentDeltas() {
        String sseData = sseLines(
                chunk("{\"choices\":[{\"delta\":{\"content\":\"Hello\"},\"index\":0}]}"),
                chunk("{\"choices\":[{\"delta\":{\"content\":\" world\"},\"index\":0}]}"),
                chunk("{\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\",\"index\":0}]}"),
                "data: [DONE]");

        StepVerifier.create(adapter.translateStream(testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.ContentDelta("Hello"))
                .expectNext(new StreamEvent.ContentDelta(" world"))
                .expectNext(new StreamEvent.FinishEvent(FinishReason.STOP, null))
                .verifyComplete();
    }

    @Test
    void translateStreamKeepsThinkingPrivate() {
        String sseData = sseLines(
                chunk("{\"choices\":[{\"delta\":{\"reasoning_content\":\"Let me think\"},\"index\":0}]}"),
                chunk("{\"choices\":[{\"delta\":{\"content\":\"Answer\"},\"index\":0}]}"),
                chunk("{\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\",\"index\":0}]}"),
                "data: [DONE]");

        StepVerifier.create(adapter.translateStream(testRoute(), toStream(sseData)))
                .expectNext(StreamEvent.ProviderProgress.INSTANCE)
                .expectNext(new StreamEvent.ContentDelta("Answer"))
                .expectNext(new StreamEvent.FinishEvent(FinishReason.STOP, null))
                .verifyComplete();
    }

    @Test
    void translateStreamToolCalls() {
        String sseData = sseLines(
                chunk("{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_1\",\"type\":\"function\",\"function\":{\"name\":\"get_weather\",\"arguments\":\"\"}}]},\"index\":0}]}"),
                chunk("{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"{\\\"loc\\\"\"}}]},\"index\":0}]}"),
                chunk("{\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\",\"index\":0}]}"),
                "data: [DONE]");

        StepVerifier.create(adapter.translateStream(testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.ToolCallDelta(0, "call_1", "get_weather", ""))
                .expectNext(new StreamEvent.ToolCallDelta(0, null, null, "{\"loc\""))
                .expectNext(new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null))
                .verifyComplete();
    }

    @Test
    void translateStreamUsageReport() {
        String sseData = sseLines(
                chunk("{\"choices\":[{\"delta\":{\"content\":\"Hi\"},\"index\":0}]}"),
                chunk("{\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\",\"index\":0}],\"usage\":{\"prompt_tokens\":100,\"completion_tokens\":20}}"),
                "data: [DONE]");

        StepVerifier.create(adapter.translateStream(testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.ContentDelta("Hi"))
                .expectNext(new StreamEvent.UsageReport(100, 20, null, null, null))
                .expectNext(new StreamEvent.FinishEvent(FinishReason.STOP, null))
                .verifyComplete();
    }

    @Test
    void translateStreamRejectsMalformedLines() {
        String sseData = sseLines(
                chunk("{\"choices\":[{\"delta\":{\"content\":\"Good\"},\"index\":0}]}"),
                "data: {broken json",
                chunk("{\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\",\"index\":0}]}"),
                "data: [DONE]");

        StepVerifier.create(adapter.translateStream(testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.ContentDelta("Good"))
                .expectNext(new StreamEvent.FinishEvent(FinishReason.ERROR, "Stream interrupted"))
                .verifyComplete();
    }

    @Test
    void translateStreamSkipsNonDataLines() {
        String sseData = sseLines(
                ": comment line",
                "event: something",
                chunk("{\"choices\":[{\"delta\":{\"content\":\"Hi\"},\"index\":0}]}"),
                "data: [DONE]");

        StepVerifier.create(adapter.translateStream(testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.ContentDelta("Hi"))
                .expectNextMatches(event -> event instanceof StreamEvent.FinishEvent finish
                        && finish.reason() == FinishReason.ERROR)
                .verifyComplete();
    }

    @Test
    void translateStreamHandlesEmptyChoicesGracefully() {
        String sseData = sseLines(
                chunk("{\"choices\":[]}"),
                chunk("{\"choices\":[{\"delta\":{\"content\":\"OK\"},\"index\":0}]}"),
                "data: [DONE]");

        StepVerifier.create(adapter.translateStream(testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.ContentDelta("OK"))
                .expectNextMatches(event -> event instanceof StreamEvent.FinishEvent finish
                        && finish.reason() == FinishReason.ERROR)
                .verifyComplete();
    }

    @Test
    void translateStreamFinishReasonLengthMapped() {
        String sseData = sseLines(
                chunk("{\"choices\":[{\"delta\":{},\"finish_reason\":\"length\",\"index\":0}]}"),
                "data: [DONE]");

        StepVerifier.create(adapter.translateStream(testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.FinishEvent(FinishReason.LENGTH, null))
                .verifyComplete();
    }

    @Test
    void translateStreamFinishReasonContentFilter() {
        String sseData = sseLines(
                chunk("{\"choices\":[{\"delta\":{},\"finish_reason\":\"content_filter\",\"index\":0}]}"),
                "data: [DONE]");

        StepVerifier.create(adapter.translateStream(testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.FinishEvent(FinishReason.CONTENT_FILTER, null))
                .verifyComplete();
    }

    @Test
    void translateRequestDeveloperRoleMappedToSystem() throws Exception {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "o1-preview",
                List.of(
                        new MessageEntry(LlmRole.DEVELOPER,
                                "Dev instruction", null, null),
                        new MessageEntry(LlmRole.USER,
                                "Hello", null, null)),
                true, null, null, null, null, null, null, null, null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("messages")).hasSize(2);
        assertThat(node.get("messages").get(0).get("role").asString())
                .isEqualTo("system");
        assertThat(node.get("messages").get(0).get("content").asString())
                .isEqualTo("Dev instruction");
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

    private static String chunk(String json) {
        return "data: " + json;
    }

    private static String sseLines(String... lines) {
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            sb.append(line).append("\n\n");
        }
        return sb.toString();
    }

    private static InputStream toStream(String data) {
        return new ByteArrayInputStream(
                data.getBytes(StandardCharsets.UTF_8));
    }
}
