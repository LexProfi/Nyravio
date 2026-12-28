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
package ai.evacortex.nyravio.llm;

import ai.evacortex.nyravio.admin.AdminConfigEncryption;
import ai.evacortex.nyravio.admin.AdminConfigService;
import ai.evacortex.nyravio.admin.ConfigUpdatedEvent;
import ai.evacortex.nyravio.model.ModelConnections;
import ai.evacortex.nyravio.net.OutboundEndpointValidator;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;

@Service
public class ProviderCatalogueService implements ModelConnections {

    private static final Logger log =
            LoggerFactory.getLogger(ProviderCatalogueService.class);

    private static final String CONFIG_KEY = "llm.provider.catalogue";

    private final ProviderSecrets providerSecrets;

    private final AdminConfigService adminConfigService;
    private final ObjectMapper objectMapper;
    private final OutboundEndpointValidator endpointValidator;
    private final AdminConfigEncryption encryption;
    private final long cacheTtlSeconds;
    private final int maxCachedTenants;
    private final ConcurrentHashMap<String, CachedCatalogue> catalogueCache =
            new ConcurrentHashMap<>();

    private record CachedCatalogue(String source, List<ProviderConnection> connections, Instant expiresAt) {
        boolean isExpired() {
            return Instant.now().isAfter(expiresAt);
        }
    }

    public ProviderCatalogueService(AdminConfigService adminConfigService,
                                    ObjectMapper objectMapper,
                                    OutboundEndpointValidator endpointValidator,
                                    AdminConfigEncryption encryption,
                                    ProviderCatalogueProperties catalogueProperties,
                                    ProviderSecrets providerSecrets) {
        this.providerSecrets = providerSecrets;
        this.adminConfigService = adminConfigService;
        this.objectMapper = objectMapper;
        this.endpointValidator = endpointValidator;
        this.encryption = encryption;
        this.cacheTtlSeconds = catalogueProperties.cacheTtlSeconds();
        this.maxCachedTenants = catalogueProperties.maxCachedTenants();
    }

    @Override
    @Transactional(readOnly = true)
    public void validateCapabilities(String binding, java.util.Set<ai.evacortex.nyravio.model.ModelCapability> flags) {
        if (binding == null || binding.isBlank() || flags.isEmpty()) return;
        getCatalogue().stream().filter(conn -> Integer.toString(conn.connectionIndex()).equals(binding))
                .findFirst().ifPresent(conn -> ProtocolOption.validate(conn.providerType(), flags));
    }

    @Override
    @Transactional(readOnly = true)
    public Routes availableBindings() {
        Map<String, ProviderConnection> enabled = new LinkedHashMap<>();
        var catalogue = getCatalogue();
        for (ProviderConnection connection : catalogue) {
            if (connection.enabled()) {
                enabled.put(Integer.toString(connection.connectionIndex()), connection);
            }
        }
        return new Routes(!catalogue.isEmpty(), !enabled.isEmpty(), (index, model) -> {
            if (index == null) {
                return enabled.values().stream().anyMatch(connection -> connection.allowsModel(model));
            }
            ProviderConnection connection = enabled.get(index);
            return connection != null && connection.allowsModel(model);
        });
    }

    @Transactional(readOnly = true)
    public List<ProviderConnection> getCatalogue() {
        String tenantId = TenantContext.require();
        // Check the persisted encrypted snapshot even on cache hits. Another
        // application instance can commit a deletion without a local event.
        var entry = adminConfigService.readEntry(CONFIG_KEY);
        if (entry.isEmpty()) return List.of();
        String source = entry.get().getConfigValue();
        CachedCatalogue cached = catalogueCache.get(tenantId);
        if (cached != null && !cached.isExpired() && cached.source().equals(source)) {
            return cached.connections();
        }
        JsonNode node = objectMapper.readTree(source);
        if (!node.isArray()) throw new IllegalStateException("Invalid provider catalogue");
        List<ProviderConnection> raw = objectMapper.convertValue(node,
                objectMapper.getTypeFactory()
                        .constructCollectionType(List.class, ProviderConnection.class));
        List<ProviderConnection> result = raw.stream()
                .map(conn -> {
                    ProviderConnection c = conn;
                    if (c.credential() != null) {
                        c = c.withCredential(encryption.decrypt(c.credential()));
                    }
                    if (c.customHeaders() != null && !c.customHeaders().isEmpty()) {
                        c = c.withCustomHeaders(decryptHeaderValues(c.customHeaders()));
                    }
                    return c;
                })
                .toList();
        catalogueCache.put(tenantId, new CachedCatalogue(source, result, Instant.now().plusSeconds(cacheTtlSeconds)));
        enforceCacheBounds();
        return result;
    }

