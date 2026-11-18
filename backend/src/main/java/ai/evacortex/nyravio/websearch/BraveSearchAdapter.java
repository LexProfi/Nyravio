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
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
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

@Service
public class BraveSearchAdapter implements WebSearchProviderAdapter {

    private static final Logger log =
            LoggerFactory.getLogger(BraveSearchAdapter.class);

    private static final String PROVIDER_NAME = "brave";
    private static final String BASE_URL =
            "https://api.search.brave.com/res/v1/web/search";
    private static final Duration DEFAULT_CONNECT_TIMEOUT =
            Duration.ofSeconds(5);

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    @Autowired
    public BraveSearchAdapter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(DEFAULT_CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    BraveSearchAdapter(ObjectMapper objectMapper, HttpClient httpClient) {
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    @Override
    public String providerName() {
        return PROVIDER_NAME;
    }

    @Override
    public List<WebSearchResult> search(WebSearchRequest request) {
        if (request.credential() == null || request.credential().isBlank()) {
            log.warn("Brave API credential is not configured; skipping search");
            return List.of();
        }
        try {
            String encoded = URLEncoder.encode(
                    request.query(), StandardCharsets.UTF_8);
            String url = BASE_URL
                    + "?q=" + encoded
                    + "&count=" + request.maxResults();

            HttpRequest httpRequest = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("Accept", "application/json")
                    .header("X-Subscription-Token", request.credential())
                    .timeout(Duration.ofSeconds(request.timeoutSeconds()))
                    .GET()
                    .build();

            HttpResponse<String> response = httpClient.send(
                    httpRequest, BoundedBodyHandler.ofString(2_097_152));

            if (response.statusCode() >= 400) {
                log.warn("Brave API returned HTTP {}", response.statusCode());
                return List.of();
            }

            return parseResponse(response.body(), request.maxContentLength());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("Brave search interrupted");
            return List.of();
        } catch (Exception e) {
            log.warn("Brave search failed: {}", e.getMessage());
            return List.of();
        }
    }

    private List<WebSearchResult> parseResponse(String responseBody,
                                                 int maxContentLength) {
        JsonNode root = objectMapper.readTree(responseBody);
        JsonNode web = root.get("web");
        if (web == null || !web.isObject()) {
            return List.of();
        }
        JsonNode results = web.get("results");
        if (results == null || !results.isArray()) {
            return List.of();
        }

        List<WebSearchResult> output = new ArrayList<>();
        for (JsonNode item : results) {
            String title = textOrEmpty(item, "title");
            String url = textOrEmpty(item, "url");
            String content = TavilySearchAdapter.truncate(
                    textOrEmpty(item, "description"), maxContentLength);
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
}
