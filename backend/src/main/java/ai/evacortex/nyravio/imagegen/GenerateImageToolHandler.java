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

    static final String DESCRIPTION =
            "Generate raster images on explicit request. Describe subject, composition and style. Use only "
            + "returned URLs. Prefer Canvas for editable vectors.";

    static final String PARAMETERS_SCHEMA = """
            {"type":"object","properties":{"prompt":{"type":"string","minLength":1,\
            "description":"Subject, composition and style"},\
            "size":{"type":"string","enum":["1024x1024","1024x1792",\
            "1792x1024"],"description":"Preferred pixel size"},\
            "quality":{"type":"string","enum":["standard",\
            "high-definition"],"description":"Image quality tier"},\
            "style":{"type":"string","enum":["natural","stylized"],\
            "description":"Visual style of the generated image"},\
            "count":{"type":"integer","minimum":1,"maximum":4,\
            "description":"Requested count subject to policy"}},\
            "required":["prompt"]}""";

    private static final ToolDefinition DEFINITION =
            new ToolDefinition(TOOL_NAME, DESCRIPTION, PARAMETERS_SCHEMA);

    private final ImageGenerationService imageGenerationService;
    private final ObjectMapper objectMapper;
    private final JsonNode properties;

    public GenerateImageToolHandler(
            ImageGenerationService imageGenerationService,
            ObjectMapper objectMapper) {
        this.imageGenerationService = imageGenerationService;
        this.objectMapper = objectMapper;
        this.properties = objectMapper.readTree(PARAMETERS_SCHEMA).path("properties");
    }

    @Override
    public boolean availableFor(ai.evacortex.nyravio.llm.ChatCompletionRequest request,
                                ai.evacortex.nyravio.llm.ProviderRoute route) {
        return request.auxiliaryFields() != null && request.auxiliaryFields().get("chat_id") != null
                && imageGenerationService.enabled();
    }

    @Override
    public String toolName() {
        return TOOL_NAME;
    }

    @Override
    public ToolDefinition toolDefinition() {
        return DEFINITION;
    }

    @Override
    public ToolExecutionType executionType() {
        return ToolExecutionType.RESULT_BACK;
    }

    @Override
    public CompletableFuture<ToolCallResult> execute(
            AccumulatedToolCall call,
            ToolDispatchContext context) {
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
            if (!BuiltInToolHandler.validChoice(args, properties, "size")
                    || !BuiltInToolHandler.validChoice(args, properties, "style")
                    || !BuiltInToolHandler.validChoice(args, properties, "quality")
                    || args.has("count") && (!number.isIntegralNumber() || !number.canConvertToInt()
                    || number.intValue() < properties.at("/count/minimum").asInt()
                    || number.intValue() > properties.at("/count/maximum").asInt())) {
                return CompletableFuture.completedFuture(new ToolCallResult.Failure(
                        call.toolCallId(), call.name(), "Invalid image options."));
            }
            String prompt = promptNode.asString();
            String size = stringOrNull(args, "size");
            String quality = stringOrNull(args, "quality");
            String style = stringOrNull(args, "style");
            int count = number.asInt(1);

            ImageGenerationServiceRequest serviceRequest =
                    new ImageGenerationServiceRequest(
                            prompt, size, quality, style, count,
                            context.tenantId(), context.userId(),
                            context.conversationId(), null);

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
            log.error("Failed to execute generate_image tool", e);
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Failure(
                            call.toolCallId(), call.name(),
                            "Internal error during image generation"));
        }
    }

    private String formatResult(ImageGenerationServiceResult result) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("status", "success");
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
