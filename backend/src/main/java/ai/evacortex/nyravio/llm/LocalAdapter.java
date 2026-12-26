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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@Service
public class LocalAdapter implements LlmAdapter {

    private static final Logger log =
            LoggerFactory.getLogger(LocalAdapter.class);
    private static final String ENDPOINT = "/v1/chat/completions";
    private static final String DATA_PREFIX = "data:";
    private static final String DONE_MARKER = "[DONE]";

    private final ObjectMapper objectMapper;

    public LocalAdapter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public ProviderType providerType() {
        return ProviderType.LOCAL;
    }

    @Override
    public String resolveEndpoint(ProviderRoute route,
                                  ChatCompletionRequest request) {
        return ENDPOINT;
    }

    @Override
    public String translateRequest(ChatCompletionRequest request,
                                   ProviderRoute route) {
        var flags = request.capabilities();
        ObjectNode root = objectMapper.createObjectNode();
        root.put("model", request.modelIdentifier());
        root.put("stream", request.streaming());

        buildMessages(root, request.messages());
        if (!flags.contains(ModelCapability.RESTRICTED_SAMPLING)) {
            applySamplingParameters(root, request, flags);
        }
        applyTools(root, request.tools());

        if (request.maxOutputTokens() != null) {
            root.put("max_tokens", request.maxOutputTokens());
        }

        ResponseFormatConstraint.apply(request, providerType(), objectMapper, root);
        return root.toString();
    }

