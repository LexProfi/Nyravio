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
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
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
    private static final String DATA_PREFIX = "data:";

    private final ObjectMapper objectMapper;

    public GoogleAdapter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    static boolean nativeEndpoint(ProviderConnection connection) {
        return connection != null && connection.providerType() == ProviderType.GOOGLE
                && connection.hasHost("generativelanguage.googleapis.com");
    }

    @Override
    public ProviderType providerType() {
        return ProviderType.GOOGLE;
    }

    @Override
    public String resolveEndpoint(ProviderRoute route,
                                  ChatCompletionRequest request) {
        String model = request != null ? request.modelIdentifier() : "";
        return "/v1beta/models/" + java.net.URLEncoder.encode(model, java.nio.charset.StandardCharsets.UTF_8)
                + ":streamGenerateContent?alt=sse";
    }

    @Override
    public String translateRequest(ChatCompletionRequest request,
                                   ProviderRoute route) {
        ProviderContinuation state = route == null ? null : route.continuation();
        if (state != null) state.check(route, request.modelIdentifier(), providerType());
        var flags = request.capabilities();
        ObjectNode root = objectMapper.createObjectNode();

        buildSystemInstruction(root, request.messages());
        buildContents(root, request.messages(), state,
                flags.contains(ModelCapability.MULTIMODAL_TOOL_RESULTS));
        buildGenerationConfig(root, request, flags);
        buildTools(root, request.tools(), route != null && nativeEndpoint(route.connection()));

        ResponseFormatConstraint.apply(request, providerType(), objectMapper, root);
        return root.toString();
    }

    @Override
    public Flux<StreamEvent> translateStream(ProviderRoute route,
                                             InputStream responseStream) {
        return LlmAdapter.normalizeTurn(Flux.<StreamEvent>create(sink -> {
            ProviderContinuation state = route == null ? null : route.continuation();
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
            ArrayNode nativeParts = state == null ? null : objectMapper.createArrayNode();
            // Assign fallback IDs only when the provider omits them
            // for each call in the provider stream, including parallel calls.
            AtomicInteger callSequence = new AtomicInteger();
            // Gemini can report functionCall parts in one SSE frame and the
            // finishReason in a later frame. Keep turn state until termination.
            AtomicBoolean pendingFunctionCalls = new AtomicBoolean(false);
            // A new stream/iteration must not reuse IDs from an older one.
            String callIdPrefix = "google_call_"
                    + UUID.randomUUID().toString().replace("-", "") + "_";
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
                    if (state != null) state.charge(payload);
                    parseAndEmit(payload, sink, callSequence, callIdPrefix,
                            pendingFunctionCalls, nativeParts);
                }
            } catch (Exception e) {
                if (!sink.isCancelled()) {
                    log.warn("Stream read error from GOOGLE provider");
                    sink.next(new StreamEvent.FinishEvent(
                            FinishReason.ERROR,
                            "Stream interrupted"));
                }
            }
            if (state != null) state.stage(nativeParts);
            sink.complete();
        }));
    }

    private void parseAndEmit(
            String json,
            reactor.core.publisher.FluxSink<StreamEvent> sink,
            AtomicInteger callSequence,
            String callIdPrefix,
            AtomicBoolean pendingFunctionCalls, ArrayNode nativeParts) {
        try {
            JsonNode chunk = objectMapper.readTree(json);
            if (chunk == null || !chunk.isObject() || chunk.has("error")) {
                throw new IllegalStateException("Invalid provider response");
            }
            if (chunk.path("promptFeedback").has("blockReason")) {
                sink.next(new StreamEvent.FinishEvent(FinishReason.CONTENT_FILTER, null));
            }
            emitCandidateEvents(chunk, sink, callSequence, callIdPrefix,
                    pendingFunctionCalls, nativeParts);
            emitUsage(chunk, sink);
        } catch (Exception e) {
            throw new IllegalStateException("Malformed provider response");
        }
    }

    private void emitCandidateEvents(
            JsonNode chunk,
            reactor.core.publisher.FluxSink<StreamEvent> sink,
            AtomicInteger callSequence,
            String callIdPrefix,
            AtomicBoolean pendingFunctionCalls, ArrayNode nativeParts) {
        JsonNode candidates = chunk.get("candidates");
        if (candidates != null && !candidates.isArray()) {
            throw new IllegalStateException("Invalid candidates");
        }
        if (candidates == null
                || candidates.isEmpty()) {
            return;
        }
        JsonNode candidate = candidates.get(0);

        if (emitParts(candidate, sink, callSequence, callIdPrefix, nativeParts)) {
            pendingFunctionCalls.set(true);
        }
        emitFinishReason(candidate, sink, pendingFunctionCalls);
    }

    private boolean emitParts(
            JsonNode candidate,
            reactor.core.publisher.FluxSink<StreamEvent> sink,
            AtomicInteger callSequence,
            String callIdPrefix, ArrayNode nativeParts) {
        JsonNode content = candidate.get("content");
        if (content == null) {
            return false;
        }
        JsonNode parts = content.get("parts");
        if (parts == null || !parts.isArray()) {
            throw new IllegalStateException("Invalid content parts");
        }
        boolean hasFunctionCall = false;
        for (JsonNode part : parts) {
            if (nativeParts != null) nativeParts.add(part);
            if (part.path("thought").asBoolean(false)) {
                if (!part.path("text").asString("").isEmpty()) sink.next(StreamEvent.ProviderProgress.INSTANCE);
                continue;
            }
            if (part.has("text") && !part.get("text").isNull()) {
                String text = part.get("text").asString();
                if (text != null && !text.isEmpty()) {
                    sink.next(new StreamEvent.ContentDelta(text));
                }
            } else if (part.has("functionCall")) {
                JsonNode fc = part.get("functionCall");
                if (!fc.isObject()) throw new IllegalArgumentException("Invalid function call");
                String name = LlmAdapter.toolString(fc, "name");
                if (name == null || name.isBlank()) throw new IllegalArgumentException("Missing function name");
                if (fc.has("args") && !fc.get("args").isObject()) {
                    throw new IllegalArgumentException("Invalid function arguments");
                }
                String args = fc.has("args")
                        ? fc.get("args").toString() : null;
                int index = callSequence.getAndIncrement();
                String id = LlmAdapter.toolString(fc, "id");
                if (id != null && id.isBlank()) throw new IllegalArgumentException("Empty call ID");
                sink.next(new StreamEvent.ToolCallDelta(
                        index, id == null ? callIdPrefix + index : id, name, args));
                hasFunctionCall = true;
            }
        }
        return hasFunctionCall;
    }

    private void emitFinishReason(
            JsonNode candidate,
            reactor.core.publisher.FluxSink<StreamEvent> sink,
            AtomicBoolean pendingFunctionCalls) {
        JsonNode finishReason = candidate.get("finishReason");
        if (finishReason == null || finishReason.isNull()) {
            return;
        }
        FinishReason mapped = mapFinishReason(finishReason.asString());
        if (pendingFunctionCalls.getAndSet(false)
                && mapped == FinishReason.STOP) {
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
                inputTokens, outputTokens, nullableInt(usage, "thoughtsTokenCount"),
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
                               List<MessageEntry> messages,
                               ProviderContinuation state, boolean supportsMultimodalResults) {
        ArrayNode contents = root.putArray("contents");
        if (messages == null) {
            return;
        }
        var nativeIds = new java.util.HashSet<String>();
        Map<String, String> functionNamesByCallId = new HashMap<>();
        ArrayNode pendingFunctionResponses = null;
        for (MessageEntry entry : messages) {
            if (entry.role() == LlmRole.SYSTEM
                    || entry.role() == LlmRole.DEVELOPER) {
                continue;
            }
            if (entry.role() == LlmRole.TOOL) {
                // Gemini accepts the responses to parallel function calls as
                // parts of ONE user content message, not separate user turns.
                if (pendingFunctionResponses == null) {
                    ObjectNode responseMessage = contents.addObject();
                    responseMessage.put("role", "user");
                    pendingFunctionResponses = responseMessage.putArray("parts");
                }
                appendFunctionResponse(pendingFunctionResponses, entry,
                        functionNamesByCallId, supportsMultimodalResults, nativeIds.contains(entry.toolCallId()));
                continue;
            }
            // A new visible turn begins a new response group; never merge
            // function results across separate model tool-call iterations.
            pendingFunctionResponses = null;
            if (entry.toolCalls() != null) {
                rememberFunctionNames(entry.toolCalls(), functionNamesByCallId);
            }
            if (entry.content() == null && entry.toolCalls() == null) {
                continue;
            }
            ObjectNode msg = contents.addObject();
            msg.put("role", mapRole(entry.role()));
            nativeIds.clear();
            ArrayNode original = state == null ? null : state.parts(entry);
            if (original != null) {
                msg.set("parts", original);
                for (JsonNode part : original) {
                    var id = part.path("functionCall").get("id");
                    if (id != null) nativeIds.add(id.asString());
                }
                continue;
            }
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

    private void appendFunctionResponse(ArrayNode parts,
                                        MessageEntry entry,
                                        Map<String, String> functionNamesByCallId,
                                        boolean supportsMultimodalResults, boolean nativeId) {
        if (entry.toolCallId() == null) {
            log.warn("Skipping TOOL message with null toolCallId in Google request");
            return;
        }
        ObjectNode frPart = parts.addObject();
        ObjectNode functionResponse =
                frPart.putObject("functionResponse");
        if (nativeId) functionResponse.put("id", entry.toolCallId());
        functionResponse.put("name", functionNamesByCallId
                .getOrDefault(entry.toolCallId(), entry.toolCallId()));
        ObjectNode response = functionResponse.putObject("response");
        if (entry.content() != null) {
            response.put("content", entry.content());
        }
        var rich = entry.richToolContent();
        if (rich == null) return;
        if (rich.structuredContent() != null
                && rich.structuredContent().isObject()) {
            response.set("structuredContent", rich.structuredContent().deepCopy());
        }
        // Multimodal function response parts are supported only by Gemini 3+
        // (preview). Keep a textual fallback for older Gemini models.
        if (!supportsMultimodalResults || rich.content() == null) return;
        ArrayNode richParts = functionResponse.putArray("parts");
        for (var item : rich.content()) {
            if (item == null || item.raw() == null) continue;
            var raw = item.raw();
            String mime;
            String data;
            if ("image".equals(item.type())) {
                mime = raw.path("mimeType").asString("");
                data = raw.path("data").asString("");
                if (!(mime.equals("image/jpeg") || mime.equals("image/png")
                        || mime.equals("image/webp"))) {
                    continue;
                }
            } else if ("resource".equals(item.type())) {
                var embedded = raw.path("resource");
                mime = embedded.path("mimeType").asString("");
                data = embedded.path("blob").asString("");
                if (!"application/pdf".equals(mime)) continue;
            } else {
                // Audio has no documented native functionResponse MIME
                // support; it remains available in the bounded text fallback.
                continue;
            }
            if (data.isBlank() || data.length() > 1_000_000
                    || !data.matches("[A-Za-z0-9+/]*={0,2}")) {
                continue;
            }
            ObjectNode inline = richParts.addObject().putObject("inlineData");
            inline.put("mimeType", mime);
            inline.put("data", data);
        }
        if (richParts.isEmpty()) {
            functionResponse.remove("parts");
        }
    }

    /**
     * Tool-loop history uses OpenAI-compatible function{name,arguments}.
     * Gemini requires functionCall{name,args}. Legacy Gemini-shaped input
     * remains supported.
     */
    private void appendFunctionCalls(ArrayNode parts,
                                     String toolCallsJson) {
        try {
            JsonNode calls = objectMapper.readTree(toolCallsJson);
            if (calls == null || !calls.isArray()) return;
            for (JsonNode call : calls) {
                JsonNode fn = call.has("function") ? call.get("function") : call;
                JsonNode nameNode = fn.get("name");
                if (nameNode == null || !nameNode.isString()
                        || nameNode.asString().isBlank()) {
                    throw new IllegalArgumentException("Missing Gemini function name");
                }
                JsonNode args = fn.get("args");
                if (args == null) {
                    JsonNode encoded = fn.get("arguments");
                    if (encoded != null && encoded.isString()) {
                        args = encoded.asString().isBlank()
                                ? objectMapper.createObjectNode()
                                : objectMapper.readTree(encoded.asString());
                    } else if (encoded != null) {
                        args = encoded;
                    }
                }
                if (args != null && !args.isObject()) {
                    throw new IllegalArgumentException(
                            "Gemini function arguments must be a JSON object");
                }
                ObjectNode functionCall = parts.addObject().putObject("functionCall");
                functionCall.put("name", nameNode.asString());
                functionCall.set("args", args != null
                        ? args : objectMapper.createObjectNode());
            }
        } catch (Exception e) {
            // Never send a half-translated function to the provider.
            throw new IllegalArgumentException(
                    "Cannot translate stored function calls for Gemini", e);
        }
    }

    private void rememberFunctionNames(String toolCallsJson,
                                       Map<String, String> namesById) {
        try {
            JsonNode calls = objectMapper.readTree(toolCallsJson);
            if (calls == null || !calls.isArray()) return;
            for (JsonNode call : calls) {
                JsonNode id = call.get("id");
                JsonNode fn = call.has("function") ? call.get("function") : call;
                JsonNode name = fn.get("name");
                if (id != null && id.isString() && name != null && name.isString()) {
                    namesById.put(id.asString(), name.asString());
                }
            }
        } catch (Exception e) {
            throw new IllegalArgumentException(
                    "Cannot resolve stored Gemini function-call identities", e);
        }
    }

    private void buildGenerationConfig(ObjectNode root, ChatCompletionRequest request,
                                       java.util.Set<ModelCapability> flags) {
        ObjectNode config = objectMapper.createObjectNode();
        boolean hasConfig = false;

        if (request.maxOutputTokens() != null) {
            config.put("maxOutputTokens",
                    request.maxOutputTokens());
            hasConfig = true;
        }

        SamplingParameters params = request.samplingParameters();
        if (request.thinkingBudget() != null && !flags.contains(ModelCapability.THINKING_LEVEL)) {
            config.putObject("thinkingConfig").put("thinkingBudget", request.thinkingBudget());
            hasConfig = true;
        }
        if (params != null && !flags.contains(ModelCapability.RESTRICTED_SAMPLING)) {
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
                            List<ToolDefinition> tools, boolean jsonSchema) {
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
                    decl.set(jsonSchema ? "parametersJsonSchema" : "parameters",
                            objectMapper.readTree(
                                    tool.parametersSchema()));
                } catch (Exception e) {
                    log.warn("Failed to parse tool parameters schema");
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
            return FinishReason.ERROR;
        }
        return switch (reason.toUpperCase(Locale.ROOT)) {
            case "STOP" -> FinishReason.STOP;
            case "MAX_TOKENS" -> FinishReason.LENGTH;
            case "SAFETY", "RECITATION", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII", "IMAGE_SAFETY" -> FinishReason.CONTENT_FILTER;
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
