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

import ai.evacortex.nyravio.net.OutboundEndpointValidator;
import ai.evacortex.nyravio.net.SsrfSafeTransport;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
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

    private final ObjectMapper objectMapper;
    private final SsrfSafeTransport transport;
    private final OutboundEndpointValidator endpointValidator;

    @Autowired
    public TavilySearchAdapter(ObjectMapper objectMapper,
                                OutboundEndpointValidator endpointValidator,
                                SsrfSafeTransport transport) {
        this.objectMapper = objectMapper;
        this.endpointValidator = endpointValidator;
        this.transport = transport;
    }

    TavilySearchAdapter(ObjectMapper objectMapper, SsrfSafeTransport transport,
                         OutboundEndpointValidator endpointValidator) {
        this.objectMapper = objectMapper;
        this.transport = transport;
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
            throw new SearchFailure(SearchFailure.Kind.AUTHORIZATION);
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

            HttpResponse<String> response = request.send(transport, httpRequest, 2_097_152, false);

            SearchFailure.checkStatus(response.statusCode());

            return parseResponse(response.body(), request.maxResults(), request.maxContentLength());
        } catch (Exception e) {
            throw SearchFailure.classify(e);
        }
    }

    private List<WebSearchResult> parseResponse(String responseBody, int maxResults,
                                                 int maxContentLength) {
        JsonNode root = objectMapper.readTree(responseBody);
        if (root == null || !root.isObject() || root.has("error") || root.has("detail")) {
            throw new SearchFailure(SearchFailure.Kind.INVALID_RESPONSE);
        }
        JsonNode results = root.get("results");
        if (results == null || !results.isArray()) {
            throw new SearchFailure(SearchFailure.Kind.INVALID_RESPONSE);
        }

        return SearchResults.read(results, maxResults, maxContentLength, "url", "content");
    }
    private static String stripTrailingSlash(String url) {
        return url.strip().replaceFirst("/+$", "");
    }
}
