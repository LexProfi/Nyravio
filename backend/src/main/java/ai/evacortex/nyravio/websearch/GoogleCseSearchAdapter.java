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
public class GoogleCseSearchAdapter implements WebSearchProviderAdapter {

    private static final Logger log =
            LoggerFactory.getLogger(GoogleCseSearchAdapter.class);

    private static final String PROVIDER_NAME = "google_cse";
    private static final String BASE_URL =
            "https://www.googleapis.com/customsearch/v1";
    private static final int GOOGLE_MAX_RESULTS = 10;
    private static final int MAX_RESPONSE_BYTES = 2_097_152;

    private final ObjectMapper objectMapper;
    private final SsrfSafeTransport transport;

    public GoogleCseSearchAdapter(ObjectMapper objectMapper,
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
        try {
            String[] parts = parseCredential(request.credential());
            if (parts == null) {
                log.warn("Google CSE credential must be in key:cx format");
                throw new SearchFailure(SearchFailure.Kind.AUTHORIZATION);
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

            if (url.length() > 2048) throw new SearchFailure(SearchFailure.Kind.POLICY);
            HttpRequest httpRequest = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("Accept", "application/json")
                    .timeout(Duration.ofSeconds(request.timeoutSeconds()))
                    .GET()
                    .build();

            HttpResponse<String> response = request.send(transport, httpRequest, MAX_RESPONSE_BYTES, false);

            SearchFailure.checkStatus(response.statusCode());

            return parseResponse(response.body(), num, request.maxContentLength());
        } catch (Exception e) {
            throw SearchFailure.classify(e);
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

    private List<WebSearchResult> parseResponse(String responseBody, int maxResults,
                                                 int maxContentLength) {
        JsonNode root = objectMapper.readTree(responseBody);
        if (root == null || !root.isObject() || root.has("error")) {
            throw new SearchFailure(SearchFailure.Kind.INVALID_RESPONSE);
        }
        JsonNode items = root.get("items");
        if (items == null && "0".equals(root.path("searchInformation").path("totalResults").asString(""))) {
            return List.of();
        }
        if (items == null || !items.isArray()) {
            throw new SearchFailure(SearchFailure.Kind.INVALID_RESPONSE);
        }

        return SearchResults.read(items, maxResults, maxContentLength, "link", "snippet");
    }
}
