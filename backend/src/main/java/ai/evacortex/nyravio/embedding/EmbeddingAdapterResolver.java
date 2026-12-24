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
import ai.evacortex.nyravio.net.OutboundEndpointValidator;
import ai.evacortex.nyravio.net.SsrfSafeTransport;
import ai.evacortex.nyravio.startup.ExternalServiceUrlProperties;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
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
 * <p>Adapter instances are cached by their effective encoder and transport settings.
 * A missing URL (both per-tenant and system-wide) means the built-in
 * retrieval tier is unavailable — this is not an error.
 */
@Component
public class EmbeddingAdapterResolver {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingAdapterResolver.class);

    static final String CONFIG_KEY = "embedding.endpoint";
    private static final int MAX_CACHED_ADAPTERS = 256;

    private final AdminConfigRepository adminConfigRepository;
    private final ExternalServiceUrlProperties serviceUrls;
    private final EmbeddingProperties embeddingProperties;
    private final ObjectMapper objectMapper;
    private final OutboundEndpointValidator endpointValidator;
    private final SsrfSafeTransport transport;
    private final ScheduledExecutorService deadlineScheduler;

    private final ConcurrentHashMap<EncoderConfig, CachedAdapter> adapterCache =
            new ConcurrentHashMap<>();

    private record EncoderConfig(String url, String model, int dimensions, String revision,
                                 boolean allowPrivateNetworks) {}

    record CachedAdapter(EmbeddingAdapter adapter, Instant createdAt) {}


    public EmbeddingAdapterResolver(AdminConfigRepository adminConfigRepository,
                                    ExternalServiceUrlProperties serviceUrls,
                                    EmbeddingProperties embeddingProperties,
                                    ObjectMapper objectMapper,
                                    OutboundEndpointValidator endpointValidator,
                                    SsrfSafeTransport transport,
                                    @Qualifier("deadlineScheduler") ScheduledExecutorService deadlineScheduler) {
        this.adminConfigRepository = adminConfigRepository;
        this.serviceUrls = serviceUrls;
        this.embeddingProperties = embeddingProperties;
        this.objectMapper = objectMapper;
        this.endpointValidator = endpointValidator;
        this.transport = transport;
        this.deadlineScheduler = deadlineScheduler;
    }

    /**
     * Resolves the embedding adapter for the given tenant.
     *
     * @return the adapter, or empty if embedding is not configured
     */
    public Optional<EmbeddingAdapter> resolve(String tenantId) {
        EncoderConfig effective = resolveEncoder(tenantId);
        if (effective.url() == null || effective.url().isBlank()) {
            return Optional.empty();
        }

        long ttlSeconds = embeddingProperties.cacheTtlSeconds();
        CachedAdapter cached = adapterCache.compute(effective, (config, existing) -> {
            if (existing != null && existing.createdAt()
                    .plusSeconds(ttlSeconds).isAfter(Instant.now())) {
                return existing;
            }
            return new CachedAdapter(createAdapter(config), Instant.now());
        });
        if (adapterCache.size() > MAX_CACHED_ADAPTERS) {
            evictExpired();
        }
        return Optional.of(cached.adapter());
    }

    @Scheduled(fixedDelay = 120_000)
    void evictExpired() {
        long ttlSeconds = embeddingProperties.cacheTtlSeconds();
        Instant cutoff = Instant.now().minusSeconds(ttlSeconds);
        adapterCache.entrySet().removeIf(e -> e.getValue().createdAt().isBefore(cutoff));
        if (adapterCache.size() > MAX_CACHED_ADAPTERS) {
            adapterCache.entrySet().stream()
                    .sorted((a, b) -> a.getValue().createdAt().compareTo(b.getValue().createdAt()))
                    .limit(Math.max(1, adapterCache.size() - MAX_CACHED_ADAPTERS + 1))
                    .map(Map.Entry::getKey)
                    .toList()
                    .forEach(adapterCache::remove);
        }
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

    public int batchSize() {
        return embeddingProperties.batchSize();
    }

    private EncoderConfig resolveEncoder(String tenantId) {
        var override = adminConfigRepository.findByTenantIdAndConfigKey(tenantId, CONFIG_KEY);
        if (override.isEmpty()) {
            return new EncoderConfig(serviceUrls.embeddingUrl(), embeddingProperties.model(),
                    embeddingProperties.dimensions(), embeddingProperties.spaceRevision(),
                    serviceUrls.allowPrivateNetworks());
        }
        String value = override.get().getConfigValue();
        if (value == null || value.isBlank()) {
            throw new EmbeddingException("Invalid tenant embedding endpoint");
        }
        String config = value.strip();
        if (!config.startsWith("{")) {
            return new EncoderConfig(config, embeddingProperties.model(), embeddingProperties.dimensions(), null, false);
        }
        JsonNode node = objectMapper.readTree(config);
        String url = optionalString(node, "url");
        String model = optionalString(node, "model");
        String revision = optionalString(node, "spaceRevision");
        JsonNode dimensions = node.get("dimensions");
        if (url == null || (dimensions != null && (!dimensions.isIntegralNumber()
                || !dimensions.canConvertToInt() || dimensions.intValue() < 1 || dimensions.intValue() > 16_384))) {
            throw new EmbeddingException("Invalid tenant embedding encoder configuration");
        }
        return new EncoderConfig(url, model == null ? embeddingProperties.model() : model,
                dimensions == null ? embeddingProperties.dimensions() : dimensions.intValue(), revision, false);
    }

    private static String optionalString(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null) {
            return null;
        }
        if (!value.isString() || value.asString().isBlank()) {
            throw new EmbeddingException("Invalid tenant embedding field: " + field);
        }
        return value.asString().strip();
    }

    private EmbeddingAdapter createAdapter(EncoderConfig config) {
        var endpoint = endpointValidator.validate(config.url(), config.allowPrivateNetworks());
        if (endpoint.getRawQuery() != null) {
            throw new EmbeddingException("Embedding base URL must not contain a query");
        }
        return new OpenAiCompatibleEmbeddingAdapter(config.url(), config.model(), config.dimensions(),
                embeddingProperties.timeoutSeconds(), embeddingProperties.maxRetries(), objectMapper,
                transport, deadlineScheduler, config.allowPrivateNetworks(), config.revision());
    }
}
