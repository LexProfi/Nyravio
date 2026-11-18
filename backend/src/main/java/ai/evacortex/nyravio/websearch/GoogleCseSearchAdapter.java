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
public class GoogleCseSearchAdapter implements WebSearchProviderAdapter {

    private static final Logger log =
            LoggerFactory.getLogger(GoogleCseSearchAdapter.class);

    private static final String PROVIDER_NAME = "google_cse";
    private static final String BASE_URL =
            "https://www.googleapis.com/customsearch/v1";
    private static final int GOOGLE_MAX_RESULTS = 10;
    private static final Duration DEFAULT_CONNECT_TIMEOUT =
            Duration.ofSeconds(5);

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    @Autowired
    public GoogleCseSearchAdapter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(DEFAULT_CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    GoogleCseSearchAdapter(ObjectMapper objectMapper, HttpClient httpClient) {
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    @Override
    public String providerName() {
        return PROVIDER_NAME;
    }

    @Override
    public List<WebSearchResult> search(WebSearchRequest request) {
        try {
            String[] parts = parseCredential(request.credential());
            if (parts == null) {
                log.warn("Google CSE credential must be in key:cx format");
                return List.of();
            }

            String apiKey = parts[0];
            String cx = parts[1];
            int num = Math.min(request.maxResults(), GOOGLE_MAX_RESULTS);

            String encoded = URLEncoder.encode(
                    request.query(), StandardCharsets.UTF_8);
            String url = BASE_URL
                    + "?key=" + URLEncoder.encode(
                            apiKey, StandardCharsets.UTF_8)
                    + "&cx=" + URLEncoder.encode(cx, StandardCharsets.UTF_8)
                    + "&q=" + encoded
                    + "&num=" + num;

            HttpRequest httpRequest = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("Accept", "application/json")
                    .timeout(Duration.ofSeconds(request.timeoutSeconds()))
                    .GET()
                    .build();

            HttpResponse<String> response = httpClient.send(
                    httpRequest, BoundedBodyHandler.ofString(2_097_152));

            if (response.statusCode() >= 400) {
                log.warn("Google CSE returned HTTP {}", response.statusCode());
                return List.of();
            }

            return parseResponse(response.body(), request.maxContentLength());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("Google CSE search interrupted");
            return List.of();
        } catch (Exception e) {
            log.warn("Google CSE search failed: {}",
                    sanitizeMessage(e.getMessage()));
            return List.of();
        }
    }

    static String[] parseCredential(String credential) {
        if (credential == null || credential.isBlank()) {
            return null;
        }
        int colonIndex = credential.indexOf(':');
        if (colonIndex <= 0 || colonIndex >= credential.length() - 1) {
            return null;
        }
        return new String[]{
                credential.substring(0, colonIndex),
                credential.substring(colonIndex + 1)
        };
    }

    private List<WebSearchResult> parseResponse(String responseBody,
                                                 int maxContentLength) {
        JsonNode root = objectMapper.readTree(responseBody);
        JsonNode items = root.get("items");
        if (items == null || !items.isArray()) {
            return List.of();
        }

        List<WebSearchResult> output = new ArrayList<>();
        for (JsonNode item : items) {
            String title = textOrEmpty(item, "title");
            String url = textOrEmpty(item, "link");
            String content = TavilySearchAdapter.truncate(
                    textOrEmpty(item, "snippet"), maxContentLength);
            output.add(new WebSearchResult(title, url, content));
        }
        return Collections.unmodifiableList(output);
    }

    private static String sanitizeMessage(String message) {
        if (message == null) {
            return "unknown error";
        }
        if (message.contains("key=") || message.contains("googleapis.com")) {
            return "request failed (details redacted — may contain credentials)";
        }
        return message;
    }

    private static String textOrEmpty(JsonNode node, String field) {
        JsonNode child = node.get(field);
        if (child != null && child.isString()) {
            return child.asString();
        }
        return "";
    }
}
