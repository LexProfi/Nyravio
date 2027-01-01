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

import ai.evacortex.nyravio.net.SsrfSafeTransport;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
    private static final int MAX_RESPONSE_BYTES = 2_097_152;

    private final ObjectMapper objectMapper;
    private final SsrfSafeTransport transport;

    public BraveSearchAdapter(ObjectMapper objectMapper,
                               SsrfSafeTransport transport) {
        this.objectMapper = objectMapper;
        this.transport = transport;
    }

    @Override
    public String providerName() {
        return PROVIDER_NAME;
    }

    @Override
    public List<WebSearchResult> search(WebSearchRequest request) {
        if (request.credential() == null || request.credential().isBlank()) {
            log.warn("Brave API credential is not configured; skipping search");
            throw new SearchFailure(SearchFailure.Kind.AUTHORIZATION);
        }
        try {
            String encoded = URLEncoder.encode(
                    limitQuery(request.query()), StandardCharsets.UTF_8);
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

            HttpResponse<String> response = request.send(transport, httpRequest, MAX_RESPONSE_BYTES, false);

            SearchFailure.checkStatus(response.statusCode());

            return parseResponse(response.body(), request.maxResults(), request.maxContentLength());
        } catch (Exception e) {
            throw SearchFailure.classify(e);
        }
    }

    private List<WebSearchResult> parseResponse(String responseBody, int maxResults,
                                                 int maxContentLength) {
        JsonNode root = objectMapper.readTree(responseBody);
        if (root == null || !root.isObject() || root.has("error")) {
            throw new SearchFailure(SearchFailure.Kind.INVALID_RESPONSE);
        }
        JsonNode web = root.get("web");
        if ((web == null || web.isNull()) && "search".equals(root.path("type").asString(""))
                && root.path("query").isObject()) return List.of();
        if (web == null || !web.isObject()) {
            throw new SearchFailure(SearchFailure.Kind.INVALID_RESPONSE);
        }
        JsonNode results = web.get("results");
        if (results == null || !results.isArray()) {
            throw new SearchFailure(SearchFailure.Kind.INVALID_RESPONSE);
        }

        return SearchResults.read(results, maxResults, maxContentLength, "url", "description");
    }
    static String limitQuery(String query) {
        var words = java.util.regex.Pattern.compile("(?U)\\S+").matcher(SearchResults.truncate(query, 600));
        int end = 0;
        for (int i = 0; i < 75 && words.find(); i++) end = words.end();
        return query.substring(0, end).strip();
    }
}