    @TransactionalEventListener
    public void onConfigUpdated(ConfigUpdatedEvent event) {
        if (CONFIG_KEY.equals(event.getConfigKey())) {
            catalogueCache.remove(event.getTenantId());
        }
    }

    void clearCache() {
        catalogueCache.clear();
    }

    private void enforceCacheBounds() {
        if (catalogueCache.size() <= maxCachedTenants) return;
        evictExpired();
        if (catalogueCache.size() <= maxCachedTenants) return;
        evictOldest();
    }

    @Scheduled(fixedDelay = 120_000)
    void evictExpired() {
        catalogueCache.entrySet().removeIf(e -> e.getValue().isExpired());
    }

    private void evictOldest() {
        catalogueCache.entrySet().stream()
                .sorted((a, b) -> a.getValue().expiresAt().compareTo(b.getValue().expiresAt()))
                .limit(Math.max(1, catalogueCache.size() - maxCachedTenants + 1))
                .map(Map.Entry::getKey)
                .toList()
                .forEach(catalogueCache::remove);
    }

    @Transactional
    public void saveCatalogue(List<ProviderConnection> connections,
                              String updatedBy) {
        for (ProviderConnection conn : connections) {
            if (conn.managedCredential()) providerSecrets.require(TenantContext.require(), conn);
            if (conn.baseUrl() != null && !conn.baseUrl().isBlank()) {
                boolean allowPrivate =
                        conn.providerType() == ProviderType.LOCAL;
                endpointValidator.validate(conn.baseUrl(), allowPrivate);
            }
        }
        List<ProviderConnection> encrypted = connections.stream()
                .map(conn -> {
                    ProviderConnection c = conn;
                    if (c.credential() != null
                            && !c.credential().isBlank()
                            && !encryption.isEncrypted(c.credential())) {
                        c = c.withCredential(encryption.encrypt(c.credential()));
                    }
                    if (c.customHeaders() != null && !c.customHeaders().isEmpty()) {
                        c = c.withCustomHeaders(encryptHeaderValues(c.customHeaders()));
                    }
                    return c;
                })
                .toList();
        ArrayNode arrayNode = objectMapper.valueToTree(encrypted);
        adminConfigService.write(CONFIG_KEY, arrayNode, updatedBy);
        // Cache invalidation is handled by onConfigUpdated after the
        // transaction commits — no manual removal here to avoid a race
        // where another thread re-populates the cache with stale data
        // between the remove and the commit.
    }

    @Transactional(readOnly = true)
    public Optional<ProviderConnection> findConnection(int connectionIndex,
                                                        ProviderType providerType) {
        return getCatalogue().stream()
                .filter(c -> c.connectionIndex() == connectionIndex
                        && c.providerType() == providerType)
                .findFirst();
    }

    private Map<String, String> encryptHeaderValues(Map<String, String> headers) {
        Map<String, String> result = new LinkedHashMap<>();
        headers.forEach((key, value) -> {
            if (value != null && !value.isBlank() && !encryption.isEncrypted(value)) {
                result.put(key, encryption.encrypt(value));
            } else {
                result.put(key, value);
            }
        });
        return result;
    }

    private Map<String, String> decryptHeaderValues(Map<String, String> headers) {
        Map<String, String> result = new LinkedHashMap<>();
        headers.forEach((key, value) -> {
            if (value != null && !value.isBlank()) {
                result.put(key, encryption.decrypt(value));
            } else {
                result.put(key, value);
            }
        });
        return result;
    }
}
