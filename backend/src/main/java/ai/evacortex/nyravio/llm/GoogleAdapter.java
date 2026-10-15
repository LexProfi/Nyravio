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
public class GoogleAdapter implements LlmAdapter {

    private static final Logger log =
            LoggerFactory.getLogger(GoogleAdapter.class);
    private static final String DATA_PREFIX = "data: ";

    private final ObjectMapper objectMapper;

    public GoogleAdapter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public ProviderType providerType() {
        return ProviderType.GOOGLE;
    }

    @Override
    public String resolveEndpoint(ProviderRoute route,
                                  ChatCompletionRequest request) {
        String model = request != null ? request.modelIdentifier() : "";
        return "/v1beta/models/" + model
                + ":streamGenerateContent?alt=sse";
    }

    @Override
    public String translateRequest(ChatCompletionRequest request,
                                   ProviderRoute route) {
        ObjectNode root = objectMapper.createObjectNode();

        buildSystemInstruction(root, request.messages());
        buildContents(root, request.messages());
        buildGenerationConfig(root, request);
        buildTools(root, request.tools());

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
                    log.warn("Stream read error from GOOGLE provider: {}",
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
            emitCandidateEvents(chunk, sink);
            emitUsage(chunk, sink);
        } catch (Exception e) {
            log.warn("Malformed SSE chunk from GOOGLE provider, "
                    + "skipping: {}", e.getMessage());
        }
    }

    private void emitCandidateEvents(
            JsonNode chunk,
            reactor.core.publisher.FluxSink<StreamEvent> sink) {
        JsonNode candidates = chunk.get("candidates");
        if (candidates == null || !candidates.isArray()
                || candidates.isEmpty()) {
            return;
        }
        JsonNode candidate = candidates.get(0);

        boolean hasFunctionCall = emitParts(candidate, sink);
        emitFinishReason(candidate, sink, hasFunctionCall);
    }

    private boolean emitParts(
            JsonNode candidate,
            reactor.core.publisher.FluxSink<StreamEvent> sink) {
        JsonNode content = candidate.get("content");
        if (content == null) {
            return false;
        }
        JsonNode parts = content.get("parts");
        if (parts == null || !parts.isArray()) {
            return false;
        }
        boolean hasFunctionCall = false;
        int fcIndex = 0;
        for (JsonNode part : parts) {
            if (part.has("text")) {
                sink.next(new StreamEvent.ContentDelta(
                        part.get("text").asString()));
            } else if (part.has("functionCall")) {
                JsonNode fc = part.get("functionCall");
                String name = fc.has("name")
                        ? fc.get("name").asString() : null;
                String args = fc.has("args")
                        ? fc.get("args").toString() : null;
                sink.next(new StreamEvent.ToolCallDelta(
                        fcIndex, null, name, args));
                fcIndex++;
                hasFunctionCall = true;
            }
        }
        return hasFunctionCall;
    }

    private void emitFinishReason(
            JsonNode candidate,
            reactor.core.publisher.FluxSink<StreamEvent> sink,
            boolean hasFunctionCall) {
        JsonNode finishReason = candidate.get("finishReason");
        if (finishReason == null || finishReason.isNull()) {
            return;
        }
        FinishReason mapped = mapFinishReason(finishReason.asString());
        if (hasFunctionCall && mapped == FinishReason.STOP) {
            mapped = FinishReason.TOOL_CALL;
        }
        sink.next(new StreamEvent.FinishEvent(mapped, null));
    }

    private void emitUsage(
            JsonNode chunk,
            reactor.core.publisher.FluxSink<StreamEvent> sink) {
        JsonNode usage = chunk.get("usageMetadata");
        if (usage == null || usage.isNull()) {
            return;
        }
        int inputTokens =
                usage.path("promptTokenCount").asInt(0);
        int outputTokens =
                usage.path("candidatesTokenCount").asInt(0);
        Integer cacheRead = nullableInt(usage,
                "cachedContentTokenCount");
        sink.next(new StreamEvent.UsageReport(
                inputTokens, outputTokens, null,
                cacheRead, null));
    }

