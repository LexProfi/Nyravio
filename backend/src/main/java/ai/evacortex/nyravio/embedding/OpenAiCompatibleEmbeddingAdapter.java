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
package ai.evacortex.nyravio.embedding;

import ai.evacortex.nyravio.net.SsrfSafeTransport;
import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Embedding adapter that calls any OpenAI-compatible embeddings endpoint.
 *
 * <p>Supports configurable model, dimensions, timeouts, and retries
 * with exponential backoff plus jitter.
 */
final class OpenAiCompatibleEmbeddingAdapter implements EmbeddingAdapter {

    private static final Logger log = LoggerFactory.getLogger(
            OpenAiCompatibleEmbeddingAdapter.class);

    private static final long BASE_RETRY_DELAY_MS = 1_000L;
    private static final long MAX_RETRY_DELAY_MS = 30_000L;

    private final URI endpoint;
    private final SsrfSafeTransport transport;
    private final ScheduledExecutorService scheduler;
    private final boolean allowPrivateNetworks;
    private final ObjectMapper objectMapper;
    private final String model;
    private final int dimensions;
    private final int maxRetries;
    private final long timeoutNanos;
    private final String spaceRevision;

    OpenAiCompatibleEmbeddingAdapter(String baseUrl, String model, int dimensions,
                                     int timeoutSeconds, int maxRetries, ObjectMapper objectMapper,
                                     SsrfSafeTransport transport, ScheduledExecutorService scheduler,
                                     boolean allowPrivateNetworks, String spaceRevision) {
        this.endpoint = URI.create(baseUrl.replaceFirst("/+$", "") + "/v1/embeddings");
        this.transport = transport;
        this.scheduler = scheduler;
        this.allowPrivateNetworks = allowPrivateNetworks;
        this.objectMapper = objectMapper;
        this.model = model;
        this.dimensions = dimensions;
        this.maxRetries = maxRetries;
        this.timeoutNanos = TimeUnit.SECONDS.toNanos(timeoutSeconds);
        this.spaceRevision = spaceRevision;
    }

    @Override
    public String spaceRevision() {
        return spaceRevision;
    }

    @Override
    public float[] encode(String text) {
        return encode(text, System.nanoTime() + timeoutNanos, ignored -> {});
    }

    @Override
    public float[] encode(String text, long deadlineNanos, Consumer<Runnable> onCancel) {
        long now = System.nanoTime();
        long deadline = now + Math.min(deadlineNanos - now, timeoutNanos);
        float[] result = encodeBatch(List.of(text), deadline, onCancel).getFirst();
        if (result == null) {
            throw new EmbeddingException("Encoding returned no valid vector");
        }
        return result;
    }

    @Override
    public List<float[]> encodeBatch(List<String> texts) {
        return encodeBatch(texts, System.nanoTime() + timeoutNanos, ignored -> {});
    }

    private List<float[]> encodeBatch(List<String> texts, long deadline, Consumer<Runnable> onCancel) {
        if (texts.isEmpty()) {
            return List.of();
        }
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        onCancel.accept(() -> cancelled.set(true));
        requireActive(deadline, cancelled);
        String requestBody = buildRequestBody(texts);
        String responseBody = callWithRetry(requestBody, deadline, onCancel, cancelled);
        var vectors = parseResponse(responseBody, texts.size());
        requireActive(deadline, cancelled);
        return vectors;
    }

    @Override
    public int dimensions() {
        return dimensions;
    }

    @Override
    public String modelId() {
        return model;
    }

    private String buildRequestBody(List<String> texts) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("model", model);

        if (texts.size() == 1) {
            root.put("input", texts.getFirst());
        } else {
            ArrayNode inputArray = root.putArray("input");
            for (String text : texts) {
                inputArray.add(text);
            }
        }

        if (dimensions > 0) {
            root.put("dimensions", dimensions);
        }

