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

class GoogleAdapterTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final GoogleAdapter adapter =
            new GoogleAdapter(objectMapper);

    @Test
    void providerTypeIsGoogle() {
        assertThat(adapter.providerType())
                .isEqualTo(ProviderType.GOOGLE);
    }

    @Test
    void resolveEndpointIncludesModelInPath() {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "gemini-1.5-pro",
                List.of(new MessageEntry(
                        LlmRole.USER, "Hi", null, null)),
                true, null, null, null, null, null,
                null, null, null);

        assertThat(adapter.resolveEndpoint(testRoute(), request))
                .isEqualTo("/v1beta/models/gemini-1.5-pro"
                        + ":streamGenerateContent?alt=sse");
    }

    @Test
    void translateRequestMinimal() throws Exception {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "gemini-1.5-pro",
                List.of(new MessageEntry(
                        LlmRole.USER, "Hello", null, null)),
                true, null, null, null, null, null,
                null, null, null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("contents")).hasSize(1);
        assertThat(node.get("contents").get(0)
                .get("role").asString()).isEqualTo("user");
        assertThat(node.get("contents").get(0)
                .get("parts").get(0).get("text").asString())
                .isEqualTo("Hello");
        assertThat(node.has("systemInstruction")).isFalse();
        assertThat(node.has("generationConfig")).isFalse();
    }

    @Test
    void translateRequestConcatenatesSystemMessages() throws Exception {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "gemini-1.5-pro",
                List.of(
                        new MessageEntry(LlmRole.SYSTEM,
                                "You are helpful", null, null),
                        new MessageEntry(LlmRole.SYSTEM,
                                "Use formal language", null, null),
                        new MessageEntry(LlmRole.USER,
                                "Hello", null, null)),
                true, null, null, null, null, null,
                null, null, null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("systemInstruction")
                .get("parts").get(0).get("text").asString())
                .isEqualTo("You are helpful\n\nUse formal language");
        assertThat(node.get("contents")).hasSize(1);
    }

    @Test
    void translateRequestMapsAssistantToModelRole() throws Exception {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "gemini-1.5-pro",
                List.of(
                        new MessageEntry(LlmRole.USER,
                                "Hi", null, null),
                        new MessageEntry(LlmRole.ASSISTANT,
                                "Hello!", null, null),
                        new MessageEntry(LlmRole.USER,
                                "How are you?", null, null)),
                true, null, null, null, null, null,
                null, null, null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("contents")).hasSize(3);
        assertThat(node.get("contents").get(0)
                .get("role").asString()).isEqualTo("user");
        assertThat(node.get("contents").get(1)
                .get("role").asString()).isEqualTo("model");
        assertThat(node.get("contents").get(2)
                .get("role").asString()).isEqualTo("user");
    }

    @Test
    void translateRequestWithGenerationConfig() throws Exception {
        SamplingParameters params = new SamplingParameters(
                0.7, 0.9, 40, null, null, null);
        ChatCompletionRequest request = new ChatCompletionRequest(
                "gemini-1.5-pro",
                List.of(new MessageEntry(
                        LlmRole.USER, "Hi", null, null)),
                true, params, 2000, null, null, null,
                null, null, null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        JsonNode config = node.get("generationConfig");
        assertThat(config.get("temperature").asDouble())
                .isEqualTo(0.7);
        assertThat(config.get("topP").asDouble()).isEqualTo(0.9);
        assertThat(config.get("topK").asInt()).isEqualTo(40);
        assertThat(config.get("maxOutputTokens").asInt())
                .isEqualTo(2000);
    }

    @Test
    void translateRequestWithFunctionDeclarations() throws Exception {
        List<ToolDefinition> tools = List.of(
                new ToolDefinition("get_weather", "Get weather info",
                        "{\"type\":\"object\",\"properties\":"
                                + "{\"location\":{\"type\":\"string\"}}}"));
        ChatCompletionRequest request = new ChatCompletionRequest(
                "gemini-1.5-pro",
                List.of(new MessageEntry(
                        LlmRole.USER, "Weather?", null, null)),
                true, null, null, tools, null, null,
                null, null, null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        JsonNode decls = node.get("tools").get(0)
                .get("functionDeclarations");
        assertThat(decls).hasSize(1);
        assertThat(decls.get(0).get("name").asString())
                .isEqualTo("get_weather");
        assertThat(decls.get(0).get("description").asString())
                .isEqualTo("Get weather info");
        assertThat(decls.get(0).has("parameters")).isFalse();
        assertThat(decls.get(0).get("parametersJsonSchema")
                .get("type").asString())
                .isEqualTo("object");
    }

    @Test
    void translateRequestToolResultAsFunctionResponse()
            throws Exception {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "gemini-1.5-pro",
                List.of(
                        new MessageEntry(LlmRole.USER,
                                "Weather?", null, null),
                        new MessageEntry(LlmRole.ASSISTANT,
                                null, null,
                                "[{\"name\":\"get_weather\","
                                        + "\"args\":{\"location\":\"SF\"}}]"),
                        new MessageEntry(LlmRole.TOOL,
                                "Sunny 72F", "get_weather", null)),
                true, null, null, null, null, null,
                null, null, null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("contents")).hasSize(3);
        JsonNode toolResult = node.get("contents").get(2);
        assertThat(toolResult.get("role").asString())
                .isEqualTo("user");
        JsonNode fr = toolResult.get("parts").get(0)
                .get("functionResponse");
        assertThat(fr.get("name").asString())
                .isEqualTo("get_weather");
        assertThat(fr.get("response").get("content").asString())
                .isEqualTo("Sunny 72F");
    }

    @Test
    void translateStreamContentDeltas() {
        String sseData = sseLines(
                chunk("{\"candidates\":[{\"content\":"
                        + "{\"parts\":[{\"text\":\"Hello\"}],"
                        + "\"role\":\"model\"}}]}"),
                chunk("{\"candidates\":[{\"content\":"
                        + "{\"parts\":[{\"text\":\" world\"}],"
                        + "\"role\":\"model\"},"
                        + "\"finishReason\":\"STOP\"}],"
                        + "\"usageMetadata\":"
                        + "{\"promptTokenCount\":10,"
                        + "\"candidatesTokenCount\":5}}"));

        StepVerifier.create(adapter.translateStream(
                        testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.ContentDelta("Hello"))
                .expectNext(new StreamEvent.ContentDelta(" world"))
                .expectNext(new StreamEvent.UsageReport(
                        10, 5, null, null, null))
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.STOP, null))
                .verifyComplete();
    }

    @Test
    void translateStreamFunctionCall() {
        String sseData = sseLines(
                chunk("{\"candidates\":[{\"content\":"
                        + "{\"parts\":[{\"functionCall\":"
                        + "{\"name\":\"get_weather\","
                        + "\"args\":{\"location\":\"SF\"}}}],"
                        + "\"role\":\"model\"},"
                        + "\"finishReason\":\"STOP\"}]}"));

        StepVerifier.create(adapter.translateStream(
                        testRoute(), toStream(sseData)))
                .assertNext(event -> {
                    assertThat(event).isInstanceOf(StreamEvent.ToolCallDelta.class);
                    var call = (StreamEvent.ToolCallDelta) event;
                    assertThat(call.index()).isZero();
                    assertThat(call.toolCallId())
                            .matches("google_call_[a-f0-9]{32}_0");
                    assertThat(call.name()).isEqualTo("get_weather");
                    assertThat(call.argumentFragment())
                            .isEqualTo("{\"location\":\"SF\"}");
                })
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.TOOL_CALL, null))
                .verifyComplete();
    }

    @Test
    void geminiToolCallsHaveStableUniqueIdentifiersAcrossChunks() {
        String sseData = sseLines(
                chunk("{\"candidates\":[{\"content\":{\"parts\":["
                        + "{\"functionCall\":{\"name\":\"get_weather\",\"args\":{\"city\":\"SF\"}}}]}}]}"),
                chunk("{\"candidates\":[{\"content\":{\"parts\":["
                        + "{\"functionCall\":{\"name\":\"get_time\",\"args\":{\"city\":\"SF\"}}}]},"
                        + "\"finishReason\":\"STOP\"}]}"));
        ToolCallAccumulator accumulator = new ToolCallAccumulator(4);
        List<StreamEvent> events = adapter.translateStream(
                testRoute(), toStream(sseData))
                .doOnNext(accumulator::observe)
                .collectList().block();

        List<StreamEvent.ToolCallDelta> calls = events.stream()
                .filter(StreamEvent.ToolCallDelta.class::isInstance)
                .map(StreamEvent.ToolCallDelta.class::cast).toList();
        assertThat(calls).hasSize(2);
        assertThat(calls.get(0).toolCallId())
                .matches("google_call_[a-f0-9]{32}_0");
        assertThat(calls.get(1).toolCallId())
                .matches("google_call_[a-f0-9]{32}_1");
        assertThat(calls.get(0).toolCallId().substring(0, 44))
                .isEqualTo(calls.get(1).toolCallId().substring(0, 44));
        assertThat(calls.get(0).name()).isEqualTo("get_weather");
        assertThat(calls.get(1).name()).isEqualTo("get_time");
        assertThat(accumulator.hasMalformedToolCalls()).isFalse();
        assertThat(accumulator.getAccumulatedCalls()).hasSize(2);
    }

    @Test
    void finishReasonInSeparateSseFrameStillTriggersToolLoop() {
        String sseData = sseLines(
                chunk("{\"candidates\":[{\"content\":{\"parts\":["
                        + "{\"functionCall\":{\"name\":\"get_weather\","
                        + "\"args\":{\"location\":\"SF\"}}}]}}]}"),
                chunk("{\"candidates\":[{\"finishReason\":\"STOP\"}]}"));

        List<StreamEvent> events = adapter.translateStream(
                testRoute(), toStream(sseData)).collectList().block();

        assertThat(events).hasSize(2);
        assertThat(events.get(0)).isInstanceOf(StreamEvent.ToolCallDelta.class);
        assertThat(((StreamEvent.ToolCallDelta) events.get(0)).name())
                .isEqualTo("get_weather");
        assertThat(events.get(1)).isEqualTo(
                new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null));
    }

    @Test
    void separateGeminiIterationsCannotReuseToolIds() {
        String sseData = sseLines(chunk(
                "{\"candidates\":[{\"content\":{\"parts\":[{\"functionCall\":"
                        + "{\"name\":\"get_time\",\"args\":{}}}]},\"finishReason\":\"STOP\"}]}"));
        String first = adapter.translateStream(testRoute(), toStream(sseData))
                .filter(StreamEvent.ToolCallDelta.class::isInstance)
                .map(event -> ((StreamEvent.ToolCallDelta) event).toolCallId())
                .blockFirst();
        String second = adapter.translateStream(testRoute(), toStream(sseData))
                .filter(StreamEvent.ToolCallDelta.class::isInstance)
                .map(event -> ((StreamEvent.ToolCallDelta) event).toolCallId())
                .blockFirst();
        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void translatesToolLoopOpenAiHistoryBackIntoGeminiCallsAndResponses()
            throws Exception {
        String serialized = ToolLoopOrchestrator.serializeToolCallsForHistory(
                List.of(new AccumulatedToolCall(0, "google_call_0",
                        "get_weather", "{\"location\":\"SF\"}")));
        ChatCompletionRequest request = new ChatCompletionRequest(
                "gemini-1.5-pro",
                List.of(
                        new MessageEntry(LlmRole.USER,
                                "Weather?", null, null),
                        new MessageEntry(LlmRole.ASSISTANT,
                                null, null, serialized),
                        new MessageEntry(LlmRole.TOOL,
                                "Sunny 72F", "google_call_0", null)),
                true, null, null, null, null, null, null, null, null);
        JsonNode json = objectMapper.readTree(
                adapter.translateRequest(request, testRoute()));
        JsonNode call = json.get("contents").get(1).get("parts").get(0)
                .get("functionCall");
        JsonNode response = json.get("contents").get(2).get("parts").get(0)
                .get("functionResponse");

        assertThat(call.get("name").asString()).isEqualTo("get_weather");
        assertThat(call.get("args").get("location").asString()).isEqualTo("SF");
        assertThat(response.get("name").asString()).isEqualTo("get_weather");
        assertThat(response.get("response").get("content").asString())
                .isEqualTo("Sunny 72F");
    }

    @Test
    void noArgumentToolHistoryIsSerializedAsEmptyGeminiArgsObject() throws Exception {
        String calls = ToolLoopOrchestrator.serializeToolCallsForHistory(
                List.of(new AccumulatedToolCall(
                        0, "google_call_0", "get_time", "")));
        ChatCompletionRequest request = new ChatCompletionRequest(
                "gemini-1.5-pro",
                List.of(new MessageEntry(LlmRole.USER, "Time?", null, null),
                        new MessageEntry(LlmRole.ASSISTANT, null, null, calls),
                        new MessageEntry(LlmRole.TOOL, "Noon", "google_call_0", null)),
                true, null, null, null, null, null, null, null, null);
        JsonNode json = objectMapper.readTree(
                adapter.translateRequest(request, testRoute()));
        JsonNode call = json.get("contents").get(1).get("parts").get(0)
                .get("functionCall");
        assertThat(call.get("name").asString()).isEqualTo("get_time");
        assertThat(call.get("args").isObject()).isTrue();
        assertThat(call.get("args").isEmpty()).isTrue();
    }

    @Test
    void parallelToolResponsesShareSingleGeminiUserMessage() throws Exception {
        String calls = ToolLoopOrchestrator.serializeToolCallsForHistory(
                List.of(new AccumulatedToolCall(0, "call-weather", "weather", "{}"),
                        new AccumulatedToolCall(1, "call-clock", "clock", "{}")));
        ChatCompletionRequest request = new ChatCompletionRequest(
                "gemini-1.5-pro",
                List.of(new MessageEntry(LlmRole.USER, "Weather and time?", null, null),
                        new MessageEntry(LlmRole.ASSISTANT, null, null, calls),
                        new MessageEntry(LlmRole.TOOL, "Sunny", "call-weather", null),
                        new MessageEntry(LlmRole.TOOL, "Noon", "call-clock", null)),
                true, null, null, null, null, null, null, null, null);

        JsonNode contents = objectMapper.readTree(
                adapter.translateRequest(request, testRoute())).get("contents");
        assertThat(contents).hasSize(3);
        assertThat(contents.get(1).get("role").asString()).isEqualTo("model");
        assertThat(contents.get(2).get("role").asString()).isEqualTo("user");
        JsonNode parts = contents.get(2).get("parts");
        assertThat(parts).hasSize(2);
        assertThat(parts.get(0).get("functionResponse").get("name").asString())
                .isEqualTo("weather");
        assertThat(parts.get(0).get("functionResponse").get("response")
                .get("content").asString()).isEqualTo("Sunny");
        assertThat(parts.get(1).get("functionResponse").get("name").asString())
                .isEqualTo("clock");
        assertThat(parts.get(1).get("functionResponse").get("response")
                .get("content").asString()).isEqualTo("Noon");
    }

    @Test
    void separateGeminiToolIterationsDoNotShareFunctionResponseGroups()
            throws Exception {
        String first = ToolLoopOrchestrator.serializeToolCallsForHistory(
                List.of(new AccumulatedToolCall(0, "call-a", "first", "{}")));
        String second = ToolLoopOrchestrator.serializeToolCallsForHistory(
                List.of(new AccumulatedToolCall(0, "call-b", "second", "{}")));
        ChatCompletionRequest request = new ChatCompletionRequest(
                "gemini-1.5-pro",
                List.of(new MessageEntry(LlmRole.USER, "Initial", null, null),
                        new MessageEntry(LlmRole.ASSISTANT, null, null, first),
                        new MessageEntry(LlmRole.TOOL, "Result A", "call-a", null),
                        new MessageEntry(LlmRole.ASSISTANT, "Acknowledged", null, null),
                        new MessageEntry(LlmRole.USER, "Next", null, null),
                        new MessageEntry(LlmRole.ASSISTANT, null, null, second),
                        new MessageEntry(LlmRole.TOOL, "Result B", "call-b", null)),
                true, null, null, null, null, null, null, null, null);

        JsonNode contents = objectMapper.readTree(
                adapter.translateRequest(request, testRoute())).get("contents");
        assertThat(contents).hasSize(7);
        assertThat(contents.get(2).get("parts")).hasSize(1);
        assertThat(contents.get(2).get("parts").get(0)
                .get("functionResponse").get("name").asString()).isEqualTo("first");
        assertThat(contents.get(6).get("parts")).hasSize(1);
        assertThat(contents.get(6).get("parts").get(0)
                .get("functionResponse").get("name").asString()).isEqualTo("second");
    }

    @Test
    void translateStreamFinishReasonMaxTokens() {
        String sseData = sseLines(
                chunk("{\"candidates\":[{\"content\":"
                        + "{\"parts\":[{\"text\":\"Cut\"}],"
                        + "\"role\":\"model\"},"
                        + "\"finishReason\":\"MAX_TOKENS\"}]}"));

        StepVerifier.create(adapter.translateStream(
                        testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.ContentDelta("Cut"))
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.LENGTH, null))
                .verifyComplete();
    }

    @Test
    void translateStreamFinishReasonSafety() {
        String sseData = sseLines(
                chunk("{\"candidates\":[{"
                        + "\"finishReason\":\"SAFETY\"}]}"));

        StepVerifier.create(adapter.translateStream(
                        testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.CONTENT_FILTER, null))
                .verifyComplete();
    }

    @Test
    void translateStreamCacheTokens() {
        String sseData = sseLines(
                chunk("{\"candidates\":[{\"content\":"
                        + "{\"parts\":[{\"text\":\"Hi\"}],"
                        + "\"role\":\"model\"},"
                        + "\"finishReason\":\"STOP\"}],"
                        + "\"usageMetadata\":"
                        + "{\"promptTokenCount\":50,"
                        + "\"candidatesTokenCount\":3,"
                        + "\"cachedContentTokenCount\":20}}"));

        StepVerifier.create(adapter.translateStream(
                        testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.ContentDelta("Hi"))
                .expectNext(new StreamEvent.UsageReport(
                        50, 3, null, 20, null))
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.STOP, null))
                .verifyComplete();
    }

    @Test
    void translateStreamRejectsMalformedLines() {
        String sseData = sseLines(
                chunk("{\"candidates\":[{\"content\":"
                        + "{\"parts\":[{\"text\":\"Good\"}],"
                        + "\"role\":\"model\"}}]}"),
                "data: {broken json",
                chunk("{\"candidates\":[{"
                        + "\"finishReason\":\"STOP\"}]}"));

        StepVerifier.create(adapter.translateStream(
                        testRoute(), toStream(sseData)))
                .expectNext(new StreamEvent.ContentDelta("Good"))
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.ERROR, "Stream interrupted"))
                .verifyComplete();
    }

    @Test
    void translateRequestDeveloperMessagesConcatenatedIntoSystemInstruction()
            throws Exception {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "gemini-1.5-pro",
                List.of(
                        new MessageEntry(LlmRole.SYSTEM,
                                "System prompt", null, null),
                        new MessageEntry(LlmRole.DEVELOPER,
                                "Developer context", null, null),
                        new MessageEntry(LlmRole.USER,
                                "Hello", null, null)),
                true, null, null, null, null, null,
                null, null, null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("systemInstruction")
                .get("parts").get(0).get("text").asString())
                .isEqualTo("System prompt\n\nDeveloper context");
        assertThat(node.get("contents")).hasSize(1);
        assertThat(node.get("contents").get(0)
                .get("role").asString()).isEqualTo("user");
    }

    @Test
    void translateRequestDeveloperOnlyMessagesInSystemInstruction()
            throws Exception {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "gemini-1.5-pro",
                List.of(
                        new MessageEntry(LlmRole.DEVELOPER,
                                "Dev instruction", null, null),
                        new MessageEntry(LlmRole.USER,
                                "Hello", null, null)),
                true, null, null, null, null, null,
                null, null, null);

        String json = adapter.translateRequest(request, testRoute());
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("systemInstruction")
                .get("parts").get(0).get("text").asString())
                .isEqualTo("Dev instruction");
        assertThat(node.get("contents")).hasSize(1);
    }

    private static ProviderRoute testRoute() {
        return new ProviderRoute(
                new ProviderConnection(
                        ProviderType.GOOGLE, 0,
                        "https://generativelanguage.googleapis.com",
                        "AIza-test",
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
