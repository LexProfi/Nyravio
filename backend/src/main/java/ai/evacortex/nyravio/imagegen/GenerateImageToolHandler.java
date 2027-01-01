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
package ai.evacortex.nyravio.imagegen;

import ai.evacortex.nyravio.error.RateLimitException;
import ai.evacortex.nyravio.llm.AccumulatedToolCall;
import ai.evacortex.nyravio.llm.ToolCallResult;
import ai.evacortex.nyravio.llm.ToolDefinition;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import ai.evacortex.nyravio.tool.BuiltInToolHandler;
import ai.evacortex.nyravio.tool.ToolExecutionType;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@Service
public class GenerateImageToolHandler implements BuiltInToolHandler {

    private static final Logger log =
            LoggerFactory.getLogger(GenerateImageToolHandler.class);

    static final String TOOL_NAME = "generate_image";

    static final String DESCRIPTION = "Generate raster illustrations or photos only when explicitly requested. "
            + "Never for descriptions, prompt writing, explanations, charts, diagrams, SVG or HTML. "
            + "Preserve exact text, numbers, language and composition. This may incur charges. "
            + "Never retry automatically. Report actual count or failure. Images display inline, omit URLs and IDs.";
    private final ImageGenerationService imageGenerationService;
    private final ObjectMapper objectMapper;
    private final java.util.concurrent.Executor executor;

    public GenerateImageToolHandler(ImageGenerationService service, ObjectMapper mapper,
            @org.springframework.beans.factory.annotation.Qualifier("tenantTaskExecutor") java.util.concurrent.Executor executor) {
        imageGenerationService = service;
        objectMapper = mapper;
        this.executor = executor;
    }

    @Override
    public boolean availableFor(ai.evacortex.nyravio.llm.ChatCompletionRequest request,
                                ai.evacortex.nyravio.llm.ProviderRoute route) {
        if (request.auxiliaryFields() == null || request.auxiliaryFields().get("chat_id") == null
                || request.metadata() == null || request.metadata().provenance() == null) return false;
        var config = imageGenerationService.current();
        return request.metadata().provenance().bindImagePolicy(config) && imageGenerationService.available(config);
    }

    @Override public String toolName() { return TOOL_NAME; }

    @Override public ToolDefinition toolDefinition() { return definition(ImageGenerationConfig.defaults()); }

    @Override
    public ToolDefinition definitionFor(ai.evacortex.nyravio.llm.ChatCompletionRequest request) {
        return definition(request.metadata().provenance().imagePolicy());
    }

    private ToolDefinition definition(ImageGenerationConfig policy) {
        var schema = objectMapper.createObjectNode().put("type", "object").put("additionalProperties", false);
        schema.putArray("required").add("prompt");
        var properties = schema.putObject("properties");
        properties.putObject("prompt").put("type", "string").put("minLength", 1).put("maxLength", 32000);
        properties.putObject("size").put("type", "string").set("enum", objectMapper.valueToTree(policy.allowedSizes()));
        properties.putObject("quality").put("type", "string").set("enum", objectMapper.valueToTree(policy.qualities()));
        properties.putObject("count").put("type", "integer").put("minimum", 1).put("maximum", policy.maxImagesPerRequest());
        return new ToolDefinition(TOOL_NAME, DESCRIPTION, objectMapper.writeValueAsString(schema));
    }

    @Override
    public ToolExecutionType executionType() {
        return ToolExecutionType.RESULT_BACK;
    }

    @Override
    public CompletableFuture<ToolCallResult> execute(
            AccumulatedToolCall call,
            ToolDispatchContext context) {
        return CompletableFuture.supplyAsync(() -> generate(call, context), executor).thenCompose(result -> result);
    }

    private CompletableFuture<ToolCallResult> generate(AccumulatedToolCall call, ToolDispatchContext context) {
        try {
            JsonNode args = objectMapper.readTree(call.arguments());

            JsonNode promptNode = args.get("prompt");
            if (promptNode == null || !promptNode.isString()
                    || promptNode.asString().isBlank()) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Failure(
                                call.toolCallId(), call.name(),
                                "Missing required parameter: prompt"));
            }

            var number = args.path("count");
            var trace = context.dispatchedFacts() == null ? null : context.dispatchedFacts().provenance();
            var policy = trace == null || trace.imagePolicy() == null ? ImageGenerationConfig.defaults() : trace.imagePolicy();
            if (!java.util.Set.of("prompt", "size", "quality", "count").containsAll(args.propertyNames())
                    || args.has("size") && !policy.allowedSizes().contains(args.path("size").asString(""))
                    || args.has("quality") && !policy.qualities().contains(args.path("quality").asString(""))
                    || args.has("count") && (!number.isIntegralNumber() || !number.canConvertToInt()
                    || number.intValue() < 1 || number.intValue() > policy.maxImagesPerRequest())) {
                return CompletableFuture.completedFuture(new ToolCallResult.Failure(
                        call.toolCallId(), call.name(), "Invalid image options."));
            }
            String prompt = promptNode.asString();
            String size = stringOrNull(args, "size");
            String quality = stringOrNull(args, "quality");
            int count = number.asInt(1);

            ImageGenerationServiceRequest serviceRequest =
                    new ImageGenerationServiceRequest(
                            prompt, size, quality, null, count,
                            context.tenantId(), context.userId(),
                            context.conversationId(), null, trace == null ? null : trace.imagePolicy(),
                            context.executionControl(), trace == null ? null : trace.imageSources());

            ImageGenerationServiceResult result =
                    imageGenerationService.generateImages(serviceRequest);

            String content = formatResult(result);
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Success(
                            call.toolCallId(), call.name(), content));

        } catch (RateLimitException e) {
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Failure(
                            call.toolCallId(), call.name(),
                            e.getMessage()));
        } catch (ImageGenerationException e) {
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Failure(
                            call.toolCallId(), call.name(),
                            e.getMessage()));
        } catch (Exception e) {
            log.warn("Image generation could not complete");
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Failure(
                            call.toolCallId(), call.name(),
                            "Internal error during image generation"));
        }
    }

    private String formatResult(ImageGenerationServiceResult result) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("status", result.partial() ? "partial" : "success");
        root.put("imageCount", result.entries().size());

        ArrayNode imagesArray = root.putArray("images");
        for (ImageGenerationResultEntry entry : result.entries()) {
            ObjectNode imageNode = imagesArray.addObject();
            imageNode.put("imageId", entry.imageId());
            imageNode.put("url", "/api/images/" + entry.imageId());
            imageNode.put("mimeType", entry.mimeType());
            imageNode.put("width", entry.width());
            imageNode.put("height", entry.height());
            imageNode.put("byteSize", entry.byteSize());
            if (entry.revisedPrompt() != null) {
                imageNode.put("revisedPrompt", entry.revisedPrompt());
            }
        }

        return objectMapper.writeValueAsString(root);
    }

    private static String stringOrNull(JsonNode args, String field) {
        JsonNode node = args.get(field);
        if (node != null && !node.isNull() && node.isString()) {
            return node.asString();
        }
        return null;
    }
}
