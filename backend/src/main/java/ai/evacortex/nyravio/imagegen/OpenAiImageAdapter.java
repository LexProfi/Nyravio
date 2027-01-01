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

import ai.evacortex.nyravio.net.OutboundEndpointValidator;
import ai.evacortex.nyravio.net.SsrfSafeTransport;
import ai.evacortex.nyravio.llm.AuthStrategy;
import ai.evacortex.nyravio.llm.ProviderConnection;
import ai.evacortex.nyravio.llm.ProviderType;
import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class OpenAiImageAdapter implements ImageGenerationProviderAdapter {

    private static final String IMAGES_PATH = "/v1/images/generations";
    private static final Set<String> MODELS = Set.of("gpt-image-2.6-flare", "gpt-image-2.6-sunburst",
            "gpt-image-2.5-flare", "gpt-image-2.5-flare-2026-09-08", "gpt-image-2.5-sunburst",
            "gpt-image-2.5-sunburst-2026-09-08", "gpt-image-2", "gpt-image-2-2026-04-21");
    private static final int RESPONSE_LIMIT = 16 * 1024 * 1024;
    private final java.util.concurrent.ScheduledExecutorService scheduler;
    private final ObjectMapper objectMapper;
    private final SsrfSafeTransport transport;
    private final OutboundEndpointValidator endpointValidator;

    @Autowired
    public OpenAiImageAdapter(ObjectMapper objectMapper,
                               OutboundEndpointValidator endpointValidator,
                               SsrfSafeTransport transport,
                               java.util.concurrent.ScheduledExecutorService scheduler) {
        this.scheduler = scheduler;
        this.objectMapper = objectMapper;
        this.endpointValidator = endpointValidator;
        this.transport = transport;
    }

    OpenAiImageAdapter(ObjectMapper objectMapper, SsrfSafeTransport transport) {
        this.objectMapper = objectMapper;
        this.endpointValidator = null;
        this.scheduler = null;
        this.transport = transport;
    }

    @Override
    public String providerName() {
        return "openai";
    }

    @Override
    public boolean supports(String modelId) {
        return modelId != null && MODELS.contains(modelId);
    }

    @Override
    public List<String> supportedSizes() {
        return ImageGenerationConfig.DEFAULT_ALLOWED_SIZES;
    }

    static List<String> qualities(String model) {
        return model.startsWith("gpt-image-2.6-") || model.startsWith("gpt-image-2.5-")
                ? List.of("auto", "low", "medium", "high", "xhigh", "max")
                : List.of("auto", "low", "medium", "high");
    }

    static boolean validModel(String endpoint, String model) {
        String host = URI.create(endpoint).getHost().replaceFirst("[.]$", "");
        return model.matches("[a-zA-Z0-9_./:-]{1,128}") && !model.toLowerCase(java.util.Locale.ROOT).startsWith("dall-e-")
                && (!"api.openai.com".equalsIgnoreCase(host) || MODELS.contains(model));
    }

    static boolean compatible(ProviderConnection connection, String model) {
        if (model == null
                || connection.baseUrl() == null || connection.managedCredential()
                || !connection.enabled() || !connection.allowsModel(model)) return false;
        if (connection.authStrategy() == AuthStrategy.MCP_OAUTH || connection.authStrategy() == AuthStrategy.CLOUD_KEY_VERSIONED
                || connection.authStrategy() != AuthStrategy.NONE
                && (connection.credential() == null || connection.credential().isBlank())) return false;
        try {
            var base = URI.create(connection.baseUrl());
            if (base.getHost() == null || base.getRawUserInfo() != null || base.getQuery() != null
                    || base.getFragment() != null || !Set.of("http", "https").contains(base.getScheme())) return false;
            if (!validModel(connection.baseUrl(), model)) return false;
            if ("api.openai.com".equalsIgnoreCase(base.getHost().replaceFirst("[.]$", ""))) {
                return "https".equals(base.getScheme())
                        && (connection.authStrategy() == null || connection.authStrategy() == AuthStrategy.BEARER_TOKEN);
            }
            return !model.startsWith("gpt-image-") || MODELS.contains(model);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    @Override
    public ImageGenerationResult generate(ImageGenerationRequest request, ProviderConnection connection) {
        HttpRequest outbound;
        try {
            outbound = prepare(request, connection);
        } catch (ImageGenerationException failure) {
            throw new ImageGenerationException.Refused(failure.getMessage());
        } catch (RuntimeException invalid) {
            throw new ImageGenerationException.Refused("Image destination or credentials are invalid.");
        }
        var control = request.control();
        if (Thread.currentThread().isInterrupted() || (control != null && !control.isActive()))
            throw new ImageGenerationException.Refused("Image request cancelled.");
        var timeout = outbound.timeout().orElseThrow();
        boolean local = connection.providerType() == ProviderType.LOCAL;
        try {
            var response = scheduler == null ? transport.sendBounded(outbound, timeout, RESPONSE_LIMIT, local)
                    : transport.sendBoundedUntil(outbound, System.nanoTime() + timeout.toNanos(),
                            RESPONSE_LIMIT, local, scheduler, abort -> { if (control != null) control.onCancel(abort); });
            int status = response.statusCode();
            if (status >= 400 && status < 500 && status != 408) {
                throw new ImageGenerationException.Refused(switch (status) {
                    case 401, 403 -> "Image provider denied access.";
                    case 429 -> "Image provider quota or rate limit reached.";
                    default -> "Image provider declined the request.";
                });
            }
            if (status != 200) throw new ImageGenerationException("UNKNOWN: Image provider outcome is unknown.");
            return parseResponse(response.body(), request);
        } catch (ImageGenerationException e) {
            throw e;
        } catch (ai.evacortex.nyravio.net.BoundedBodyHandler.ResponseTooLargeException oversized) {
            throw new ImageGenerationException("Image response exceeds the local download limit. Charges may apply.");
        } catch (java.io.IOException failure) {
            throw new ImageGenerationException("UNKNOWN: Image provider outcome is unknown.");
        } catch (RuntimeException malformed) {
            throw RasterValidation.invalid();
        }
    }

    private HttpRequest prepare(ImageGenerationRequest request, ProviderConnection connection) {
        if (request.style() != null || !compatible(connection, request.modelId()) || !supportedSizes().contains(request.size())
                || !qualities(request.modelId()).contains(request.quality()) || request.count() < 1 || request.count() > 10
                || request.prompt() == null || request.prompt().isBlank() || request.prompt().length() > 32000
                || !List.of("png", "jpeg").contains(request.format())) {
            throw new ImageGenerationException("Invalid image model, connection or options.");
        }

        String endpoint = connection.endpoint(IMAGES_PATH);
        if (endpointValidator != null) endpointValidator.validate(endpoint, connection.providerType() == ProviderType.LOCAL);
        var body = objectMapper.createObjectNode().put("model", request.modelId()).put("prompt", request.prompt())
                .put("size", request.size()).put("n", request.count()).put("quality", request.quality())
                .put("output_format", request.format());
        var timeouts = connection.timeouts();
        Duration timeout = Duration.ofSeconds(timeouts != null && timeouts.readSeconds() != null
                ? Math.min(timeouts.readSeconds(), request.callTimeoutSeconds()) : request.callTimeoutSeconds());
        var control = request.control();
        if (control != null) {
            var remaining = Duration.between(java.time.Instant.now(), control.deadline());
            if (remaining.compareTo(timeout) < 0) timeout = remaining;
            if (!control.isActive() || !timeout.isPositive()) throw new ImageGenerationException.Refused("Image request cancelled.");
        }
        var builder = HttpRequest.newBuilder(URI.create(endpoint)).header("Content-Type", "application/json")
                .timeout(timeout).POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)));
        applyAuth(builder, connection);
        return builder.build();
    }

    private ImageGenerationResult parseResponse(String raw, ImageGenerationRequest request) {
        var root = objectMapper.readTree(raw);
        var data = root.path("data");
        if (!data.isArray() || data.isEmpty() || data.size() > request.count() || root.has("error")
                || root.has("output_format") && !request.format().equals(root.path("output_format").asString("")))
            throw RasterValidation.invalid();
        var images = new ArrayList<GeneratedImageData>();
        // The wire cap includes JSON. Even without overhead 16 MiB of Base64
        // can represent at most 12 MiB of binary data.
        boolean oversized = false;
        for (var entry : data) {
            var encoded = entry.path("b64_json");
            if (!encoded.isString()) continue;
            if (encoded.asString().length() > (RasterValidation.MAX_BYTES + 2) / 3 * 4) {
                oversized = true;
                continue;
            }
            try {
                byte[] bytes = Base64.getDecoder().decode(encoded.asString());
                if (bytes.length > RasterValidation.MAX_BYTES) {
                    oversized = true;
                    continue;
                }
                var revised = entry.path("revised_prompt");
                var image = RasterValidation.decode(bytes, request.format(), revised.isString()
                        && revised.asString().length() <= 32000 ? revised.asString() : null);
                if (request.size().equals(image.width() + "x" + image.height())) images.add(image);
            } catch (IllegalArgumentException | ImageGenerationException invalidEntry) {
                // Independent raster payloads can fail without invalidating their siblings.
            }
        }
        if (images.isEmpty()) {
            if (oversized) throw new ImageGenerationException("Image exceeds the local file limit. Charges may apply.");
            throw RasterValidation.invalid();
        }
        var usage = root.path("usage");
        return new ImageGenerationResult(images, tokens(usage.path("input_tokens")), tokens(usage.path("output_tokens")),
                tokens(usage.path("total_tokens")), data.size());
    }

    private static Long tokens(JsonNode value) {
        return value.isIntegralNumber() && value.canConvertToLong() && value.longValue() >= 0 ? value.longValue() : null;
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

}
