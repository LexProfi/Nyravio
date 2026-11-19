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

import ai.evacortex.nyravio.net.BoundedBodyHandler;
import ai.evacortex.nyravio.net.OutboundEndpointValidator;
import ai.evacortex.nyravio.llm.AuthStrategy;
import ai.evacortex.nyravio.llm.ProviderConnection;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
public class OpenAiImageAdapter implements ImageGenerationProviderAdapter {

    private static final Logger log =
            LoggerFactory.getLogger(OpenAiImageAdapter.class);

    private static final String PROVIDER_NAME = "openai";
    private static final String IMAGES_PATH = "/v1/images/generations";
    private static final Duration DEFAULT_CONNECT_TIMEOUT =
            Duration.ofSeconds(5);

    private static final Set<String> SUPPORTED_MODELS =
            Set.of("dall-e-3", "dall-e-2");
    private static final List<String> SUPPORTED_SIZES =
            List.of("1024x1024", "1024x1792", "1792x1024");
    private static final Set<String> DALLE2_SIZES =
            Set.of("256x256", "512x512", "1024x1024");

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final OutboundEndpointValidator endpointValidator;

    @Autowired
    public OpenAiImageAdapter(ObjectMapper objectMapper,
                               OutboundEndpointValidator endpointValidator) {
        this.objectMapper = objectMapper;
        this.endpointValidator = endpointValidator;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(DEFAULT_CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    OpenAiImageAdapter(ObjectMapper objectMapper, HttpClient httpClient) {
        this.objectMapper = objectMapper;
        this.endpointValidator = null;
        this.httpClient = httpClient;
    }

    @Override
    public String providerName() {
        return PROVIDER_NAME;
    }

    @Override
    public boolean supports(String modelId) {
        return modelId != null && SUPPORTED_MODELS.contains(modelId);
    }

    @Override
    public List<String> supportedSizes() {
        return SUPPORTED_SIZES;
    }

    @Override
    public ImageGenerationResult generate(ImageGenerationRequest request,
                                          ProviderConnection connection) {
        String modelId = resolveModel(request.modelId());
        String size = normalizeSize(modelId, request.size());
        String quality = normalizeQuality(modelId, request.quality());
        String style = normalizeStyle(modelId, request.style());
        int count = resolveCount(modelId, request.count());

        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", modelId);
        body.put("prompt", request.prompt());
        body.put("size", size);
        body.put("n", count);
        body.put("response_format", "b64_json");

        if ("dall-e-3".equals(modelId)) {
            body.put("quality", quality);
            body.put("style", style);
        }

        try {
            String requestBody = objectMapper.writeValueAsString(body);
            String endpoint = resolveEndpoint(connection);

            Duration readTimeout = Duration.ofSeconds(
                    connection.timeouts() != null
                            && connection.timeouts().readSeconds() != null
                            ? connection.timeouts().readSeconds() : 60);

            HttpRequest.Builder httpBuilder = HttpRequest.newBuilder()
                    .uri(URI.create(endpoint))
                    .header("Content-Type", "application/json")
                    .timeout(readTimeout)
                    .POST(HttpRequest.BodyPublishers.ofString(requestBody));

            applyAuth(httpBuilder, connection);

            HttpResponse<String> response = httpClient.send(
                    httpBuilder.build(),
                    BoundedBodyHandler.ofString(16_777_216));

            if (response.statusCode() >= 400) {
                log.warn("OpenAI image API returned HTTP {}",
                        response.statusCode());
                throw new ImageGenerationException(
                        "Image generation provider returned HTTP "
                                + response.statusCode());
            }

            return parseResponse(response.body(), size);
        } catch (ImageGenerationException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ImageGenerationException(
                    "Image generation interrupted", e);
        } catch (Exception e) {
            log.warn("Failed to call OpenAI image API");
            throw new ImageGenerationException(
                    "Image generation failed due to a provider "
                            + "communication error", e);
        }
    }

    private ImageGenerationResult parseResponse(String responseBody,
                                                 String requestedSize) {
        JsonNode root = objectMapper.readTree(responseBody);
        JsonNode dataArray = root.get("data");

        if (dataArray == null || !dataArray.isArray() || dataArray.isEmpty()) {
            throw new ImageGenerationException(
                    "OpenAI response contained no image data");
        }

        int[] dims = parseDimensions(requestedSize);
        List<GeneratedImageData> images = new ArrayList<>();

        for (JsonNode entry : dataArray) {
            JsonNode b64Node = entry.get("b64_json");
            if (b64Node == null || b64Node.isNull()) {
                log.warn("Skipping image entry without b64_json data");
                continue;
            }

            byte[] imageBytes;
            try {
                imageBytes = Base64.getDecoder().decode(b64Node.asString());
            } catch (IllegalArgumentException e) {
                log.warn("Skipping image entry with malformed base64 data", e);
                continue;
            }
            String mimeType = detectMimeType(imageBytes);
            String revisedPrompt = null;
            JsonNode revisedNode = entry.get("revised_prompt");
            if (revisedNode != null && !revisedNode.isNull()) {
                revisedPrompt = revisedNode.asString();
            }

            images.add(new GeneratedImageData(
                    imageBytes, mimeType, dims[0], dims[1], revisedPrompt));
        }

        if (images.isEmpty()) {
            throw new ImageGenerationException(
                    "OpenAI response contained no decodable images");
        }

        return new ImageGenerationResult(images);
    }

    private String resolveModel(String modelId) {
        if (modelId != null && SUPPORTED_MODELS.contains(modelId)) {
            return modelId;
        }
        return "dall-e-3";
    }

    private String normalizeSize(String modelId, String size) {
        if ("dall-e-2".equals(modelId)) {
            return DALLE2_SIZES.contains(size) ? size : "1024x1024";
        }
        return SUPPORTED_SIZES.contains(size) ? size : "1024x1024";
    }

    private String normalizeQuality(String modelId, String quality) {
        if ("dall-e-2".equals(modelId)) {
            return "standard";
        }
        if ("high-definition".equals(quality) || "hd".equals(quality)) {
            return "hd";
        }
        return "standard";
    }

    private String normalizeStyle(String modelId, String style) {
        if ("dall-e-2".equals(modelId)) {
            return "natural";
        }
        if ("stylized".equals(style) || "vivid".equals(style)) {
            return "vivid";
        }
        return "natural";
    }

    private int resolveCount(String modelId, int count) {
        if ("dall-e-3".equals(modelId)) {
            return 1;
        }
        return Math.max(1, Math.min(count, 4));
    }

    private String resolveEndpoint(ProviderConnection connection) {
        String baseUrl = connection.baseUrl();
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = "https://api.openai.com";
        }
        if (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        String endpoint = baseUrl + IMAGES_PATH;
        // Admin-configured image endpoints may be local (self-hosted),
        // so allow private networks.
        if (endpointValidator != null) {
            endpointValidator.validate(endpoint, true);
        }
        return endpoint;
    }

    private void applyAuth(HttpRequest.Builder builder,
                            ProviderConnection connection) {
        String credential = connection.credential();
        AuthStrategy strategy = connection.authStrategy();
        if (strategy == null) {
            strategy = AuthStrategy.BEARER_TOKEN;
        }

        if ((credential == null || credential.isBlank())
                && strategy != AuthStrategy.NONE) {
            throw new ImageGenerationException(
                    "Provider connection has no credential configured");
        }

        if (credential == null || credential.isBlank()) {
            return;
        }

        switch (strategy) {
            case BEARER_TOKEN, CLOUD_KEY_VERSIONED ->
                    builder.header("Authorization", "Bearer " + credential);
            case CUSTOM_HEADER ->
                    builder.header("X-Api-Key", credential);
            case MCP_OAUTH -> throw new ImageGenerationException(
                    "MCP OAuth authentication is not valid for image providers");
            case NONE -> { }
        }
    }

    private static String detectMimeType(byte[] data) {
        if (data.length >= 4) {
            if (data[0] == (byte) 0x89 && data[1] == 0x50
                    && data[2] == 0x4E && data[3] == 0x47) {
                return "image/png";
            }
            if (data[0] == (byte) 0xFF && data[1] == (byte) 0xD8) {
                return "image/jpeg";
            }
        }
        if (data.length >= 12
                && data[0] == 0x52 && data[1] == 0x49
                && data[2] == 0x46 && data[3] == 0x46
                && data[8] == 0x57 && data[9] == 0x45
                && data[10] == 0x42 && data[11] == 0x50) {
            return "image/webp";
        }
        return "image/png";
    }

    private static int[] parseDimensions(String size) {
        if (size != null && size.contains("x")) {
            String[] parts = size.split("x", 2);
            try {
                return new int[]{
                        Integer.parseInt(parts[0]),
                        Integer.parseInt(parts[1])
                };
            } catch (NumberFormatException ignored) {
                // fall through
            }
        }
        return new int[]{1024, 1024};
    }

    private static String truncateBody(String body) {
        if (body == null) {
            return "";
        }
        return body.length() > 500 ? body.substring(0, 500) + "..." : body;
    }
}
