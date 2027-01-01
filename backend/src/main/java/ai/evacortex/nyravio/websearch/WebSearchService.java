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

import ai.evacortex.nyravio.admin.AdminConfigEncryption;
import ai.evacortex.nyravio.admin.AdminConfigService;
import ai.evacortex.nyravio.secret.SecretResolutionService;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
public class WebSearchService {

    private final java.util.concurrent.ScheduledExecutorService scheduler;

    private final Map<String, WebSearchProviderAdapter> adapters;
    private final AdminConfigService adminConfigService;
    private final SecretResolutionService secretResolutionService;
    private final ObjectMapper objectMapper;
    private final AdminConfigEncryption encryption;

    public WebSearchService(
            List<WebSearchProviderAdapter> adapterList,
            AdminConfigService adminConfigService,
            SecretResolutionService secretResolutionService,
            ObjectMapper objectMapper,
            AdminConfigEncryption encryption, java.util.concurrent.ScheduledExecutorService scheduler) {
        this.scheduler = scheduler;
        this.adapters = adapterList.stream()
                .collect(Collectors.toMap(
                        WebSearchProviderAdapter::providerName,
                        Function.identity()));
        this.adminConfigService = adminConfigService;
        this.secretResolutionService = secretResolutionService;
        this.objectMapper = objectMapper;
        this.encryption = encryption;
    }

    public boolean available(WebSearchConfig config) {
        if (!config.usable()) return false;
        if ("searxng".equalsIgnoreCase(config.provider())) return true;
        try {
            String value = resolveCredential(config.credential());
            return !"google_cse".equalsIgnoreCase(config.provider())
                    || GoogleCseSearchAdapter.parseCredential(value) != null;
        } catch (SearchFailure unresolved) {
            return false;
        }
    }

    public WebSearchConfig resolveConfig() {
        return WebSearchConfig.resolve(
                adminConfigService, objectMapper, encryption);
    }

    static String query(WebSearchConfig config, String input) {
        String text = SearchResults.truncate(input.strip().replaceAll("(?U)\\s+", " "), config.maxQueryLength());
        return "brave".equalsIgnoreCase(config.provider()) ? BraveSearchAdapter.limitQuery(text) : text;
    }

    SearchResults search(WebSearchConfig config, String query, Integer maxResults,
                                 ai.evacortex.nyravio.llm.ExecutionControl control) {
        if (!config.usable()) throw new SearchFailure(SearchFailure.Kind.POLICY);
        return execute(config, query, maxResults, control);
    }

    SearchResults check(WebSearchConfig config) {
        return execute(config, "weather", 1, null);
    }

    private SearchResults execute(WebSearchConfig config, String query, Integer maxResults,
                                  ai.evacortex.nyravio.llm.ExecutionControl control) {
        try {
            if (!config.configured()) throw new SearchFailure(SearchFailure.Kind.POLICY);
            if (query == null || query.isBlank()) return SearchResults.empty();
            String truncatedQuery = query(config, query);
            int effectiveMaxResults = maxResults != null && maxResults > 0
                    ? Math.min(maxResults, config.resultCount()) : config.resultCount();

            String providerName = config.provider()
                    .toLowerCase(Locale.ROOT);
            WebSearchProviderAdapter adapter = adapters.get(providerName);
            if (adapter == null) {
                throw new SearchFailure(SearchFailure.Kind.UNAVAILABLE);
            }

            String resolvedCredential = "searxng".equals(providerName) ? "" : resolveCredential(config.credential());
            if (!config.equals(resolveConfig())) throw new SearchFailure(SearchFailure.Kind.POLICY);

            String baseUrl = resolveBaseUrl(config, providerName);

            WebSearchRequest request = new WebSearchRequest(
                    truncatedQuery,
                    effectiveMaxResults,
                    resolvedCredential,
                    baseUrl,
                    config.timeoutSeconds(),
                    config.maxContentLength(), scheduler, control);

            return adapter.search(request);
        } catch (Exception e) {
            throw SearchFailure.classify(e);
        }
    }

    private String resolveCredential(String credentialRef) {
        if (credentialRef == null || credentialRef.isBlank()) {
            return "";
        }
        try {
            return secretResolutionService.resolve(credentialRef);
        } catch (Exception e) {
            throw new SearchFailure(SearchFailure.Kind.AUTHORIZATION);
        }
    }

    private static String resolveBaseUrl(WebSearchConfig config,
                                          String providerName) {
        if ("searxng".equals(providerName)
                && config.selfHostedUrl() != null) {
            return config.selfHostedUrl();
        }
        return null;
    }
}
