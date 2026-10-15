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
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class SseEventSerializerTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final SseEventSerializer serializer = new SseEventSerializer(objectMapper);

    private static final String COMPLETION_ID = "test-123";
    private static final String MODEL = "gpt-4o";
    private static final long CREATED_AT = 1700000000L;

    @Test
    void serializesContentDelta() throws Exception {
        StreamEvent event = new StreamEvent.ContentDelta("Hello world");
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("id").asString()).isEqualTo("chatcmpl-test-123");
        assertThat(node.get("object").asString()).isEqualTo("chat.completion.chunk");
        assertThat(node.get("created").asLong()).isEqualTo(CREATED_AT);
        assertThat(node.get("model").asString()).isEqualTo(MODEL);
        assertThat(node.get("choices").get(0).get("delta").get("content").asString())
                .isEqualTo("Hello world");
        assertThat(node.get("choices").get(0).get("index").asInt()).isZero();
    }

    @Test
    void serializesThinkingDelta() throws Exception {
        StreamEvent event = new StreamEvent.ThinkingDelta("Let me think...");
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("choices").get(0).get("delta")
                .get("reasoning_content").asString())
                .isEqualTo("Let me think...");
        assertThat(node.get("choices").get(0).get("delta").has("content")).isFalse();
    }

    @Test
    void serializesStatusEvent() throws Exception {
        StreamEvent event = new StreamEvent.StatusEvent(
                "op-1", "Searching the web", "query: test", StatusPhase.IN_PROGRESS);
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("status").get("id").asString()).isEqualTo("op-1");
        assertThat(node.get("status").get("label").asString()).isEqualTo("Searching the web");
        assertThat(node.get("status").get("detail").asString()).isEqualTo("query: test");
        assertThat(node.get("status").get("phase").asString()).isEqualTo("in_progress");
        assertThat(node.get("choices")).isEmpty();
    }

    @Test
    void serializesStatusEventWithoutDetail() throws Exception {
        StreamEvent event = new StreamEvent.StatusEvent(
                "op-2", "Running code", null, StatusPhase.STARTED);
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("status").has("detail")).isFalse();
        assertThat(node.get("status").get("phase").asString()).isEqualTo("started");
    }

    @Test
    void serializesToolCallDelta() throws Exception {
        StreamEvent event = new StreamEvent.ToolCallDelta(
                0, "call_abc", "get_weather", "{\"location\":");
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        JsonNode tc = node.get("choices").get(0).get("delta")
                .get("tool_calls").get(0);
        assertThat(tc.get("id").asString()).isEqualTo("call_abc");
        assertThat(tc.get("type").asString()).isEqualTo("function");
        assertThat(tc.get("function").get("name").asString()).isEqualTo("get_weather");
        assertThat(tc.get("function").get("arguments").asString())
                .isEqualTo("{\"location\":");
    }

    @Test
    void serializesToolCallDeltaWithoutId() throws Exception {
        StreamEvent event = new StreamEvent.ToolCallDelta(
                0, null, null, "\"New York\"}");
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        JsonNode tc = node.get("choices").get(0).get("delta")
                .get("tool_calls").get(0);
        assertThat(tc.has("id")).isFalse();
        assertThat(tc.get("function").get("arguments").asString())
                .isEqualTo("\"New York\"}");
    }

    @Test
    void serializesCitationEvent() throws Exception {
        StreamEvent event = new StreamEvent.CitationEvent(
                "url", "Wikipedia", "https://en.wikipedia.org", "An excerpt");
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        JsonNode cite = node.get("choices").get(0).get("delta")
                .get("citations").get(0);
        assertThat(cite.get("source_type").asString()).isEqualTo("url");
        assertThat(cite.get("label").asString()).isEqualTo("Wikipedia");
        assertThat(cite.get("locator").asString()).isEqualTo("https://en.wikipedia.org");
        assertThat(cite.get("excerpt").asString()).isEqualTo("An excerpt");
    }

    @Test
    void serializesArtifactEvent() throws Exception {
        StreamEvent event = new StreamEvent.ArtifactEvent(
                "art-1", "code", "main.py", "python", "import os", "v1");
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("artifact").get("id").asString()).isEqualTo("art-1");
        assertThat(node.get("artifact").get("type").asString()).isEqualTo("code");
        assertThat(node.get("artifact").get("title").asString()).isEqualTo("main.py");
        assertThat(node.get("artifact").get("language").asString()).isEqualTo("python");
        assertThat(node.get("artifact").get("content_delta").asString()).isEqualTo("import os");
        assertThat(node.get("artifact").get("version").asString()).isEqualTo("v1");
    }

    @Test
    void serializesCodeResultEvent() throws Exception {
        StreamEvent event = new StreamEvent.CodeResultEvent(
                "output text", "", 0, List.of("file1.png"));
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("code_result").get("stdout").asString()).isEqualTo("output text");
        assertThat(node.get("code_result").get("stderr").asString()).isEmpty();
        assertThat(node.get("code_result").get("exit_code").asInt()).isZero();
        assertThat(node.get("code_result").get("output_files").get(0).asString())
                .isEqualTo("file1.png");
    }

    @Test
    void serializesUsageReport() throws Exception {
        StreamEvent event = new StreamEvent.UsageReport(1500, 200, 50, 800, null);
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("usage").get("prompt_tokens").asInt()).isEqualTo(1500);
        assertThat(node.get("usage").get("completion_tokens").asInt()).isEqualTo(200);
        assertThat(node.get("usage").get("reasoning_tokens").asInt()).isEqualTo(50);
        assertThat(node.get("usage").get("cache_read_tokens").asInt()).isEqualTo(800);
        assertThat(node.get("usage").has("cache_write_tokens")).isFalse();
        assertThat(node.get("choices")).isEmpty();
    }

    @Test
    void serializesFinishEventStop() throws Exception {
        StreamEvent event = new StreamEvent.FinishEvent(FinishReason.STOP, null);
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("choices").get(0).get("finish_reason").asString())
                .isEqualTo("stop");
        assertThat(node.get("choices").get(0).get("delta")).isEmpty();
    }

    @Test
    void serializesFinishEventToolCall() throws Exception {
        StreamEvent event = new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null);
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("choices").get(0).get("finish_reason").asString())
                .isEqualTo("tool_calls");
    }

    @Test
    void serializesFinishEventLength() throws Exception {
        StreamEvent event = new StreamEvent.FinishEvent(FinishReason.LENGTH, null);
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("choices").get(0).get("finish_reason").asString())
                .isEqualTo("length");
    }

    @Test
    void serializesFinishEventContentFilter() throws Exception {
        StreamEvent event = new StreamEvent.FinishEvent(
                FinishReason.CONTENT_FILTER, null);
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("choices").get(0).get("finish_reason").asString())
                .isEqualTo("content_filter");
    }

    @Test
    void serializesFinishEventErrorAsErrorFormat() throws Exception {
        StreamEvent event = new StreamEvent.FinishEvent(
                FinishReason.ERROR, "Provider timeout");
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.has("choices")).isFalse();
        assertThat(node.get("error").get("message").asString()).isEqualTo("Provider timeout");
        assertThat(node.get("error").get("type").asString()).isEqualTo("provider_error");
        assertThat(node.get("error").get("code").isNull()).isTrue();
    }

    @Test
    void serializesErrorWithNullMessage() throws Exception {
        String json = serializer.serializeError(null);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("error").get("message").asString())
                .isEqualTo("An unexpected error occurred");
    }

    @Test
    void serializesToolResultEvent() throws Exception {
        StreamEvent event = new StreamEvent.ToolResultEvent("call_abc", "result text");
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("tool_result").get("tool_call_id").asString())
                .isEqualTo("call_abc");
        assertThat(node.get("tool_result").get("content").asString())
                .isEqualTo("result text");
    }
}
