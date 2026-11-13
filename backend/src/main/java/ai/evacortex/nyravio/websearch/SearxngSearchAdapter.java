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
public class SearxngSearchAdapter implements WebSearchProviderAdapter {

    private static final Logger log =
            LoggerFactory.getLogger(SearxngSearchAdapter.class);

    private static final String PROVIDER_NAME = "searxng";
    private static final Duration DEFAULT_CONNECT_TIMEOUT =
            Duration.ofSeconds(5);

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    @Autowired
    public SearxngSearchAdapter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(DEFAULT_CONNECT_TIMEOUT)
                .build();
    }

    SearxngSearchAdapter(ObjectMapper objectMapper, HttpClient httpClient) {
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
            if (request.baseUrl() == null || request.baseUrl().isBlank()) {
                log.warn("SearXNG base URL not configured");
                return List.of();
            }

            if (!isAllowedUrl(request.baseUrl())) {
                log.warn("SearXNG base URL rejected by SSRF filter");
                return List.of();
            }

            String encoded = URLEncoder.encode(
                    request.query(), StandardCharsets.UTF_8);
            String url = stripTrailingSlash(request.baseUrl())
                    + "/search?q=" + encoded
                    + "&format=json&pageno=1";

            HttpRequest httpRequest = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("Accept", "application/json")
                    .timeout(Duration.ofSeconds(request.timeoutSeconds()))
                    .GET()
                    .build();

            HttpResponse<String> response = httpClient.send(
                    httpRequest, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() >= 400) {
                log.warn("SearXNG returned HTTP {}", response.statusCode());
                return List.of();
            }

            return parseResponse(
                    response.body(), request.maxResults(),
                    request.maxContentLength());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("SearXNG search interrupted");
            return List.of();
        } catch (Exception e) {
            log.warn("SearXNG search failed: {}", e.getMessage());
            return List.of();
        }
    }

    private List<WebSearchResult> parseResponse(String responseBody,
                                                 int maxResults,
                                                 int maxContentLength) {
        JsonNode root = objectMapper.readTree(responseBody);
        JsonNode results = root.get("results");
        if (results == null || !results.isArray()) {
            return List.of();
        }

        List<WebSearchResult> output = new ArrayList<>();
        for (JsonNode item : results) {
            if (output.size() >= maxResults) {
                break;
            }
            String title = textOrEmpty(item, "title");
            String url = textOrEmpty(item, "url");
            String content = TavilySearchAdapter.truncate(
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

    private static String stripTrailingSlash(String url) {
        return url.endsWith("/")
                ? url.substring(0, url.length() - 1) : url;
    }

    static boolean isAllowedUrl(String url) {
        try {
            URI uri = URI.create(url.strip());
            String scheme = uri.getScheme();
            if (scheme == null || (!"http".equals(scheme) && !"https".equals(scheme))) {
                return false;
            }
            String host = uri.getHost();
            if (host == null) return false;
            host = host.toLowerCase(java.util.Locale.ROOT);
            if ("localhost".equals(host) || "[::1]".equals(host)) return false;
            if (host.startsWith("127.") || "0.0.0.0".equals(host)) return false;
            if ("169.254.169.254".equals(host) || "metadata.google.internal".equals(host)) return false;
            if (host.startsWith("169.254.")) return false;
            if (host.startsWith("10.")) return false;
            if (host.startsWith("192.168.")) return false;
            if (host.startsWith("172.")) {
                String[] parts = host.split("\\.");
                if (parts.length >= 2) {
                    try {
                        int second = Integer.parseInt(parts[1]);
                        if (second >= 16 && second <= 31) return false;
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
