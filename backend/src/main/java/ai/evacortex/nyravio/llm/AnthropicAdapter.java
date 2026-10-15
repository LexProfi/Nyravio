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

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@Service
public class AnthropicAdapter implements LlmAdapter {

    private static final Logger log =
            LoggerFactory.getLogger(AnthropicAdapter.class);
    private static final String ENDPOINT = "/v1/messages";
    private static final String DATA_PREFIX = "data: ";
    private static final int DEFAULT_MAX_TOKENS = 4096;

    private final ObjectMapper objectMapper;

    public AnthropicAdapter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public ProviderType providerType() {
        return ProviderType.ANTHROPIC;
    }

    @Override
    public Map<String, String> defaultHeaders() {
        return Map.of("anthropic-version", "2023-06-01");
    }

    @Override
    public String resolveEndpoint(ProviderRoute route,
                                  ChatCompletionRequest request) {
        return ENDPOINT;
    }

    @Override
    public String translateRequest(ChatCompletionRequest request,
                                   ProviderRoute route) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("model", request.modelIdentifier());
        root.put("stream", request.streaming());

        int maxTokens = request.maxOutputTokens() != null
                ? request.maxOutputTokens() : DEFAULT_MAX_TOKENS;
        root.put("max_tokens", maxTokens);

        buildSystemField(root, request.messages());
        buildMessages(root, request.messages());
        applySamplingParameters(root, request);
        applyTools(root, request.tools());
        applyThinking(root, request.thinkingBudget());

