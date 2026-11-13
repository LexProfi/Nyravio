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
package ai.evacortex.nyravio.embedding;

import ai.evacortex.nyravio.admin.AdminConfigEntry;
import ai.evacortex.nyravio.admin.AdminConfigRepository;
import ai.evacortex.nyravio.startup.ExternalServiceUrlProperties;
import java.net.URI;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Resolves the effective {@link EmbeddingAdapter} for a given tenant.
 *
 * <p>Per-tenant URL overrides are stored under the {@code embedding.endpoint}
 * admin config key. Falls back to the system-wide
 * {@link ExternalServiceUrlProperties#embeddingUrl()}.
 *
 * <p>Adapter instances are cached per base URL to reuse HTTP clients.
 * A missing URL (both per-tenant and system-wide) means the built-in
 * retrieval tier is unavailable — this is not an error (spec §3.11).
 */
@Component
public class EmbeddingAdapterResolver {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingAdapterResolver.class);

    static final String CONFIG_KEY = "embedding.endpoint";

    private final AdminConfigRepository adminConfigRepository;
    private final ExternalServiceUrlProperties serviceUrls;
    private final EmbeddingProperties embeddingProperties;
    private final ObjectMapper objectMapper;

    private final ConcurrentHashMap<String, CachedAdapter> adapterCache =
            new ConcurrentHashMap<>();

    record CachedAdapter(EmbeddingAdapter adapter, Instant createdAt) {}


    public EmbeddingAdapterResolver(AdminConfigRepository adminConfigRepository,
                                    ExternalServiceUrlProperties serviceUrls,
                                    EmbeddingProperties embeddingProperties,
                                    ObjectMapper objectMapper) {
        this.adminConfigRepository = adminConfigRepository;
        this.serviceUrls = serviceUrls;
        this.embeddingProperties = embeddingProperties;
        this.objectMapper = objectMapper;
    }

    /**
     * Resolves the embedding adapter for the given tenant.
     *
     * @return the adapter, or empty if embedding is not configured
     */
    public Optional<EmbeddingAdapter> resolve(String tenantId) {
        String effectiveUrl = resolveUrl(tenantId);
        if (effectiveUrl == null || effectiveUrl.isBlank()) {
            return Optional.empty();
        }

        long ttlSeconds = embeddingProperties.cacheTtlSeconds();
        CachedAdapter cached = adapterCache.compute(effectiveUrl, (url, existing) -> {
            if (existing != null && existing.createdAt()
                    .plusSeconds(ttlSeconds).isAfter(Instant.now())) {
                return existing;
            }
            return new CachedAdapter(createAdapter(url), Instant.now());
        });
        return Optional.of(cached.adapter());
    }

    /**
     * @return true if an embedding endpoint is configured (system-wide)
     */
    public boolean isConfigured() {
        return serviceUrls.embeddingUrl() != null && !serviceUrls.embeddingUrl().isBlank();
    }

    /**
     * @return the configured embedding dimensions
     */
    public int dimensions() {
        return embeddingProperties.dimensions();
    }

    private String resolveUrl(String tenantId) {
        try {
            Optional<AdminConfigEntry> entry = adminConfigRepository
                    .findByTenantIdAndConfigKey(tenantId, CONFIG_KEY);
            if (entry.isPresent()) {
                String override = extractUrl(entry.get().getConfigValue());
                if (override != null && !override.isBlank()) {
                    if (isBlockedUrl(override)) {
                        log.warn("Per-tenant embedding URL blocked (private/reserved address): tenant={}",
                                tenantId);
                        return serviceUrls.embeddingUrl();
                    }
                    return override;
                }
            }
        } catch (Exception e) {
            log.warn("Failed to read per-tenant embedding config for {}: {}",
                    tenantId, e.getMessage());
        }
        return serviceUrls.embeddingUrl();
    }

    static boolean isBlockedUrl(String url) {
        try {
            URI uri = URI.create(url);
            String scheme = uri.getScheme();
            if (scheme == null || (!scheme.equals("http") && !scheme.equals("https"))) {
                return true;
            }
            String host = uri.getHost();
            if (host == null) return true;
            host = host.toLowerCase(java.util.Locale.ROOT);
            if (host.equals("localhost") || host.equals("[::1]")) return true;
            if (host.startsWith("127.") || host.equals("0.0.0.0")) return true;
            // Cloud metadata
            if (host.equals("169.254.169.254") || host.equals("metadata.google.internal")) return true;
            // Link-local
            if (host.startsWith("169.254.")) return true;
            // Private ranges
            if (host.startsWith("10.")) return true;
            if (host.startsWith("192.168.")) return true;
            if (host.startsWith("172.")) {
                try {
                    int second = Integer.parseInt(host.split("\\.")[1]);
                    if (second >= 16 && second <= 31) return true;
                } catch (NumberFormatException ignored) {}
            }
            return false;
        } catch (Exception e) {
            return true;
        }
    }

    private String extractUrl(String configValue) {
        if (configValue == null || configValue.isBlank()) {
            return null;
        }
        // Config value is either a plain URL string or a JSON object with a "url" field
        String trimmed = configValue.strip();
        if (trimmed.startsWith("{")) {
            try {
                JsonNode node = objectMapper.readTree(trimmed);
                JsonNode urlNode = node.get("url");
                if (urlNode != null && urlNode.isString()) {
                    return urlNode.asString();
                }
            } catch (Exception e) {
                log.warn("Failed to parse embedding config JSON: {}", e.getMessage());
            }
            return null;
        }
        // Treat as plain URL if it looks like one
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            return trimmed;
        }
        return null;
    }

    private EmbeddingAdapter createAdapter(String baseUrl) {
        log.info("Creating embedding adapter for endpoint: {}", baseUrl);
        return new OpenAiCompatibleEmbeddingAdapter(
                baseUrl,
                embeddingProperties.model(),
                embeddingProperties.dimensions(),
                embeddingProperties.timeoutSeconds(),
                embeddingProperties.maxRetries(),
                objectMapper);
    }
}
