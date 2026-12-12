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

import ai.evacortex.nyravio.net.BoundedBodyHandler;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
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

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String model;
    private final int dimensions;
    private final int maxRetries;
    private final String spaceRevision;

    OpenAiCompatibleEmbeddingAdapter(String baseUrl, String model, int dimensions,
                                     int timeoutSeconds, int maxRetries,
                                     ObjectMapper objectMapper) {
        HttpClient httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(Math.min(timeoutSeconds, 30)))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));

        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .defaultHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .defaultHeader("Accept", MediaType.APPLICATION_JSON_VALUE)
                .build();
        this.objectMapper = objectMapper;
        this.model = model;
        this.dimensions = dimensions;
        this.maxRetries = maxRetries;
        this.spaceRevision = model;
    }

    OpenAiCompatibleEmbeddingAdapter(String baseUrl, String model, int dimensions,
                                     int timeoutSeconds, int maxRetries,
                                     ObjectMapper objectMapper,
                                     RestClient safeRestClient) {
        this(baseUrl, model, dimensions, timeoutSeconds, maxRetries, objectMapper, safeRestClient, null);
    }

    OpenAiCompatibleEmbeddingAdapter(String baseUrl, String model, int dimensions,
                                     int timeoutSeconds, int maxRetries, ObjectMapper objectMapper,
                                     RestClient safeRestClient, String spaceRevision) {
        this.restClient = safeRestClient.mutate()
                .baseUrl(baseUrl)
                .defaultHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .defaultHeader("Accept", MediaType.APPLICATION_JSON_VALUE)
                .build();
        this.objectMapper = objectMapper;
        this.model = model;
        this.dimensions = dimensions;
        this.maxRetries = maxRetries;
        this.spaceRevision = spaceRevision == null || spaceRevision.isBlank() ? model : spaceRevision.strip();
    }

    @Override
    public String spaceRevision() {
        return spaceRevision;
    }

    @Override
    public float[] encode(String text) {
        List<float[]> results = encodeBatch(List.of(text));
        if (results.isEmpty() || results.getFirst() == null) {
            throw new EmbeddingException("Encoding returned no result");
        }
        return results.getFirst();
    }

    @Override
    public List<float[]> encodeBatch(List<String> texts) {
        if (texts.isEmpty()) {
            return List.of();
        }

        String requestBody = buildRequestBody(texts);
        String responseBody = callWithRetry(requestBody);
        return parseResponse(responseBody, texts.size());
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

    private String callWithRetry(String requestBody) {
        Exception lastException = null;

        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            try {
                String response;
                try (InputStream is = restClient.post()
                        .uri("/v1/embeddings")
                        .body(requestBody)
                        .retrieve()
                        .body(InputStream.class)) {
                    response = is == null ? null
                            : new String(BoundedBodyHandler.bounded(is, 2_097_152)
                                    .readAllBytes(), StandardCharsets.UTF_8);
                }

                if (response == null || response.isBlank()) {
                    throw new EmbeddingException("Empty response from embedding service");
                }
                return response;
            } catch (Exception e) {
                lastException = e;
                if (attempt < maxRetries) {
                    long delay = calculateRetryDelay(attempt);
                    log.warn("Embedding call failed (attempt {}/{}), retrying in {}ms: {}",
                            attempt + 1, maxRetries + 1, delay, e.getMessage());
                    sleepQuietly(delay);
                }
            }
        }

        throw new EmbeddingException(
                "Embedding call failed after " + (maxRetries + 1) + " attempts",
                lastException);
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
            int index = item.has("index") ? item.get("index").intValue() : -1;
            JsonNode embeddingNode = item.get("embedding");

            if (index < 0 || index >= expectedCount || embeddingNode == null
                    || !embeddingNode.isArray()) {
                continue;
            }

            float[] vector = new float[embeddingNode.size()];
            for (int i = 0; i < embeddingNode.size(); i++) {
                vector[i] = embeddingNode.get(i).floatValue();
            }

            if (vector.length != dimensions) {
                log.warn("Embedding dimension mismatch: expected={}, actual={}, index={}",
                        dimensions, vector.length, index);
                continue;
            }

            results.set(index, vector);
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

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(Duration.ofMillis(millis));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
