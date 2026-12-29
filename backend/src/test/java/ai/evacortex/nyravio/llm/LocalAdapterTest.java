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

class LocalAdapterTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final LocalAdapter adapter =
            new LocalAdapter(objectMapper);

    @Test
    void providerTypeIsLocal() {
        assertThat(adapter.providerType())
                .isEqualTo(ProviderType.LOCAL);
    }

    @Test
    void resolveEndpointReturnsChatCompletionsPath() {
        assertThat(adapter.resolveEndpoint(testRoute(), null))
                .isEqualTo("/v1/chat/completions");
    }

    @Test
    void translateRequestMinimalNoStreamOptions() throws Exception {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "llama3",
                List.of(new MessageEntry(
                        LlmRole.USER, "Hello", null, null)),
                true, null, null, null, null, null,
                null, null, null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("model").asString())
                .isEqualTo("llama3");
        assertThat(node.get("stream").asBoolean()).isTrue();
        assertThat(node.has("stream_options")).isFalse();
        assertThat(node.get("messages")).hasSize(1);
        assertThat(node.get("messages").get(0).get("role").asString())
                .isEqualTo("user");
        assertThat(node.get("messages").get(0)
                .get("content").asString())
                .isEqualTo("Hello");
    }

    @Test
    void translateRequestPreservesSystemMessages() throws Exception {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "llama3",
                List.of(
                        new MessageEntry(LlmRole.SYSTEM,
                                "You are helpful", null, null),
                        new MessageEntry(LlmRole.SYSTEM,
                                "Be concise", null, null),
                        new MessageEntry(LlmRole.USER,
                                "Hello", null, null)),
                true, null, null, null, null, null,
                null, null, null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("messages")).hasSize(3);
        assertThat(node.get("messages").get(0).get("role").asString())
                .isEqualTo("system");
        assertThat(node.get("messages").get(0)
                .get("content").asString())
                .isEqualTo("You are helpful");
        assertThat(node.get("messages").get(1).get("role").asString())
                .isEqualTo("system");
        assertThat(node.get("messages").get(1)
                .get("content").asString())
                .isEqualTo("Be concise");
    }

    @Test
    void translateRequestWithTopKAndSamplingParams() throws Exception {
        SamplingParameters params = new SamplingParameters(
                0.8, 0.95, 50, 0.3, -0.1, 42L);
        ChatCompletionRequest request = new ChatCompletionRequest(
                "llama3",
                List.of(new MessageEntry(
                        LlmRole.USER, "Hi", null, null)),
                true, params, 1000, null, null, null,
                null, new RequestMetadata("owner", null, "test").withCapabilities(
                        java.util.Set.of(ai.evacortex.nyravio.model.ModelCapability.LOCAL_TOP_K)), null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("temperature").asDouble()).isEqualTo(0.8);
        assertThat(node.get("top_p").asDouble()).isEqualTo(0.95);
        assertThat(node.get("top_k").asInt()).isEqualTo(50);
        assertThat(node.get("frequency_penalty").asDouble())
                .isEqualTo(0.3);
        assertThat(node.get("presence_penalty").asDouble())
                .isEqualTo(-0.1);
        assertThat(node.get("seed").asLong()).isEqualTo(42L);
        assertThat(node.get("max_tokens").asInt()).isEqualTo(1000);
    }

    @Test
    void translateRequestWithTools() throws Exception {
        List<ToolDefinition> tools = List.of(
                new ToolDefinition("calculator", "Do math",
                        "{\"type\":\"object\",\"properties\":"
                                + "{\"expr\":{\"type\":\"string\"}}}"));
        ChatCompletionRequest request = new ChatCompletionRequest(
                "llama3",
                List.of(new MessageEntry(
                        LlmRole.USER, "2+2?", null, null)),
                true, null, null, tools, null, null,
                null, null, null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("tools")).hasSize(1);
        JsonNode tool = node.get("tools").get(0);
        assertThat(tool.get("type").asString()).isEqualTo("function");
        assertThat(tool.get("function").get("name").asString())
                .isEqualTo("calculator");
    }

    @Test
    void socketTimeoutRetainsItsTypeForTheDispatchWatchdog() {
        var stream = new java.io.InputStream() {
            @Override public int read() throws java.io.IOException {
                throw new java.net.SocketTimeoutException();
            }
        };
        StepVerifier.create(adapter.translateStream(testRoute(), stream))
                .expectError(java.net.SocketTimeoutException.class).verify();
    }

    @Test
    void translateStreamContentDeltas() {
        String sseData = sseLines(
                chunk("{\"choices\":[{\"delta\":"
                        + "{\"content\":\"Hello\"},\"index\":0}]}"),
                chunk("{\"choices\":[{\"delta\":"
                        + "{\"content\":\" world\"},\"index\":0}]}"),
                chunk("{\"choices\":[{\"delta\":{},"
                        + "\"finish_reason\":\"stop\","
                        + "\"index\":0}]}"),
                "data: [DONE]");

        StepVerifier.create(adapter.translateStream(
                        testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.ContentDelta("Hello"))
                .expectNext(new StreamEvent.ContentDelta(" world"))
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.STOP, null))
                .verifyComplete();
    }

    @Test
    void translateStreamToolCalls() {
        String sseData = sseLines(
                chunk("{\"choices\":[{\"delta\":"
                        + "{\"tool_calls\":[{\"index\":0,"
                        + "\"id\":\"call_1\","
                        + "\"type\":\"function\","
                        + "\"function\":{\"name\":\"calc\","
                        + "\"arguments\":\"\"}}]},"
                        + "\"index\":0}]}"),
                chunk("{\"choices\":[{\"delta\":"
                        + "{\"tool_calls\":[{\"index\":0,"
                        + "\"function\":{\"arguments\":"
                        + "\"{\\\"expr\\\"\"}}]},"
                        + "\"index\":0}]}"),
                chunk("{\"choices\":[{\"delta\":{},"
                        + "\"finish_reason\":\"tool_calls\","
                        + "\"index\":0}]}"),
                "data: [DONE]");

        StepVerifier.create(adapter.translateStream(
                        testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.ToolCallDelta(
                        0, "call_1", "calc", ""))
                .expectNext(new StreamEvent.ToolCallDelta(
                        0, null, null, "{\"expr\""))
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.TOOL_CALL, null))
                .verifyComplete();
    }

    @Test
    void usageRequiresStreamingAndExplicitEndpointSupport() {
        var metadata = new RequestMetadata("owner", null, "test").withCapabilities(
                java.util.Set.of(ai.evacortex.nyravio.model.ModelCapability.LOCAL_STREAM_USAGE));
        for (boolean streaming : List.of(true, false)) {
            var request = new ChatCompletionRequest("local", List.of(), streaming, null, null, null,
                    null, null, null, metadata, null);
            var body = objectMapper.readTree(adapter.translateRequest(request, testRoute()));
            assertThat(body.has("stream_options")).isEqualTo(streaming);
            if (streaming) assertThat(body.at("/stream_options/include_usage").asBoolean()).isTrue();
        }
    }

    @Test
    void finalUsageChunkWithNoChoicesPreservesUnknownCounts() {
        var response = sseLines(
                chunk("{\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}"),
                chunk("{\"choices\":[],\"usage\":{\"completion_tokens\":7}}"),
                "data: [DONE]");
        StepVerifier.create(adapter.translateStream(testRoute(), toStream(response)))
                .expectNext(new StreamEvent.UsageReport(null, 7, null, null, null))
                .expectNext(new StreamEvent.FinishEvent(FinishReason.STOP, null))
                .verifyComplete();
    }

    @Test
    void translateStreamUsageReport() {
        String sseData = sseLines(
                chunk("{\"choices\":[{\"delta\":"
                        + "{\"content\":\"Hi\"},\"index\":0}]}"),
                chunk("{\"choices\":[{\"delta\":{},"
                        + "\"finish_reason\":\"stop\","
                        + "\"index\":0}],"
                        + "\"usage\":{\"prompt_tokens\":50,"
                        + "\"completion_tokens\":10}}"),
                "data: [DONE]");

        StepVerifier.create(adapter.translateStream(
                        testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.ContentDelta("Hi"))
                .expectNext(new StreamEvent.UsageReport(
                        50, 10, null, null, null))
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.STOP, null))
                .verifyComplete();
    }

    @Test
    void translateStreamFinishReasonLength() {
        String sseData = sseLines(
                chunk("{\"choices\":[{\"delta\":{},"
                        + "\"finish_reason\":\"length\","
                        + "\"index\":0}]}"),
                "data: [DONE]");

        StepVerifier.create(adapter.translateStream(
                        testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.LENGTH, null))
                .verifyComplete();
    }

    @Test
    void translateStreamRejectsMalformedLines() {
        String sseData = sseLines(
                chunk("{\"choices\":[{\"delta\":"
                        + "{\"content\":\"OK\"},\"index\":0}]}"),
                "data: {broken",
                chunk("{\"choices\":[{\"delta\":{},"
                        + "\"finish_reason\":\"stop\","
                        + "\"index\":0}]}"),
                "data: [DONE]");

        StepVerifier.create(adapter.translateStream(
                        testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.ContentDelta("OK"))
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.ERROR, "Stream interrupted"))
                .verifyComplete();
    }

    @Test
    void translateStreamKeepsReasoningPrivate() {
        String sseData = sseLines(
                chunk("{\"choices\":[{\"delta\":"
                        + "{\"reasoning_content\":\"Let me think\"},"
                        + "\"index\":0}]}"),
                chunk("{\"choices\":[{\"delta\":"
                        + "{\"content\":\"Answer\"},"
                        + "\"index\":0}]}"),
                chunk("{\"choices\":[{\"delta\":{},"
                        + "\"finish_reason\":\"stop\","
                        + "\"index\":0}]}"),
                "data: [DONE]");

        StepVerifier.create(adapter.translateStream(
                        testRoute(), toStream(sseData)))
                .expectNext(StreamEvent.ProviderProgress.INSTANCE)
                .expectNext(new StreamEvent.ContentDelta("Answer"))
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.STOP, null))
                .verifyComplete();
    }

    @Test
    void translateStreamFinishReasonContentFilter() {
        String sseData = sseLines(
                chunk("{\"choices\":[{\"delta\":{},"
                        + "\"finish_reason\":\"content_filter\","
                        + "\"index\":0}]}"),
                "data: [DONE]");

        StepVerifier.create(adapter.translateStream(
                        testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.CONTENT_FILTER, null))
                .verifyComplete();
    }

    @Test
    void translateStreamHandlesEmptyChoices() {
        String sseData = sseLines(
                chunk("{\"choices\":[]}"),
                chunk("{\"choices\":[{\"delta\":"
                        + "{\"content\":\"Hi\"},\"index\":0}]}"),
                "data: [DONE]");

        StepVerifier.create(adapter.translateStream(
                        testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.ContentDelta("Hi"))
                .expectNextMatches(event -> event instanceof StreamEvent.FinishEvent finish
                        && finish.reason() == FinishReason.ERROR)
                .verifyComplete();
    }

    @Test
    void translateRequestDeveloperRoleMappedToSystem() throws Exception {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "llama3",
                List.of(
                        new MessageEntry(LlmRole.DEVELOPER,
                                "Dev instruction", null, null),
                        new MessageEntry(LlmRole.USER,
                                "Hello", null, null)),
                true, null, null, null, null, null,
                null, null, null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("messages")).hasSize(2);
        assertThat(node.get("messages").get(0).get("role").asString())
                .isEqualTo("system");
        assertThat(node.get("messages").get(0)
                .get("content").asString())
                .isEqualTo("Dev instruction");
    }

    private static ProviderRoute testRoute() {
        return new ProviderRoute(
                new ProviderConnection(
                        ProviderType.LOCAL, 0,
                        "http://localhost:11434", null,
                        AuthStrategy.NONE, true,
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
