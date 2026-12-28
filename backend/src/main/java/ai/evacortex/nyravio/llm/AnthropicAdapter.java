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

import ai.evacortex.nyravio.model.ModelCapability;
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
    static final Map<String, String> HEADERS = Map.of("anthropic-version", "2023-06-01");
    private static final String ENDPOINT = "/v1/messages";
    private static final String DATA_PREFIX = "data:";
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
        return HEADERS;
    }

    @Override
    public String resolveEndpoint(ProviderRoute route,
                                  ChatCompletionRequest request) {
        return ENDPOINT;
    }

    @Override
    public String translateRequest(ChatCompletionRequest request,
                                   ProviderRoute route) {
        ProviderContinuation state = route == null ? null : route.continuation();
        if (state != null) state.check(route, request.modelIdentifier(), providerType());
        var flags = request.capabilities();
        ObjectNode root = objectMapper.createObjectNode();
        root.put("model", request.modelIdentifier());
        root.put("stream", request.streaming());

        int maxTokens = request.maxOutputTokens() != null
                ? request.maxOutputTokens() : DEFAULT_MAX_TOKENS;
        root.put("max_tokens", maxTokens);

        buildSystemField(root, request.messages());
        var messages = ResponseFormatConstraint.apply(request, providerType(), root);
        buildMessages(root, messages, state);
        if (!flags.contains(ModelCapability.RESTRICTED_SAMPLING) && request.thinkingBudget() == null
                && !flags.contains(ModelCapability.ADAPTIVE_THINKING)) {
            applySamplingParameters(root, request);
        }
        applyTools(root, request.tools());
        if (flags.contains(ModelCapability.ADAPTIVE_THINKING)) {
            root.putObject("thinking").put("type", "adaptive");
        } else {
            applyThinking(root, request.thinkingBudget());
        }

        if (state != null && (state.round() > 0 || request.tools() != null && !request.tools().isEmpty())) {
            state.reconcilePrefix(root);
        }
        log.debug("Anthropic request max_tokens={}", maxTokens);
        return root.toString();
    }

    @Override
    public Flux<StreamEvent> translateStream(ProviderRoute route,
                                             InputStream responseStream) {
        return LlmAdapter.normalizeTurn(Flux.<StreamEvent>create(sink -> {
            ProviderContinuation state = route == null ? null : route.continuation();
            var blocks = state == null ? null : new Blocks();
            // Cancelling a Reactor subscription must also interrupt a blocking
            // SSE read. Checking isCancelled() after readLine() is too late
            // when a provider stops sending bytes.
            sink.onCancel(() -> {
                try {
                    responseStream.close();
                } catch (java.io.IOException ignored) {
                    // The upstream may have closed the socket already.
                }
            });
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(responseStream,
                            StandardCharsets.UTF_8))) {
                boolean terminated = false;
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
                    if (state != null) state.charge(payload);
                    if (parseAndEmit(payload, sink, blocks)) {
                        if (state != null) state.stage(blocks.completed);
                        terminated = true;
                        break;
                    }
                }
                if (!terminated && !sink.isCancelled()) {
                    throw new IllegalStateException("Missing provider terminal marker");
                }
            } catch (Exception e) {
                if (!sink.isCancelled()) {
                    log.warn("Stream read error from ANTHROPIC provider");
                    sink.next(new StreamEvent.FinishEvent(
                            FinishReason.ERROR,
                            "Stream interrupted"));
                }
            }
            sink.complete();
        }), usage -> {
            if (usage.inputTokens() == null) return usage;
            int input = usage.inputTokens();
            if (usage.cacheReadTokens() != null) input = Math.addExact(input, usage.cacheReadTokens());
            if (usage.cacheWriteTokens() != null) input = Math.addExact(input, usage.cacheWriteTokens());
            return new StreamEvent.UsageReport(input, usage.outputTokens(), usage.reasoningTokens(),
                    usage.cacheReadTokens(), usage.cacheWriteTokens());
        });
    }

    /** Messages streams delimit each block explicitly, including redacted blocks. */
    private final class Blocks {
        final ArrayNode completed = objectMapper.createArrayNode();
        ObjectNode current;
        int toolIndex = -1;
        final StringBuilder value = new StringBuilder();
        final StringBuilder signature = new StringBuilder();

        void accept(String type, JsonNode chunk) {
            if ("message_stop".equals(type) && current != null) throw new IllegalStateException("Incomplete block");
            if (!type.startsWith("content_block_")) return;
            if (LlmAdapter.toolIndex(chunk) != completed.size()) throw new IllegalStateException("Invalid block order");
            if ("content_block_start".equals(type) && current == null) {
                current = (ObjectNode) chunk.get("content_block");
                if ("tool_use".equals(current.path("type").asString())) toolIndex++;
                return;
            }
            if (current == null) throw new IllegalStateException("Missing block");
            if ("content_block_delta".equals(type)) {
                var delta = chunk.path("delta");
                String expected = switch (current.path("type").asString()) {
                    case "text" -> "text_delta";
                    case "tool_use" -> "input_json_delta";
                    case "thinking" -> "thinking_delta";
                    default -> throw new IllegalStateException("Unexpected block delta");
                };
                String kind = delta.path("type").asString();
                if (!expected.equals(kind) && !("thinking_delta".equals(expected) && "signature_delta".equals(kind))) {
                    throw new IllegalStateException("Inconsistent block delta");
                }
                switch (kind) {
                    case "text_delta" -> value.append(delta.get("text").asString());
                    case "thinking_delta" -> value.append(delta.get("thinking").asString());
                    case "input_json_delta" -> value.append(delta.get("partial_json").asString());
                    case "signature_delta" -> signature.append(delta.get("signature").asString());
                    default -> throw new IllegalStateException("Unsupported block delta");
                }
                return;
            }
            if (!"content_block_stop".equals(type)) throw new IllegalStateException("Invalid block boundary");
            String kind = current.path("type").asString();
            if ("thinking".equals(kind) || "text".equals(kind)) {
                current.put(kind, current.path(kind).asString("") + value);
            } else if ("tool_use".equals(kind) && !value.isEmpty()) {
                current.set("input", objectMapper.readTree(value.toString()));
            }
            if (!signature.isEmpty()) current.put("signature", signature.toString());
            if ("thinking".equals(kind) && current.path("signature").asString("").isBlank()) {
                throw new IllegalStateException("Missing block signature");
            }
            completed.add(current);
            value.setLength(0);
            signature.setLength(0);
            current = null;
        }
    }

    private boolean parseAndEmit(
            String json,
            reactor.core.publisher.FluxSink<StreamEvent> sink, Blocks blocks) {
        try {
            JsonNode chunk = objectMapper.readTree(json);
            if (chunk == null || !chunk.isObject() || chunk.has("error")) {
                throw new IllegalStateException("Invalid provider response");
            }
            String type = chunk.has("type")
                    ? chunk.get("type").asString() : null;
            if (type == null) {
                throw new IllegalStateException("Missing event type");
            }
            if (blocks != null) blocks.accept(type, chunk);
            switch (type) {
                case "error" -> throw new IllegalStateException("Provider error event");
                case "message_start" ->
                        emitUsage(chunk.path("message").get("usage"), sink);
                case "content_block_start" ->
                        emitContentBlockStart(chunk, sink, blocks);
                case "content_block_delta" ->
                        emitContentBlockDelta(chunk, sink, blocks);
                case "message_delta" ->
                        emitMessageDelta(chunk, sink);
                case "message_stop" -> { return true; }
                case "ping", "content_block_stop" -> { }
                default -> log.debug("Unknown Anthropic event type");
            }
            return false;
        } catch (Exception e) {
            throw new IllegalStateException("Malformed provider response");
        }
    }

    private void emitUsage(JsonNode usage, reactor.core.publisher.FluxSink<StreamEvent> sink) {
        if (usage == null || usage.isEmpty()) {
            return;
        }
        Integer inputTokens = nullableInt(usage, "input_tokens");
        Integer cacheRead =
                nullableInt(usage, "cache_read_input_tokens");
        Integer cacheWrite =
                nullableInt(usage, "cache_creation_input_tokens");
        sink.next(new StreamEvent.UsageReport(
                inputTokens, nullableInt(usage, "output_tokens"), null, cacheRead, cacheWrite));
    }

    private void emitContentBlockStart(
            JsonNode chunk,
            reactor.core.publisher.FluxSink<StreamEvent> sink, Blocks blocks) {
        JsonNode block = chunk.get("content_block");
        if (block == null || !block.isObject()) {
            throw new IllegalStateException("Invalid content block");
        }
        String blockType = block.has("type")
                ? block.get("type").asString() : null;
        if ("text".equals(blockType) && !block.path("text").asString("").isEmpty()) {
            sink.next(new StreamEvent.ContentDelta(block.get("text").asString()));
        }
        if ("tool_use".equals(blockType)) {
            int index = blocks == null ? LlmAdapter.toolIndex(chunk) : blocks.toolIndex;
            String id = block.has("id")
                    ? LlmAdapter.toolString(block, "id") : null;
            String name = block.has("name")
                    ? LlmAdapter.toolString(block, "name") : null;
            if (id == null || id.isBlank() || name == null || name.isBlank()) {
                throw new IllegalArgumentException("Missing tool-call identity");
            }
            JsonNode input = block.get("input");
            if (input != null && !input.isObject()) throw new IllegalArgumentException("Invalid tool input");
            sink.next(new StreamEvent.ToolCallDelta(
                    index, id, name, input != null && !input.isEmpty() ? input.toString() : ""));
        }
    }

    private void emitContentBlockDelta(
            JsonNode chunk,
            reactor.core.publisher.FluxSink<StreamEvent> sink, Blocks blocks) {
        JsonNode delta = chunk.get("delta");
        if (delta == null || !delta.isObject()) {
            throw new IllegalStateException("Invalid content delta");
        }
        String deltaType = delta.has("type")
                ? delta.get("type").asString() : null;
        if (deltaType == null) {
            throw new IllegalStateException("Missing delta type");
        }
        switch (deltaType) {
            case "text_delta" -> {
                String text = delta.has("text")
                        ? delta.get("text").asString() : null;
                if (text != null) {
                    sink.next(new StreamEvent.ContentDelta(text));
                }
            }
            case "thinking_delta", "signature_delta" -> {
                if (!delta.path("thinking").asString("").isEmpty() || !delta.path("signature").asString("").isEmpty()) {
                    sink.next(StreamEvent.ProviderProgress.INSTANCE);
                }
            }
            case "input_json_delta" -> {
                int index = blocks == null ? LlmAdapter.toolIndex(chunk) : blocks.toolIndex;
                String partial = delta.has("partial_json")
                        ? LlmAdapter.toolString(delta, "partial_json") : null;
                if (partial == null) throw new IllegalStateException("Missing tool arguments delta");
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
        emitUsage(chunk.get("usage"), sink);
        JsonNode delta = chunk.get("delta");
        if (delta == null) {
            return;
        }
        JsonNode stopReason = delta.get("stop_reason");
        if (stopReason != null && !stopReason.isNull()) {
            String reason = stopReason.asString();
            sink.next("model_context_window_exceeded".equals(reason)
                    ? StreamEvent.FinishEvent.failed(StreamEvent.Failure.CONTEXT_LIMIT)
                    : new StreamEvent.FinishEvent(mapStopReason(reason), null));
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
                               List<MessageEntry> messages, ProviderContinuation state) {
        ArrayNode messagesArray = root.putArray("messages");
        if (messages == null) return;
        ArrayNode toolResultBlocks = null;
        for (MessageEntry entry : messages) {
            if (entry.role() == LlmRole.SYSTEM
                    || entry.role() == LlmRole.DEVELOPER) {
                continue;
            }
            if (entry.role() == LlmRole.TOOL) {
                if (entry.toolCallId() == null) {
                    log.warn("Skipping TOOL message with null toolCallId in Anthropic request");
                    continue;
                }
                // Anthropic requires results of parallel tool_use calls in a
                // single subsequent USER message, with one tool_result block
                // per call. Reusing this array preserves the provider contract.
                if (toolResultBlocks == null) {
                    ObjectNode user = messagesArray.addObject();
                    user.put("role", "user");
                    toolResultBlocks = user.putArray("content");
                }
                ObjectNode block = toolResultBlocks.addObject();
                block.put("type", "tool_result");
                block.put("tool_use_id", entry.toolCallId());
                if (state != null && state.failed(entry)) block.put("is_error", true);
                if (entry.richToolContent() == null) {
                    if (entry.content() != null) {
                        block.put("content", entry.content());
                    }
                } else {
                    appendRichToolResult(block, entry);
                }
                continue;
            }
            toolResultBlocks = null;
            ObjectNode msg = messagesArray.addObject();
            msg.put("role", entry.role() == LlmRole.ASSISTANT
                    ? "assistant" : "user");
            if (entry.toolCalls() != null) {
                ArrayNode original = state == null ? null : state.parts(entry);
                if (original != null) {
                    msg.set("content", original);
                    continue;
                }
                ArrayNode blocks = msg.putArray("content");
                if (entry.content() != null && !entry.content().isBlank()) {
                    ObjectNode text = blocks.addObject();
                    text.put("type", "text");
                    text.put("text", entry.content());
                }
                appendAnthropicToolUses(blocks, entry.toolCalls());
            } else {
                msg.put("content", entry.content() == null
                        ? "" : entry.content());
            }
        }
    }

    private void appendRichToolResult(ObjectNode toolResult,
                                      MessageEntry entry) {
        ArrayNode content = toolResult.putArray("content");
        // Always include the bounded, normalized human-readable representation.
        if (entry.content() != null && !entry.content().isBlank()) {
            ObjectNode text = content.addObject();
            text.put("type", "text");
            text.put("text", entry.content());
        }
        var rich = entry.richToolContent();
        if (rich.content() == null) return;
        for (var item : rich.content()) {
            if (item == null || item.raw() == null
                    || !"image".equals(item.type())) {
                continue;
            }
            var raw = item.raw();
            String mime = raw.path("mimeType").asString("");
            String data = raw.path("data").asString("");
            // Accept only Claude's documented image types and bounded base64.
            if (!(mime.equals("image/jpeg") || mime.equals("image/png")
                    || mime.equals("image/gif") || mime.equals("image/webp"))
                    || data.isEmpty() || data.length() > 1_000_000
                    || !data.matches("[A-Za-z0-9+/]*={0,2}")) {
                continue;
            }
            ObjectNode image = content.addObject();
            image.put("type", "image");
            ObjectNode source = image.putObject("source");
            source.put("type", "base64");
            source.put("media_type", mime);
            source.put("data", data);
        }
    }

    /**
     * Tool-loop history uses OpenAI-compatible function{name,arguments};
     * native Anthropic tool_use blocks are accepted for legacy transcripts.
     */
    private void appendAnthropicToolUses(ArrayNode blocks, String callsJson) {
        try {
            JsonNode calls = objectMapper.readTree(callsJson);
            if (calls == null || !calls.isArray() || calls.isEmpty()) {
                throw new IllegalArgumentException("Missing stored tool calls");
            }
            for (JsonNode call : calls) {
                JsonNode id = call.get("id");
                JsonNode fn = call.has("function") ? call.get("function") : call;
                JsonNode name = fn.get("name");
                if (id == null || !id.isString() || id.asString().isBlank()
                        || name == null || !name.isString()
                        || name.asString().isBlank()) {
                    throw new IllegalArgumentException(
                            "Stored tool call needs both ID and function name");
                }
                JsonNode input = fn.get("input");
                if (input == null) {
                    JsonNode encoded = fn.get("arguments");
                    if (encoded != null && encoded.isString()) {
                        input = encoded.asString().isBlank()
                                ? objectMapper.createObjectNode()
                                : objectMapper.readTree(encoded.asString());
                    } else if (encoded != null) {
                        input = encoded;
                    }
                }
                if (input != null && !input.isObject()) {
                    throw new IllegalArgumentException(
                            "Stored tool arguments must be a JSON object");
                }
                ObjectNode block = blocks.addObject();
                block.put("type", "tool_use");
                block.put("id", id.asString());
                block.put("name", name.asString());
                block.set("input", input != null
                        ? input : objectMapper.createObjectNode());
            }
        } catch (Exception e) {
            throw new IllegalArgumentException(
                    "Cannot translate stored tool history for Anthropic", e);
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
        } else if (params.topP() != null) {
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
            toolNode.set("input_schema", tool.parameters());
        }
    }

    private void applyThinking(ObjectNode root,
                               Integer thinkingBudget) {
        if (thinkingBudget == null) {
            return;
        }
        if (thinkingBudget < 1024 || thinkingBudget >= root.path("max_tokens").asInt()) {
            throw new IllegalArgumentException("Thinking budget must be at least 1024 and below the output limit");
        }
        ObjectNode thinking = root.putObject("thinking");
        thinking.put("type", "enabled");
        thinking.put("budget_tokens", thinkingBudget);
    }

    private FinishReason mapStopReason(String reason) {
        if (reason == null) {
            return FinishReason.ERROR;
        }
        return switch (reason.toLowerCase(Locale.ROOT)) {
            case "end_turn", "stop_sequence" -> FinishReason.STOP;
            case "max_tokens" -> FinishReason.LENGTH;
            case "tool_use" -> FinishReason.TOOL_CALL;
            case "refusal" -> FinishReason.CONTENT_FILTER;
            default -> FinishReason.ERROR;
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