        return objectMapper.writeValueAsString(root);
    }

    private String callWithRetry(String requestBody, long deadline, Consumer<Runnable> onCancel,
                                 java.util.concurrent.atomic.AtomicBoolean cancelled) {
        Exception lastException = null;
        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            long remaining = requireActive(deadline, cancelled);
            var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofNanos(remaining))
                    .header("Content-Type", "application/json").header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(requestBody)).build();
            try {
                var response = transport.sendBoundedUntil(request, deadline, 2_097_152,
                        allowPrivateNetworks, scheduler, onCancel);
                requireActive(deadline, cancelled);
                int status = response.statusCode();
                if (status >= 200 && status < 300 && !response.body().isBlank()) {
                    return response.body();
                }
                if (status >= 400 && status < 500 && status != 429) {
                    throw new EmbeddingException("Embedding endpoint rejected the request");
                }
                lastException = new java.io.IOException("Unexpected embedding HTTP response: " + status);
            } catch (java.io.IOException e) {
                lastException = e;
                for (Throwable cause = e; cause != null; cause = cause.getCause()) {
                    if (cause instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
            remaining = requireActive(deadline, cancelled);
            if (attempt < maxRetries) {
                long delay = TimeUnit.MILLISECONDS.toNanos(calculateRetryDelay(attempt));
                if (delay >= remaining) {
                    break;
                }
                try {
                    Thread.sleep(Duration.ofNanos(delay));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new EmbeddingException("Embedding interrupted during retry", e);
                }
            }
        }
        throw new EmbeddingException("Embedding call failed", lastException);
    }

    private static long requireActive(long deadline, java.util.concurrent.atomic.AtomicBoolean cancelled) {
        long remaining = deadline - System.nanoTime();
        if (cancelled.get() || Thread.currentThread().isInterrupted() || remaining <= 0) {
            throw new EmbeddingException("Embedding cancelled or expired");
        }
        return remaining;
    }

    private List<float[]> parseResponse(String responseBody, int expectedCount) {
        JsonNode root = objectMapper.readTree(responseBody);

        JsonNode errorNode = root.get("error");
        if (errorNode != null && !errorNode.isNull()) {
            String msg = errorNode.has("message")
                    ? errorNode.get("message").asString()
                    : errorNode.toString();
            log.warn("Embedding provider returned error: {}", msg);
            throw new EmbeddingException("Embedding provider returned an error");
        }

        JsonNode dataArray = root.get("data");
        if (dataArray == null || !dataArray.isArray()) {
            throw new EmbeddingException("Invalid embedding response: missing 'data' array");
        }

        List<float[]> results = new ArrayList<>(
                Collections.nCopies(expectedCount, null));

        for (JsonNode item : dataArray) {
            JsonNode indexNode = item.get("index");
            int index = indexNode != null && indexNode.isIntegralNumber() && indexNode.canConvertToInt()
                    ? indexNode.intValue() : -1;
            JsonNode embeddingNode = item.get("embedding");

            if (index < 0 || index >= expectedCount || embeddingNode == null
                    || !embeddingNode.isArray()) {
                continue;
            }

            if (embeddingNode.size() != dimensions) {
                continue;
            }
            float[] vector = new float[dimensions];
            for (int i = 0; i < dimensions; i++) {
                JsonNode value = embeddingNode.get(i);
                vector[i] = value.isNumber() ? value.numberValue().floatValue() : Float.NaN;
            }
            if (VectorSerializer.isValid(vector, dimensions)) {
                results.set(index, vector);
            }
        }

        return results;
    }

    /**
     * Exponential backoff with ±25% jitter.
     * Delay range: [0.75 * base, 1.25 * base].
     */
    private long calculateRetryDelay(int attempt) {
        long base = BASE_RETRY_DELAY_MS * (1L << Math.min(attempt, 20));
        double factor = 0.75 + 0.5 * ThreadLocalRandom.current().nextDouble();
        return Math.min((long) (base * factor), MAX_RETRY_DELAY_MS);
    }

}
