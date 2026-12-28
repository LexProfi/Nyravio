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

import jakarta.validation.constraints.NotEmpty;
import java.util.List;
import java.util.Map;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.databind.JsonNode;

@JsonIgnoreProperties(ignoreUnknown = true)
public record SseCompletionRequest(
        String model,
        @NotEmpty List<SseMessage> messages,
        Boolean stream,
        Double temperature,
        @JsonProperty("max_tokens") Integer maxTokens,
        @JsonProperty("top_p") Double topP,
        List<SseTool> tools,
        @JsonProperty("model_item") JsonNode modelItem,
        Map<String, String> metadata,
        @JsonProperty("chat_id") String chatId,
        @JsonProperty("folder_id") String folderId,
        @JsonProperty("session_id") String sessionId,
        @JsonProperty("file_ids") List<String> fileIds,
        @JsonProperty("auxiliary_fields") Map<String, String> auxiliaryFields,
        @JsonProperty("response_format") @com.fasterxml.jackson.annotation.JsonAlias("responseFormat")
        JsonNode responseFormat) {

    public SseCompletionRequest(String model, List<SseMessage> messages, Boolean stream, Double temperature,
                                Integer maxTokens, Double topP, List<SseTool> tools, JsonNode modelItem,
                                Map<String, String> metadata, String chatId, String folderId, String sessionId,
                                List<String> fileIds, Map<String, String> auxiliaryFields) {
        this(model, messages, stream, temperature, maxTokens, topP, tools, modelItem, metadata,
                chatId, folderId, sessionId, fileIds, auxiliaryFields, null);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SseMessage(
            String role,
            String content,
            @JsonProperty("tool_call_id") String toolCallId,
            String name,
            @JsonProperty("tool_calls") String toolCalls) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SseTool(
            String type,
            SseToolFunction function) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SseToolFunction(
            String name,
            String description,
            JsonNode parameters) {}
}