        return root.toString();
    }

    @Override
    public Flux<StreamEvent> translateStream(ProviderRoute route,
                                             InputStream responseStream) {
        return Flux.create(sink -> {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(responseStream,
                            StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (sink.isCancelled()) {
                        break;
                    }
                    if (line.isEmpty()) {
                        continue;
                    }
                    if (!line.startsWith(DATA_PREFIX)) {
                        continue;
                    }
                    String payload =
                            line.substring(DATA_PREFIX.length()).trim();
                    parseAndEmit(payload, sink);
                }
            } catch (Exception e) {
                if (!sink.isCancelled()) {
                    log.warn("Stream read error from ANTHROPIC provider: {}",
                            e.getMessage());
                    sink.next(new StreamEvent.FinishEvent(
                            FinishReason.ERROR,
                            "Stream interrupted"));
                }
            }
            sink.complete();
        });
    }

    private void parseAndEmit(
            String json,
            reactor.core.publisher.FluxSink<StreamEvent> sink) {
        try {
            JsonNode chunk = objectMapper.readTree(json);
            String type = chunk.has("type")
                    ? chunk.get("type").asString() : null;
            if (type == null) {
                return;
            }
            switch (type) {
                case "message_start" ->
                        emitMessageStartUsage(chunk, sink);
                case "content_block_start" ->
                        emitContentBlockStart(chunk, sink);
                case "content_block_delta" ->
                        emitContentBlockDelta(chunk, sink);
                case "message_delta" ->
                        emitMessageDelta(chunk, sink);
                case "ping", "content_block_stop", "message_stop" -> { }
                default -> log.debug(
                        "Unknown Anthropic event type: {}", type);
            }
        } catch (Exception e) {
            log.warn("Malformed SSE chunk from ANTHROPIC provider, "
                    + "skipping: {}", e.getMessage());
        }
    }

    private void emitMessageStartUsage(
            JsonNode chunk,
            reactor.core.publisher.FluxSink<StreamEvent> sink) {
        JsonNode message = chunk.get("message");
        if (message == null) {
            return;
        }
        JsonNode usage = message.get("usage");
        if (usage == null || usage.isNull()) {
            return;
        }
        int inputTokens = usage.path("input_tokens").asInt(0);
        Integer cacheRead =
                nullableInt(usage, "cache_read_input_tokens");
        Integer cacheWrite =
                nullableInt(usage, "cache_creation_input_tokens");
        sink.next(new StreamEvent.UsageReport(
                inputTokens, 0, null, cacheRead, cacheWrite));
    }

    private void emitContentBlockStart(
            JsonNode chunk,
            reactor.core.publisher.FluxSink<StreamEvent> sink) {
        JsonNode block = chunk.get("content_block");
        if (block == null) {
            return;
        }
        String blockType = block.has("type")
                ? block.get("type").asString() : null;
        if ("tool_use".equals(blockType)) {
            int index = chunk.has("index")
                    ? chunk.get("index").asInt(0) : 0;
            String id = block.has("id")
                    ? block.get("id").asString() : null;
            String name = block.has("name")
                    ? block.get("name").asString() : null;
            sink.next(new StreamEvent.ToolCallDelta(
                    index, id, name, ""));
        }
    }

    private void emitContentBlockDelta(
            JsonNode chunk,
            reactor.core.publisher.FluxSink<StreamEvent> sink) {
        JsonNode delta = chunk.get("delta");
        if (delta == null) {
            return;
        }
        String deltaType = delta.has("type")
                ? delta.get("type").asString() : null;
        if (deltaType == null) {
            return;
        }
        switch (deltaType) {
            case "text_delta" -> {
                String text = delta.has("text")
                        ? delta.get("text").asString() : null;
                if (text != null) {
                    sink.next(new StreamEvent.ContentDelta(text));
                }
            }
            case "thinking_delta" -> {
                String thinking = delta.has("thinking")
                        ? delta.get("thinking").asString() : null;
                if (thinking != null) {
                    sink.next(new StreamEvent.ThinkingDelta(thinking));
                }
            }
            case "input_json_delta" -> {
                int index = chunk.has("index")
                        ? chunk.get("index").asInt(0) : 0;
                String partial = delta.has("partial_json")
                        ? delta.get("partial_json").asString() : null;
                if (partial != null) {
                    sink.next(new StreamEvent.ToolCallDelta(
                            index, null, null, partial));
                }
            }
            default -> log.debug(
                    "Unknown Anthropic content_block_delta type: {}",
                    deltaType);
        }
    }

    private void emitMessageDelta(
            JsonNode chunk,
            reactor.core.publisher.FluxSink<StreamEvent> sink) {
        JsonNode usage = chunk.get("usage");
        if (usage != null && !usage.isNull()) {
            int outputTokens = usage.path("output_tokens").asInt(0);
            sink.next(new StreamEvent.UsageReport(
                    0, outputTokens, null, null, null));
        }
        JsonNode delta = chunk.get("delta");
        if (delta == null) {
            return;
        }
        JsonNode stopReason = delta.get("stop_reason");
        if (stopReason != null && !stopReason.isNull()) {
            sink.next(new StreamEvent.FinishEvent(
                    mapStopReason(stopReason.asString()), null));
        }
    }

    private void buildSystemField(ObjectNode root,
                                  List<MessageEntry> messages) {
        if (messages == null) {
            return;
        }
        StringJoiner joiner = new StringJoiner("\n\n");
        for (MessageEntry entry : messages) {
            if ((entry.role() == LlmRole.SYSTEM
                    || entry.role() == LlmRole.DEVELOPER)
                    && entry.content() != null) {
                joiner.add(entry.content());
            }
        }
        String system = joiner.toString();
        if (!system.isEmpty()) {
            root.put("system", system);
        }
    }

    private void buildMessages(ObjectNode root,
                               List<MessageEntry> messages) {
        ArrayNode messagesArray = root.putArray("messages");
        if (messages == null) {
            return;
        }
        for (MessageEntry entry : messages) {
            if (entry.role() == LlmRole.SYSTEM
                    || entry.role() == LlmRole.DEVELOPER) {
                continue;
            }
            if (entry.role() == LlmRole.TOOL) {
                buildToolResultMessage(messagesArray, entry);
                continue;
            }
            ObjectNode msg = messagesArray.addObject();
            msg.put("role",
                    entry.role().name().toLowerCase(Locale.ROOT));
            if (entry.content() != null) {
                msg.put("content", entry.content());
            }
            if (entry.toolCalls() != null) {
                try {
                    msg.set("content",
                            objectMapper.readTree(entry.toolCalls()));
                } catch (Exception e) {
                    log.warn("Failed to parse tool_calls JSON: {}",
                            e.getMessage());
                }
            }
        }
    }

    private void buildToolResultMessage(ArrayNode messagesArray,
                                        MessageEntry entry) {
        ObjectNode msg = messagesArray.addObject();
        msg.put("role", "user");
        ArrayNode content = msg.putArray("content");
        ObjectNode block = content.addObject();
        block.put("type", "tool_result");
        if (entry.toolCallId() != null) {
            block.put("tool_use_id", entry.toolCallId());
        }
        if (entry.content() != null) {
            block.put("content", entry.content());
        }
    }

    private void applySamplingParameters(ObjectNode root,
                                         ChatCompletionRequest request) {
        SamplingParameters params = request.samplingParameters();
        if (params == null) {
            return;
        }
        if (params.temperature() != null) {
            root.put("temperature", params.temperature());
        }
        if (params.topP() != null) {
            root.put("top_p", params.topP());
        }
        if (params.topK() != null) {
            root.put("top_k", params.topK());
        }
    }

    private void applyTools(ObjectNode root,
                            List<ToolDefinition> tools) {
        if (tools == null || tools.isEmpty()) {
            return;
        }
        ArrayNode toolsArray = root.putArray("tools");
        for (ToolDefinition tool : tools) {
            ObjectNode toolNode = toolsArray.addObject();
            toolNode.put("name", tool.name());
            if (tool.description() != null) {
                toolNode.put("description", tool.description());
            }
            if (tool.parametersSchema() != null) {
                try {
                    toolNode.set("input_schema",
                            objectMapper.readTree(
                                    tool.parametersSchema()));
                } catch (Exception e) {
                    log.warn("Failed to parse tool input_schema: {}",
                            e.getMessage());
                }
            }
        }
    }

    private void applyThinking(ObjectNode root,
                               Integer thinkingBudget) {
        if (thinkingBudget == null) {
            return;
        }
        ObjectNode thinking = root.putObject("thinking");
        thinking.put("type", "enabled");
        thinking.put("budget_tokens", thinkingBudget);
    }

    private FinishReason mapStopReason(String reason) {
        if (reason == null) {
            return FinishReason.STOP;
        }
        return switch (reason.toLowerCase(Locale.ROOT)) {
            case "end_turn", "stop_sequence" -> FinishReason.STOP;
            case "max_tokens" -> FinishReason.LENGTH;
            case "tool_use" -> FinishReason.TOOL_CALL;
            default -> FinishReason.STOP;
        };
    }

    private Integer nullableInt(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        return value.asInt();
    }
}
