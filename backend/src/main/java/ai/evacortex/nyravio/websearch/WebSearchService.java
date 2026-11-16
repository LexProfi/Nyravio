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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
public class WebSearchService {

    private static final Logger log =
            LoggerFactory.getLogger(WebSearchService.class);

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
            AdminConfigEncryption encryption) {
        this.adapters = adapterList.stream()
                .collect(Collectors.toMap(
                        WebSearchProviderAdapter::providerName,
                        Function.identity()));
        this.adminConfigService = adminConfigService;
        this.secretResolutionService = secretResolutionService;
        this.objectMapper = objectMapper;
        this.encryption = encryption;
    }

    public boolean isEnabled() {
        return resolveConfig().enabled();
    }

    public WebSearchConfig resolveConfig() {
        return WebSearchConfig.resolve(
                adminConfigService, objectMapper, encryption);
    }

    public List<WebSearchResult> search(String query, Integer maxResults) {
        try {
            WebSearchConfig config = resolveConfig();
            if (!config.enabled()) {
                return List.of();
            }

            if (query == null || query.isBlank()) {
                return List.of();
            }

            String truncatedQuery = query.length() > config.maxQueryLength()
                    ? query.substring(0, config.maxQueryLength())
                    : query;

            int effectiveMaxResults = maxResults != null && maxResults > 0
                    ? maxResults : config.resultCount();

            String providerName = config.provider()
                    .toLowerCase(Locale.ROOT);
            WebSearchProviderAdapter adapter = adapters.get(providerName);
            if (adapter == null) {
                log.warn("No web search adapter found for provider: {}",
                        providerName);
                return List.of();
            }

            String resolvedCredential = resolveCredential(
                    config.credential());

            String baseUrl = resolveBaseUrl(config, providerName);

            WebSearchRequest request = new WebSearchRequest(
                    truncatedQuery,
                    effectiveMaxResults,
                    resolvedCredential,
                    baseUrl,
                    config.timeoutSeconds(),
                    config.maxContentLength());

            return adapter.search(request);
        } catch (Exception e) {
            log.warn("Web search failed: {}", e.getMessage());
            return List.of();
        }
    }

    private String resolveCredential(String credentialRef) {
        if (credentialRef == null || credentialRef.isBlank()) {
            return "";
        }
        try {
            return secretResolutionService.resolve(credentialRef);
        } catch (Exception e) {
            log.warn("Failed to resolve web search credential: {}",
                    e.getMessage());
            return "";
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
