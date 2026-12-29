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

class AnthropicAdapterTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AnthropicAdapter adapter =
            new AnthropicAdapter(objectMapper);

    @Test
    void providerTypeIsAnthropic() {
        assertThat(adapter.providerType())
                .isEqualTo(ProviderType.ANTHROPIC);
    }

    @Test
    void defaultHeadersIncludeAnthropicVersion() {
        assertThat(adapter.defaultHeaders())
                .containsEntry("anthropic-version", "2023-06-01");
    }

    @Test
    void resolveEndpointReturnsMessagesPath() {
        assertThat(adapter.resolveEndpoint(testRoute(), null))
                .isEqualTo("/v1/messages");
    }

    @Test
    void translateRequestMinimal() throws Exception {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "claude-3-opus-20240229",
                List.of(new MessageEntry(
                        LlmRole.USER, "Hello", null, null)),
                true, null, null, null, null, null, null, null, null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("model").asString())
                .isEqualTo("claude-3-opus-20240229");
        assertThat(node.get("stream").asBoolean()).isTrue();
        assertThat(node.get("max_tokens").asInt()).isEqualTo(4096);
        assertThat(node.get("messages")).hasSize(1);
        assertThat(node.get("messages").get(0).get("role").asString())
                .isEqualTo("user");
        assertThat(node.get("messages").get(0).get("content").asString())
                .isEqualTo("Hello");
        assertThat(node.has("system")).isFalse();
    }

    @Test
    void translateRequestConcatenatesSystemMessages() throws Exception {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "claude-3-opus-20240229",
                List.of(
                        new MessageEntry(LlmRole.SYSTEM,
                                "You are helpful", null, null),
                        new MessageEntry(LlmRole.SYSTEM,
                                "Use formal language", null, null),
                        new MessageEntry(LlmRole.SYSTEM,
                                "Knowledge base context", null, null),
                        new MessageEntry(LlmRole.USER,
                                "Hello", null, null)),
                true, null, null, null, null, null, null, null, null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("system").asString()).isEqualTo(
                "You are helpful\n\n"
                        + "Use formal language\n\n"
                        + "Knowledge base context");
        assertThat(node.get("messages")).hasSize(1);
        assertThat(node.get("messages").get(0).get("role").asString())
                .isEqualTo("user");
    }

    @Test
    void translateRequestWithSamplingParams() throws Exception {
        SamplingParameters params = new SamplingParameters(
                0.7, 0.9, 40, 0.5, -0.3, 42L);
        ChatCompletionRequest request = new ChatCompletionRequest(
                "claude-3-opus-20240229",
                List.of(new MessageEntry(
                        LlmRole.USER, "Hi", null, null)),
                true, params, 2000, null, null, null, null, null, null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("temperature").asDouble()).isEqualTo(0.7);
        assertThat(node.has("top_p")).isFalse();
        assertThat(node.get("top_k").asInt()).isEqualTo(40);
        assertThat(node.get("max_tokens").asInt()).isEqualTo(2000);
        assertThat(node.has("frequency_penalty")).isFalse();
        assertThat(node.has("presence_penalty")).isFalse();
        assertThat(node.has("seed")).isFalse();
    }

    @Test
    void translateRequestWithThinkingBudget() throws Exception {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "claude-3-opus-20240229",
                List.of(new MessageEntry(
                        LlmRole.USER, "Think hard", null, null)),
                true, null, 6000, null, null, 5000,
                null, null, null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("thinking").get("type").asString())
                .isEqualTo("enabled");
        assertThat(node.get("thinking").get("budget_tokens").asInt())
                .isEqualTo(5000);
    }

    @Test
    void translateRequestWithTools() throws Exception {
        List<ToolDefinition> tools = List.of(
                new ToolDefinition("get_weather", "Get weather info",
                        "{\"type\":\"object\",\"properties\":"
                                + "{\"location\":{\"type\":\"string\"}}}"));
        ChatCompletionRequest request = new ChatCompletionRequest(
                "claude-3-opus-20240229",
                List.of(new MessageEntry(
                        LlmRole.USER, "Weather?", null, null)),
                true, null, null, tools, null, null,
                null, null, null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("tools")).hasSize(1);
        JsonNode tool = node.get("tools").get(0);
        assertThat(tool.get("name").asString())
                .isEqualTo("get_weather");
        assertThat(tool.get("description").asString())
                .isEqualTo("Get weather info");
        assertThat(tool.get("input_schema").get("type").asString())
                .isEqualTo("object");
        assertThat(tool.has("type")).isFalse();
    }

    @Test
    void translateRequestToolResultMessage() throws Exception {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "claude-3-opus-20240229",
                List.of(
                        new MessageEntry(LlmRole.USER,
                                "Weather?", null, null),
                        new MessageEntry(LlmRole.ASSISTANT, null, null,
                                "[{\"type\":\"tool_use\","
                                        + "\"id\":\"call_1\","
                                        + "\"name\":\"get_weather\","
                                        + "\"input\":{\"location\":\"SF\"}"
                                        + "}]"),
                        new MessageEntry(LlmRole.TOOL,
                                "Sunny 72F", "call_1", null)),
                true, null, null, null, null, null,
                null, null, null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("messages")).hasSize(3);
        JsonNode toolResult = node.get("messages").get(2);
        assertThat(toolResult.get("role").asString())
                .isEqualTo("user");
        assertThat(toolResult.get("content").get(0)
                .get("type").asString())
                .isEqualTo("tool_result");
        assertThat(toolResult.get("content").get(0)
                .get("tool_use_id").asString())
                .isEqualTo("call_1");
        assertThat(toolResult.get("content").get(0)
                .get("content").asString())
                .isEqualTo("Sunny 72F");
    }

    @Test
    void translatesCanonicalParallelToolCallsToAnthropicBlocksAndGroupedResults()
            throws Exception {
        String serialized = ToolLoopOrchestrator.serializeToolCallsForHistory(
                List.of(
                        new AccumulatedToolCall(
                                0, "c1", "get_weather", "{\"city\":\"SF\"}"),
                        new AccumulatedToolCall(
                                1, "c2", "get_time", "{\"city\":\"SF\"}")));
        ChatCompletionRequest request = new ChatCompletionRequest(
                "claude-3-opus-20240229",
                List.of(
                        new MessageEntry(LlmRole.USER, "Weather and time?", null, null),
                        new MessageEntry(LlmRole.ASSISTANT, null, null, serialized),
                        new MessageEntry(LlmRole.TOOL, "Sunny", "c1", null),
                        new MessageEntry(LlmRole.TOOL, "Noon", "c2", null)),
                true, null, null, null, null, null,
                null, null, null);

        JsonNode messages = objectMapper.readTree(
                adapter.translateRequest(request, testRoute())).get("messages");
        assertThat(messages).hasSize(3);
        JsonNode uses = messages.get(1).get("content");
        JsonNode results = messages.get(2).get("content");
        assertThat(uses).hasSize(2);
        assertThat(uses.get(0).get("type").asString()).isEqualTo("tool_use");
        assertThat(uses.get(0).get("id").asString()).isEqualTo("c1");
        assertThat(uses.get(0).get("name").asString()).isEqualTo("get_weather");
        assertThat(uses.get(0).get("input").get("city").asString()).isEqualTo("SF");
        assertThat(uses.get(1).get("id").asString()).isEqualTo("c2");

        assertThat(messages.get(2).get("role").asString()).isEqualTo("user");
        assertThat(results).hasSize(2);
        assertThat(results.get(0).get("tool_use_id").asString()).isEqualTo("c1");
        assertThat(results.get(0).get("content").asString()).isEqualTo("Sunny");
        assertThat(results.get(1).get("tool_use_id").asString()).isEqualTo("c2");
        assertThat(results.get(1).get("content").asString()).isEqualTo("Noon");
    }

    @Test
    void noArgumentToolHistoryIsSerializedAsEmptyAnthropicInputObject() throws Exception {
        String calls = ToolLoopOrchestrator.serializeToolCallsForHistory(
                List.of(new AccumulatedToolCall(0, "call_0", "get_time", "")));
        ChatCompletionRequest request = new ChatCompletionRequest(
                "claude-3-opus-20240229",
                List.of(new MessageEntry(LlmRole.USER, "Time?", null, null),
                        new MessageEntry(LlmRole.ASSISTANT, null, null, calls),
                        new MessageEntry(LlmRole.TOOL, "Noon", "call_0", null)),
                true, null, null, null, null, null, null, null, null);
        JsonNode json = objectMapper.readTree(
                adapter.translateRequest(request, testRoute()));
        JsonNode input = json.get("messages").get(1).get("content").get(0)
                .get("input");
        assertThat(input.isObject()).isTrue();
        assertThat(input.isEmpty()).isTrue();
    }

    @Test
    void translateStreamContentDeltas() {
        String sseData = sseEvents(
                event("content_block_delta",
                        "{\"type\":\"content_block_delta\",\"index\":0,"
                                + "\"delta\":{\"type\":\"text_delta\","
                                + "\"text\":\"Hello\"}}"),
                event("content_block_delta",
                        "{\"type\":\"content_block_delta\",\"index\":0,"
                                + "\"delta\":{\"type\":\"text_delta\","
                                + "\"text\":\" world\"}}"),
                event("message_delta",
                        "{\"type\":\"message_delta\","
                                + "\"delta\":{\"stop_reason\":\"end_turn\"},"
                                + "\"usage\":{\"output_tokens\":20}}"));

        StepVerifier.create(adapter.translateStream(
                        testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.ContentDelta("Hello"))
                .expectNext(new StreamEvent.ContentDelta(" world"))
                .expectNext(new StreamEvent.UsageReport(
                        null, 20, null, null, null))
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.STOP, null))
                .verifyComplete();
    }

    @Test
    void translateStreamKeepsThinkingPrivate() {
        String sseData = sseEvents(
                event("content_block_delta",
                        "{\"type\":\"content_block_delta\",\"index\":0,"
                                + "\"delta\":{\"type\":\"thinking_delta\","
                                + "\"thinking\":\"Let me think\"}}"),
                event("content_block_delta",
                        "{\"type\":\"content_block_delta\",\"index\":1,"
                                + "\"delta\":{\"type\":\"text_delta\","
                                + "\"text\":\"Answer\"}}"),
                event("message_delta",
                        "{\"type\":\"message_delta\","
                                + "\"delta\":{\"stop_reason\":\"end_turn\"},"
                                + "\"usage\":{\"output_tokens\":15}}"));

        StepVerifier.create(adapter.translateStream(
                        testRoute(), toStream(sseData)))
                .expectNext(StreamEvent.ProviderProgress.INSTANCE)
                .expectNext(new StreamEvent.ContentDelta("Answer"))
                .expectNext(new StreamEvent.UsageReport(
                        null, 15, null, null, null))
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.STOP, null))
                .verifyComplete();
    }

    @Test
    void translateStreamToolCalls() {
        String sseData = sseEvents(
                event("content_block_start",
                        "{\"type\":\"content_block_start\",\"index\":0,"
                                + "\"content_block\":{\"type\":\"tool_use\","
                                + "\"id\":\"call_1\","
                                + "\"name\":\"get_weather\"}}"),
                event("content_block_delta",
                        "{\"type\":\"content_block_delta\",\"index\":0,"
                                + "\"delta\":{\"type\":\"input_json_delta\","
                                + "\"partial_json\":\"{\\\"loc\\\"\"}}"),
                event("message_delta",
                        "{\"type\":\"message_delta\","
                                + "\"delta\":{\"stop_reason\":\"tool_use\"},"
                                + "\"usage\":{\"output_tokens\":30}}"));

        StepVerifier.create(adapter.translateStream(
                        testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.ToolCallDelta(
                        0, "call_1", "get_weather", ""))
                .expectNext(new StreamEvent.ToolCallDelta(
                        0, null, null, "{\"loc\""))
                .expectNext(new StreamEvent.UsageReport(
                        null, 30, null, null, null))
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.TOOL_CALL, null))
                .verifyComplete();
    }

    @Test
    void translateStreamUsageFromMessageStart() {
        String sseData = sseEvents(
                event("message_start",
                        "{\"type\":\"message_start\","
                                + "\"message\":{\"usage\":"
                                + "{\"input_tokens\":100}}}"),
                event("content_block_delta",
                        "{\"type\":\"content_block_delta\",\"index\":0,"
                                + "\"delta\":{\"type\":\"text_delta\","
                                + "\"text\":\"Hi\"}}"),
                event("message_delta",
                        "{\"type\":\"message_delta\","
                                + "\"delta\":{\"stop_reason\":\"end_turn\"},"
                                + "\"usage\":{\"output_tokens\":5}}"));

        StepVerifier.create(adapter.translateStream(
                        testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.ContentDelta("Hi"))
                .expectNext(new StreamEvent.UsageReport(
                        100, 5, null, null, null))
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.STOP, null))
                .verifyComplete();
    }

    @Test
    void translateStreamCacheTokens() {
        String sseData = sseEvents(
                event("message_start",
                        "{\"type\":\"message_start\","
                                + "\"message\":{\"usage\":"
                                + "{\"input_tokens\":100,"
                                + "\"cache_read_input_tokens\":50,"
                                + "\"cache_creation_input_tokens\":30}}}"),
                event("message_delta",
                        "{\"type\":\"message_delta\","
                                + "\"delta\":{\"stop_reason\":\"end_turn\"},"
                                + "\"usage\":{\"output_tokens\":10}}"));

        StepVerifier.create(adapter.translateStream(
                        testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.UsageReport(
                        180, 10, null, 50, 30))
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.STOP, null))
                .verifyComplete();
    }

    @Test
    void contextExhaustionIsDistinctFromOutputTruncation() {
        String events = sseEvents(event("message_delta",
                "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"model_context_window_exceeded\"}}"));
        StepVerifier.create(adapter.translateStream(testRoute(), toStream(events)))
                .expectNext(StreamEvent.FinishEvent.failed(StreamEvent.Failure.CONTEXT_LIMIT))
                .verifyComplete();
    }

    @Test
    void translateStreamFinishReasonMaxTokens() {
        String sseData = sseEvents(
                event("message_delta",
                        "{\"type\":\"message_delta\","
                                + "\"delta\":{\"stop_reason\":"
                                + "\"max_tokens\"},"
                                + "\"usage\":{\"output_tokens\":4096}}"));

        StepVerifier.create(adapter.translateStream(
                        testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.UsageReport(
                        null, 4096, null, null, null))
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.LENGTH, null))
                .verifyComplete();
    }

    @Test
    void translateStreamFinishReasonToolUse() {
        String sseData = sseEvents(
                event("message_delta",
                        "{\"type\":\"message_delta\","
                                + "\"delta\":{\"stop_reason\":"
                                + "\"tool_use\"},"
                                + "\"usage\":{\"output_tokens\":50}}"));

        StepVerifier.create(adapter.translateStream(
                        testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.UsageReport(
                        null, 50, null, null, null))
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.TOOL_CALL, null))
                .verifyComplete();
    }

    @Test
    void translateStreamRejectsMalformedLines() {
        String sseData = sseEvents(
                event("content_block_delta",
                        "{\"type\":\"content_block_delta\",\"index\":0,"
                                + "\"delta\":{\"type\":\"text_delta\","
                                + "\"text\":\"Good\"}}"),
                "data: {broken json",
                event("message_delta",
                        "{\"type\":\"message_delta\","
                                + "\"delta\":{\"stop_reason\":\"end_turn\"},"
                                + "\"usage\":{\"output_tokens\":5}}"));

        StepVerifier.create(adapter.translateStream(
                        testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.ContentDelta("Good"))
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.ERROR, "Stream interrupted"))
                .verifyComplete();
    }

    @Test
    void translateStreamSkipsNonDataLines() {
        String sseData = sseEvents(
                ": comment line",
                "event: content_block_delta",
                event("content_block_delta",
                        "{\"type\":\"content_block_delta\",\"index\":0,"
                                + "\"delta\":{\"type\":\"text_delta\","
                                + "\"text\":\"Hi\"}}"),
                event("message_stop",
                        "{\"type\":\"message_stop\"}"));

        StepVerifier.create(adapter.translateStream(
                        testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.ContentDelta("Hi"))
                .expectNextMatches(event -> event instanceof StreamEvent.FinishEvent finish
                        && finish.reason() == FinishReason.ERROR)
                .verifyComplete();
    }

    @Test
    void translateRequestDeveloperMessagesConcatenatedIntoSystemField()
            throws Exception {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "claude-3-opus-20240229",
                List.of(
                        new MessageEntry(LlmRole.SYSTEM,
                                "System prompt", null, null),
                        new MessageEntry(LlmRole.DEVELOPER,
                                "Developer context", null, null),
                        new MessageEntry(LlmRole.USER,
                                "Hello", null, null)),
                true, null, null, null, null, null, null, null, null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("system").asString())
                .isEqualTo("System prompt\n\nDeveloper context");
        assertThat(node.get("messages")).hasSize(1);
        assertThat(node.get("messages").get(0).get("role").asString())
                .isEqualTo("user");
    }

    @Test
    void translateRequestDeveloperOnlyMessagesConcatenatedIntoSystemField()
            throws Exception {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "claude-3-opus-20240229",
                List.of(
                        new MessageEntry(LlmRole.DEVELOPER,
                                "Dev instruction 1", null, null),
                        new MessageEntry(LlmRole.DEVELOPER,
                                "Dev instruction 2", null, null),
                        new MessageEntry(LlmRole.USER,
                                "Hello", null, null)),
                true, null, null, null, null, null, null, null, null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("system").asString())
                .isEqualTo("Dev instruction 1\n\nDev instruction 2");
        assertThat(node.get("messages")).hasSize(1);
    }

    private static ProviderRoute testRoute() {
        return new ProviderRoute(
                new ProviderConnection(
                        ProviderType.ANTHROPIC, 0,
                        "https://api.anthropic.com", "sk-ant-test",
                        AuthStrategy.CUSTOM_HEADER, true,
                        null, null, null, null),
                "test-tenant", "corr-123");
    }

    private static String event(String eventType, String json) {
        return "event: " + eventType + "\ndata: " + json;
    }

    private static String sseEvents(String... entries) {
        StringBuilder sb = new StringBuilder();
        for (String entry : entries) {
            sb.append(entry).append("\n\n");
        }
        sb.append("event: message_stop\ndata: {\"type\":\"message_stop\"}\n\n");
        return sb.toString();
    }

    private static InputStream toStream(String data) {
        return new ByteArrayInputStream(
                data.getBytes(StandardCharsets.UTF_8));
    }
}
