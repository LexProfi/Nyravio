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
    void announcesTheEffectiveWindowOfTheAuthorizedDispatch() {
        var policy = org.mockito.Mockito.mock(ai.evacortex.nyravio.model.ModelCapacity.class);
        org.mockito.Mockito.when(policy.effectiveWindow(128000)).thenReturn(64000);
        var writer = new SseEventSerializer(objectMapper, policy);
        for (String window : List.of("128000", "")) {
            var request = new ChatCompletionRequest("base", List.of(), true, null, null, null, null, null,
                    null, null, java.util.Map.of(PipelineRequestKeys.RESOLVED_MODEL_ID, "registered",
                            PipelineRequestKeys.DISPATCH_CONTEXT_WINDOW, window));
            var node = objectMapper.readTree(writer.serialize(new StreamEvent.ValidatedAuxEvent(request),
                    COMPLETION_ID, MODEL, CREATED_AT));
            assertThat(node.get("resolved_model_id").stringValue()).isEqualTo("registered");
            if (window.isEmpty()) assertThat(node.get("effective_window").isNull()).isTrue();
            else assertThat(node.get("effective_window").intValue()).isEqualTo(64000);
        }
    }

    @Test
    void firstOutputAndIdleTimeoutsAreDistinctAndDoNotReflectProviderData() {
        for (String detail : List.of("Provider first response timed out", "Provider stream idle timeout")) {
            String json = serializer.serialize(new StreamEvent.FinishEvent(FinishReason.ERROR, detail),
                    COMPLETION_ID, MODEL, CREATED_AT);
            assertThat(json).contains(detail.contains("first") ? "waiting for the model" : "stopped sending data");
            String unsafe = serializer.serialize(new StreamEvent.FinishEvent(FinishReason.ERROR, detail + " token"),
                    COMPLETION_ID, MODEL, CREATED_AT);
            assertThat(unsafe).doesNotContain("token").contains("Model provider response failed");
        }
    }

    @Test
    void exposesOnlyTheValidatedRegistrationAlongsideTheRequestedModel() {
        var request = new ChatCompletionRequest("shared-base", List.of(), true,
                null, null, null, null, null, null, null,
                java.util.Map.of(PipelineRequestKeys.RESOLVED_MODEL_ID, "authorized-id",
                        "internal", "not-for-clients"));
        var event = new StreamEvent.ValidatedAuxEvent(request);
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        assertThat(json).isNotNull().doesNotContain("shared-base", "not-for-clients");
        var node = objectMapper.readTree(json);
        assertThat(node.get("resolved_model_id").stringValue()).isEqualTo("authorized-id");
        assertThat(node.get("model").stringValue()).isEqualTo(MODEL);
        assertThat(node.get("choices").isEmpty()).isTrue();
        assertThat(serializer.serialize(new StreamEvent.ValidatedAuxEvent(
                request.auxiliaryFields(), List.of()), COMPLETION_ID, MODEL, CREATED_AT)).isNull();
    }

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
        assertThat(node.get("error").get("message").asString()).isEqualTo("Model provider response failed");
        assertThat(node.get("error").get("type").asString()).isEqualTo("provider_error");
        assertThat(node.get("error").get("code").isNull()).isTrue();
    }

    @Test
    void providerFailureDetailsNeverReachPublicSse() throws Exception {
        for (String prefix : new String[]{"Authentication failed — ", "Access denied ", "Rate limit exceeded "}) {
            assertThat(serializer.serialize(new StreamEvent.FinishEvent(FinishReason.ERROR, prefix + "SENSITIVE"),
                    COMPLETION_ID, MODEL, CREATED_AT)).doesNotContain("SENSITIVE");
        }
        String secret = "jdbc://internal-db?password=DO_NOT_LEAK";
        String json = serializer.serialize(new StreamEvent.FinishEvent(
                FinishReason.ERROR, secret), COMPLETION_ID, MODEL, CREATED_AT);
        assertThat(json).doesNotContain("DO_NOT_LEAK");
        assertThat(json).doesNotContain("internal-db");
        JsonNode response = objectMapper.readTree(json);
        assertThat(response.get("error").get("message").asString())
                .isEqualTo("Model provider response failed");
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

    @Test
    void toolFailureIsExplicitRegardlessOfResultText() throws Exception {
        var event = new StreamEvent.ToolResultEvent("call", "unavailable", true);
        var json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        assertThat(objectMapper.readTree(json).get("tool_result").get("failed").asBoolean()).isTrue();
        assertThat(event.finishReason()).isEqualTo("error");
    }

    @Test
    void serializesApprovalRequired() throws Exception {
        StreamEvent event = new StreamEvent.ApprovalRequired(
                "apr-1", "run_sql", "Execute SQL query", "{\"query\":\"SELECT 1\"}",
                "db-server", true, "tc-2");
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.at("/approval_required/tool_call_id").asString()).isEqualTo("tc-2");
        assertThat(node.get("approval_required").get("approval_id").asString())
                .isEqualTo("apr-1");
        assertThat(node.get("approval_required").get("tool_name").asString())
                .isEqualTo("run_sql");
        assertThat(node.get("approval_required").get("tool_description").asString())
                .isEqualTo("Execute SQL query");
        assertThat(node.get("approval_required").get("arguments").asString())
                .isEqualTo("{\"query\":\"SELECT 1\"}");
        assertThat(node.get("approval_required").get("server_name").asString())
                .isEqualTo("db-server");
        assertThat(node.get("approval_required").get("is_personal").asBoolean())
                .isTrue();
    }

    @Test
    void serializesFinishEventLimitReached() throws Exception {
        StreamEvent event = new StreamEvent.FinishEvent(
                FinishReason.LIMIT_REACHED, "Iteration limit reached (25)");
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("choices").get(0).get("finish_reason").asString())
                .isEqualTo("limit_reached");
        assertThat(node.get("limit_detail").asString())
                .isEqualTo("Iteration limit reached (25)");
        assertThat(node.has("error")).isFalse();
    }

    @Test
    void untrustedLimitDetailNeverLeaksProviderSecrets() throws Exception {
        String json = serializer.serialize(new StreamEvent.FinishEvent(
                FinishReason.LIMIT_REACHED,
                "Iteration limit reached (25) password=DO_NOT_LEAK"),
                COMPLETION_ID, MODEL, CREATED_AT);
        assertThat(json).doesNotContain("DO_NOT_LEAK");
        JsonNode response = objectMapper.readTree(json);
        assertThat(response.get("limit_detail").asString())
                .isEqualTo("Response limit reached");
    }

    @Test
    void serializesFinishEventLimitReachedWithoutDetail() throws Exception {
        StreamEvent event = new StreamEvent.FinishEvent(
                FinishReason.LIMIT_REACHED, null);
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("choices").get(0).get("finish_reason").asString())
                .isEqualTo("limit_reached");
        assertThat(node.has("limit_detail")).isFalse();
    }

    @Test
    void serializesIterationComplete() throws Exception {
        StreamEvent event = new StreamEvent.IterationComplete(3);
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("iteration").get("number").asInt()).isEqualTo(3);
        assertThat(node.get("iteration").get("completed").asBoolean()).isTrue();
        assertThat(node.has("choices")).isFalse();
    }

    // ---- Task events ----

    @Test
    void serializesTaskStarted() throws Exception {
        StreamEvent event = new StreamEvent.TaskStarted("task-1", "running", "inline");
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("task").get("id").asString()).isEqualTo("task-1");
        assertThat(node.get("task").get("state").asString()).isEqualTo("running");
        assertThat(node.get("task").get("mode").asString()).isEqualTo("inline");
    }

    @Test
    void serializesTaskStartedWithoutMode() throws Exception {
        StreamEvent event = new StreamEvent.TaskStarted("task-2", "running", null);
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("task").get("id").asString()).isEqualTo("task-2");
        assertThat(node.get("task").get("state").asString()).isEqualTo("running");
        assertThat(node.get("task").has("mode")).isFalse();
    }

    @Test
    void serializesTaskStep() throws Exception {
        StreamEvent event = new StreamEvent.TaskStep(
                "task-1", 3, "tool_call", "started", "search_knowledge", null);
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("task_step").get("task_id").asString()).isEqualTo("task-1");
        assertThat(node.get("task_step").get("step").asInt()).isEqualTo(3);
        assertThat(node.get("task_step").get("type").asString()).isEqualTo("tool_call");
        assertThat(node.get("task_step").get("status").asString()).isEqualTo("started");
        assertThat(node.get("task_step").get("label").asString()).isEqualTo("search_knowledge");
        assertThat(node.get("task_step").has("duration_ms")).isFalse();
    }

    @Test
    void serializesTaskStepWithDuration() throws Exception {
        StreamEvent event = new StreamEvent.TaskStep(
                "task-1", 4, "tool_result", "completed", "search_knowledge", 1500L);
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("task_step").get("step").asInt()).isEqualTo(4);
        assertThat(node.get("task_step").get("status").asString()).isEqualTo("completed");
        assertThat(node.get("task_step").get("duration_ms").asLong()).isEqualTo(1500L);
    }

    @Test
    void serializesTaskStepWithoutLabel() throws Exception {
        StreamEvent event = new StreamEvent.TaskStep(
                "task-1", 1, "thinking", "completed", null, 200L);
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("task_step").has("label")).isFalse();
        assertThat(node.get("task_step").get("duration_ms").asLong()).isEqualTo(200L);
    }

    @Test
    void serializesTaskStateChangeCompleted() throws Exception {
        StreamEvent event = new StreamEvent.TaskStateChange(
                "task-1", "completed", "natural_completion", 14, 45000L);
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("task").get("id").asString()).isEqualTo("task-1");
        assertThat(node.get("task").get("state").asString()).isEqualTo("completed");
        assertThat(node.get("task").get("reason").asString()).isEqualTo("natural_completion");
        assertThat(node.get("task").get("total_steps").asInt()).isEqualTo(14);
        assertThat(node.get("task").get("total_duration_ms").asLong()).isEqualTo(45000L);
    }

    @Test
    void serializesTaskStateChangeCancelledMinimal() throws Exception {
        StreamEvent event = new StreamEvent.TaskStateChange(
                "task-2", "cancelled", "user_request", null, null);
        String json = serializer.serialize(event, COMPLETION_ID, MODEL, CREATED_AT);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("task").get("id").asString()).isEqualTo("task-2");
        assertThat(node.get("task").get("state").asString()).isEqualTo("cancelled");
        assertThat(node.get("task").get("reason").asString()).isEqualTo("user_request");
        assertThat(node.get("task").has("total_steps")).isFalse();
        assertThat(node.get("task").has("total_duration_ms")).isFalse();
    }

    @Test
    void onlyKnownProviderCategoriesAndPublicMessagesSurvive() {
        for (int status : new int[]{400, 401, 403, 404, 429, 500, 503, 529}) {
            String detail = ProviderDiagnostics.message(status);
            assertThat(ProviderDiagnostics.isHttpMessage(detail)).isTrue();
            assertThat(ProviderDiagnostics.isHttpMessage(detail + " sensitive")).isFalse();
            assertThat(ProviderDiagnostics.rejection(status, null)).isNotBlank();
        }
        for (String message : new String[]{"different conversation", "signature", "thinking", "tool_result",
                "tool_use", "system", "context", "parameter", "other"}) {
            var bytes = ("{\"error\":{\"message\":\"" + message + " sensitive\"}}")
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            var category = ProviderDiagnostics.rejection(400, new java.io.ByteArrayInputStream(bytes));
            assertThat(category).doesNotContain("sensitive");
            if (message.equals("different conversation")) assertThat(category).isEqualTo("thinking_prefix");
        }
        assertThat(ProviderDiagnostics.rejection(400, new java.io.ByteArrayInputStream(new byte[9000])))
                .isEqualTo("invalid_request");
    }
}
