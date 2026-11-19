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
package ai.evacortex.nyravio.websearch;

import ai.evacortex.nyravio.net.BoundedBodyHandler;
import ai.evacortex.nyravio.net.OutboundEndpointValidator;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
public class TavilySearchAdapter implements WebSearchProviderAdapter {

    private static final Logger log =
            LoggerFactory.getLogger(TavilySearchAdapter.class);

    private static final String PROVIDER_NAME = "tavily";
    private static final String DEFAULT_BASE_URL = "https://api.tavily.com";
    private static final Duration DEFAULT_CONNECT_TIMEOUT =
            Duration.ofSeconds(5);

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final OutboundEndpointValidator endpointValidator;

    @Autowired
    public TavilySearchAdapter(ObjectMapper objectMapper,
                                OutboundEndpointValidator endpointValidator) {
        this.objectMapper = objectMapper;
        this.endpointValidator = endpointValidator;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(DEFAULT_CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    TavilySearchAdapter(ObjectMapper objectMapper, HttpClient httpClient,
                         OutboundEndpointValidator endpointValidator) {
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
        this.endpointValidator = endpointValidator;
    }

    @Override
    public String providerName() {
        return PROVIDER_NAME;
    }

    @Override
    public List<WebSearchResult> search(WebSearchRequest request) {
        if (request.credential() == null || request.credential().isBlank()) {
            log.warn("Tavily API credential is not configured; skipping search");
            return List.of();
        }
        try {
            ObjectNode body = objectMapper.createObjectNode();
            body.put("query", request.query());
            body.put("max_results", request.maxResults());

            String requestBody = objectMapper.writeValueAsString(body);
            String baseUrl = request.baseUrl() != null
                    && !request.baseUrl().isBlank()
                    ? request.baseUrl() : DEFAULT_BASE_URL;
            endpointValidator.validate(baseUrl);
            String endpoint = stripTrailingSlash(baseUrl) + "/search";

            HttpRequest httpRequest = HttpRequest.newBuilder()
                    .uri(URI.create(endpoint))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + request.credential())
                    .timeout(Duration.ofSeconds(request.timeoutSeconds()))
                    .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                    .build();

            HttpResponse<String> response = httpClient.send(
                    httpRequest, BoundedBodyHandler.ofString(2_097_152));

            if (response.statusCode() >= 400) {
                log.warn("Tavily API returned HTTP {}", response.statusCode());
                return List.of();
            }

            return parseResponse(response.body(), request.maxContentLength());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("Tavily search interrupted");
            return List.of();
        } catch (Exception e) {
            log.warn("Tavily search failed: {}", e.getMessage());
            return List.of();
        }
    }

    private List<WebSearchResult> parseResponse(String responseBody,
                                                 int maxContentLength) {
        JsonNode root = objectMapper.readTree(responseBody);
        JsonNode results = root.get("results");
        if (results == null || !results.isArray()) {
            return List.of();
        }

        List<WebSearchResult> output = new ArrayList<>();
        for (JsonNode item : results) {
            String title = textOrEmpty(item, "title");
            String url = textOrEmpty(item, "url");
            String content = truncate(
                    textOrEmpty(item, "content"), maxContentLength);
            output.add(new WebSearchResult(title, url, content));
        }
        return Collections.unmodifiableList(output);
    }

    private static String textOrEmpty(JsonNode node, String field) {
        JsonNode child = node.get(field);
        if (child != null && child.isString()) {
            return child.asString();
        }
        return "";
    }

    static String truncate(String text, int maxLength) {
        if (text == null || maxLength <= 0) {
            return "";
        }
        return text.length() <= maxLength
                ? text : text.substring(0, maxLength);
    }

    private static String stripTrailingSlash(String url) {
        return url.endsWith("/")
                ? url.substring(0, url.length() - 1) : url;
    }
}
