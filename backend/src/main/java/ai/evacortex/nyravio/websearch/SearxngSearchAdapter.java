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
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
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

    private final ObjectMapper objectMapper;
    @org.springframework.beans.factory.annotation.Value("${nyravio.web-search.allow-private-networks:false}")
    private boolean allowPrivate;
    private final SsrfSafeTransport transport;
    private final OutboundEndpointValidator endpointValidator;

    @Autowired
    public SearxngSearchAdapter(ObjectMapper objectMapper,
                                OutboundEndpointValidator endpointValidator,
                                SsrfSafeTransport transport) {
        this.objectMapper = objectMapper;
        this.endpointValidator = endpointValidator;
        this.transport = transport;
    }

    SearxngSearchAdapter(ObjectMapper objectMapper, SsrfSafeTransport transport,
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
    public SearchResults search(WebSearchRequest request) {
        try {
            if (request.baseUrl() == null || request.baseUrl().isBlank()) {
                log.warn("SearXNG base URL not configured");
                throw new SearchFailure(SearchFailure.Kind.UNAVAILABLE);
            }

            URI base = URI.create(request.baseUrl());
            if (base.getRawQuery() != null || base.getRawUserInfo() != null || base.getRawFragment() != null)
                throw new SearchFailure(SearchFailure.Kind.POLICY);
            endpointValidator.validate(request.baseUrl(), allowPrivate);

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

            HttpResponse<String> response = request.send(transport, httpRequest, 2_097_152, allowPrivate);

            if (response.statusCode() == 403) throw new SearchFailure(SearchFailure.Kind.SEARXNG_FORBIDDEN);
            SearchFailure.checkStatus(response.statusCode());

            return parseResponse(
                    response.body(), request.maxResults(),
                    request.maxContentLength());
        } catch (Exception e) {
            throw SearchFailure.classify(e);
        }
    }

    private SearchResults parseResponse(String responseBody,
                                                 int maxResults,
                                                 int maxContentLength) {
        JsonNode root = objectMapper.readTree(responseBody);
        if (root == null || !root.isObject() || root.has("error")) {
            throw new SearchFailure(SearchFailure.Kind.INVALID_RESPONSE);
        }
        JsonNode results = root.get("results");
        if (results == null || !results.isArray()) {
            throw new SearchFailure(SearchFailure.Kind.INVALID_RESPONSE);
        }

        if (results.isEmpty() && root.path("unresponsive_engines").isArray()
                && !root.path("unresponsive_engines").isEmpty()) throw new SearchFailure(SearchFailure.Kind.UNAVAILABLE);
        return SearchResults.read(results, maxResults, maxContentLength, "url", "content");
    }
    private static String stripTrailingSlash(String url) {
        return url.strip().replaceFirst("/+$", "");
    }
}