    private void buildSystemInstruction(ObjectNode root,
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
            ObjectNode instruction = root.putObject("systemInstruction");
            ArrayNode parts = instruction.putArray("parts");
            ObjectNode textPart = parts.addObject();
            textPart.put("text", system);
        }
    }

    private void buildContents(ObjectNode root,
                               List<MessageEntry> messages) {
        ArrayNode contents = root.putArray("contents");
        if (messages == null) {
            return;
        }
        for (MessageEntry entry : messages) {
            if (entry.role() == LlmRole.SYSTEM
                    || entry.role() == LlmRole.DEVELOPER) {
                continue;
            }
            if (entry.role() == LlmRole.TOOL) {
                buildFunctionResponse(contents, entry);
                continue;
            }
            ObjectNode msg = contents.addObject();
            msg.put("role", mapRole(entry.role()));
            ArrayNode parts = msg.putArray("parts");
            if (entry.content() != null) {
                ObjectNode textPart = parts.addObject();
                textPart.put("text", entry.content());
            }
            if (entry.toolCalls() != null) {
                appendFunctionCalls(parts, entry.toolCalls());
            }
        }
    }

    private void buildFunctionResponse(ArrayNode contents,
                                       MessageEntry entry) {
        ObjectNode msg = contents.addObject();
        msg.put("role", "user");
        ArrayNode parts = msg.putArray("parts");
        ObjectNode frPart = parts.addObject();
        ObjectNode functionResponse =
                frPart.putObject("functionResponse");
        if (entry.toolCallId() != null) {
            functionResponse.put("name", entry.toolCallId());
        }
        ObjectNode response = functionResponse.putObject("response");
        if (entry.content() != null) {
            response.put("content", entry.content());
        }
    }

    private void appendFunctionCalls(ArrayNode parts,
                                     String toolCallsJson) {
        try {
            JsonNode calls = objectMapper.readTree(toolCallsJson);
            if (calls.isArray()) {
                for (JsonNode call : calls) {
                    ObjectNode fcPart = parts.addObject();
                    ObjectNode functionCall =
                            fcPart.putObject("functionCall");
                    if (call.has("name")) {
                        functionCall.put("name",
                                call.get("name").asString());
                    }
                    if (call.has("args")) {
                        functionCall.set("args", call.get("args"));
                    }
                }
            }
        } catch (Exception e) {
            log.warn("Failed to parse tool_calls JSON: {}",
                    e.getMessage());
        }
    }

    private void buildGenerationConfig(ObjectNode root,
                                       ChatCompletionRequest request) {
        ObjectNode config = objectMapper.createObjectNode();
        boolean hasConfig = false;

        if (request.maxOutputTokens() != null) {
            config.put("maxOutputTokens",
                    request.maxOutputTokens());
            hasConfig = true;
        }

        SamplingParameters params = request.samplingParameters();
        if (params != null) {
            if (params.temperature() != null) {
                config.put("temperature", params.temperature());
                hasConfig = true;
            }
            if (params.topP() != null) {
                config.put("topP", params.topP());
                hasConfig = true;
            }
            if (params.topK() != null) {
                config.put("topK", params.topK());
                hasConfig = true;
            }
        }

        if (hasConfig) {
            root.set("generationConfig", config);
        }
    }

    private void buildTools(ObjectNode root,
                            List<ToolDefinition> tools) {
        if (tools == null || tools.isEmpty()) {
            return;
        }
        ArrayNode toolsArray = root.putArray("tools");
        ObjectNode toolContainer = toolsArray.addObject();
        ArrayNode declarations =
                toolContainer.putArray("functionDeclarations");
        for (ToolDefinition tool : tools) {
            ObjectNode decl = declarations.addObject();
            decl.put("name", tool.name());
            if (tool.description() != null) {
                decl.put("description", tool.description());
            }
            if (tool.parametersSchema() != null) {
                try {
                    decl.set("parameters",
                            objectMapper.readTree(
                                    tool.parametersSchema()));
                } catch (Exception e) {
                    log.warn(
                            "Failed to parse tool parameters schema: {}",
                            e.getMessage());
                }
            }
        }
    }

    private String mapRole(LlmRole role) {
        return switch (role) {
            case ASSISTANT -> "model";
            case USER, TOOL, SYSTEM, DEVELOPER -> "user";
        };
    }

    private FinishReason mapFinishReason(String reason) {
        if (reason == null) {
            return FinishReason.STOP;
        }
        return switch (reason.toUpperCase(Locale.ROOT)) {
            case "STOP" -> FinishReason.STOP;
            case "MAX_TOKENS" -> FinishReason.LENGTH;
            case "SAFETY", "RECITATION" -> FinishReason.CONTENT_FILTER;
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