    @Override
    public Flux<StreamEvent> translateStream(ProviderRoute route,
                                             InputStream responseStream) {
        return LlmAdapter.normalizeTurn(Flux.<StreamEvent>create(sink -> {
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
                boolean refused = false;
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
                    if (payload.equals(DONE_MARKER)) {
                        terminated = true;
                        break;
                    }
                    refused = parseAndEmit(payload, sink, refused);
                }
                if (!terminated && !sink.isCancelled()) {
                    throw new IllegalStateException("Missing provider terminal marker");
                }
            } catch (Exception e) {
                if (!sink.isCancelled()) {
                    log.warn("Local stream interrupted [correlationId={}, type={}]",
                            route == null ? null : route.correlationId(), e.getClass().getSimpleName());
                    if (e instanceof java.net.SocketTimeoutException) {
                        // The dispatch watchdog owns first-output versus idle classification.
                        sink.error(e);
                        return;
                    }
                    sink.next(new StreamEvent.FinishEvent(FinishReason.ERROR, "Stream interrupted"));
                }
            }
            sink.complete();
        }));
    }

    private boolean parseAndEmit(
            String json,
            reactor.core.publisher.FluxSink<StreamEvent> sink, boolean refused) {
        try {
            JsonNode chunk = objectMapper.readTree(json);
            if (chunk == null || !chunk.isObject() || chunk.has("error")) {
                throw new IllegalStateException("Invalid provider response");
            }
            emitUsage(chunk, sink);
            return emitChoiceEvents(chunk, sink, refused);
        } catch (Exception e) {
            throw new IllegalStateException("Malformed provider response");
        }
    }

    private void emitUsage(
            JsonNode chunk,
            reactor.core.publisher.FluxSink<StreamEvent> sink) {
        JsonNode usage = chunk.get("usage");
        if (usage == null || usage.isNull()) {
            return;
        }
        int inputTokens =
                usage.path("prompt_tokens").asInt(0);
        int outputTokens =
                usage.path("completion_tokens").asInt(0);
        sink.next(new StreamEvent.UsageReport(
                inputTokens, outputTokens,
                nullableInt(usage.path("completion_tokens_details"), "reasoning_tokens"),
                nullableInt(usage.path("prompt_tokens_details"), "cached_tokens"),
                nullableInt(usage, "cache_write_tokens")));
    }

    private boolean emitChoiceEvents(
            JsonNode chunk,
            reactor.core.publisher.FluxSink<StreamEvent> sink, boolean refused) {
        JsonNode choices = chunk.get("choices");
        if (choices != null && !choices.isArray()) {
            throw new IllegalStateException("Invalid choices");
        }
        if (choices == null || choices.isEmpty()) {
            return refused;
        }
        JsonNode choice = choices.get(0);
        if (!choice.isObject()) throw new IllegalStateException("Invalid choice");
        JsonNode delta = choice.get("delta");

        if (delta != null && !delta.isNull()) {
            if (!delta.isObject()) throw new IllegalStateException("Invalid delta");
            if (!delta.path("reasoning_content").asString("").isEmpty()) {
                sink.next(StreamEvent.ProviderProgress.INSTANCE);
            }
            var refusal = delta.get("refusal");
            if (refusal != null && !refusal.isNull()) {
                if (!refusal.isString()) throw new IllegalStateException("Invalid refusal");
                refused |= !refusal.asString().isEmpty();
            }
            if (!refused) {
                emitContentDelta(delta, sink);
                emitToolCallDeltas(delta, sink);
            }
        }

        JsonNode finishReason = choice.get("finish_reason");
        if (finishReason != null && !finishReason.isNull()) {
            var reason = mapFinishReason(finishReason.asString());
            sink.next(new StreamEvent.FinishEvent(
                    refused && reason != FinishReason.ERROR ? FinishReason.CONTENT_FILTER : reason, null));
        }
        return refused;
    }

    private void emitContentDelta(
            JsonNode delta,
            reactor.core.publisher.FluxSink<StreamEvent> sink) {
        JsonNode content = delta.get("content");
        if (content != null && !content.isNull()) {
            sink.next(new StreamEvent.ContentDelta(
                    content.asString()));
        }
    }

    private void emitToolCallDeltas(
            JsonNode delta,
            reactor.core.publisher.FluxSink<StreamEvent> sink) {
        JsonNode toolCalls = delta.get("tool_calls");
        if (toolCalls == null || toolCalls.isNull()) return;
        if (!toolCalls.isArray()) throw new IllegalStateException("Invalid tool calls");
        for (JsonNode tc : toolCalls) {
            int index = LlmAdapter.toolIndex(tc);
            String id = LlmAdapter.toolString(tc, "id");
            JsonNode fn = tc.get("function");
            String name = null;
            String args = null;
            if (fn != null) {
                if (!fn.isObject()) throw new IllegalArgumentException("Invalid tool function");
                name = LlmAdapter.toolString(fn, "name");
                args = LlmAdapter.toolString(fn, "arguments");
            }
            sink.next(new StreamEvent.ToolCallDelta(
                    index, id, name, args));
        }
    }

    private void buildMessages(ObjectNode root,
                               List<MessageEntry> messages) {
        ArrayNode messagesArray = root.putArray("messages");
        if (messages == null) {
            return;
        }
        for (MessageEntry entry : messages) {
            ObjectNode msg = messagesArray.addObject();
            msg.put("role", entry.role() == LlmRole.DEVELOPER
                    ? "system"
                    : entry.role().name().toLowerCase(Locale.ROOT));
            if (entry.content() != null) {
                msg.put("content", entry.content());
            }
            if (entry.toolCallId() != null) {
                msg.put("tool_call_id", entry.toolCallId());
            }
            if (entry.toolCalls() != null) {
                try {
                    msg.set("tool_calls",
                            objectMapper.readTree(
                                    entry.toolCalls()));
                } catch (Exception e) {
                    throw new IllegalArgumentException("Invalid tool history");
                }
            }
        }
    }

    private void applySamplingParameters(ObjectNode root, ChatCompletionRequest request,
                                         java.util.Set<ModelCapability> flags) {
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
        if (params.topK() != null && flags.contains(ModelCapability.LOCAL_TOP_K)) {
            root.put("top_k", params.topK());
        }
        if (params.frequencyPenalty() != null) {
            root.put("frequency_penalty",
                    params.frequencyPenalty());
        }
        if (params.presencePenalty() != null) {
            root.put("presence_penalty",
                    params.presencePenalty());
        }
        if (params.seed() != null) {
            root.put("seed", params.seed());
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
            toolNode.put("type", "function");
            ObjectNode fn = toolNode.putObject("function");
            fn.put("name", tool.name());
            if (tool.description() != null) {
                fn.put("description", tool.description());
            }
            if (tool.parametersSchema() != null) {
                try {
                    fn.set("parameters",
                            objectMapper.readTree(
                                    tool.parametersSchema()));
                } catch (Exception e) {
                    throw new IllegalArgumentException("Invalid tool schema");
                }
            }
        }
    }

    private Integer nullableInt(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : Integer.valueOf(value.asInt());
    }

    private FinishReason mapFinishReason(String reason) {
        if (reason == null) {
            return FinishReason.ERROR;
        }
        return switch (reason.toLowerCase(Locale.ROOT)) {
            case "stop" -> FinishReason.STOP;
            case "length" -> FinishReason.LENGTH;
            case "tool_calls" -> FinishReason.TOOL_CALL;
            case "content_filter" -> FinishReason.CONTENT_FILTER;
            default -> FinishReason.ERROR;
        };
    }
}
