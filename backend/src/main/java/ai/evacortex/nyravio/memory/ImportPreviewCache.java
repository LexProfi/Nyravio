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
package ai.evacortex.nyravio.memory;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * In-memory bounded cache for import preview payloads.
 * Max 100 entries, 5-minute TTL per entry.
 * Key: unique preview identifier (UUID), not content digest.
 * Each preview is an independent intent — two previews of the same file
 * receive different keys.
 *
 * Supports lost-response recovery: after a successful confirm, the result
 * is stored back so a retry with the same token returns the same outcome
 * until TTL expiry.
 */
@Component
public class ImportPreviewCache {

    static final int MAX_ENTRIES = 100;
    static final Duration TTL = Duration.ofMinutes(5);

    record CachedPreview(
            String tenantId,
            String userId,
            MemoryImportRequest request,
            ImportPreviewResponse preview,
            Instant expiresAt,
            String contentDigest,
            String operationToken,
            MemoryOperationResult completedResult
    ) {
        boolean isExpired() {
            return Instant.now().isAfter(expiresAt);
        }

        boolean isCompleted() {
            return completedResult != null;
        }
    }

    private final ConcurrentHashMap<String, CachedPreview> cache = new ConcurrentHashMap<>();

    public void put(String key, String tenantId, String userId,
                    MemoryImportRequest request, ImportPreviewResponse preview,
                    String contentDigest, String operationToken) {
        evictExpired();
        if (cache.size() >= MAX_ENTRIES) {
            evictEarliestExpiry();
        }
        cache.put(key, new CachedPreview(
                tenantId, userId, request, preview,
                Instant.now().plus(TTL), contentDigest, operationToken, null));
    }

    public Optional<CachedPreview> get(String token) {
        CachedPreview entry = cache.get(token);
        if (entry == null) {
            return Optional.empty();
        }
        if (entry.isExpired()) {
            cache.remove(token);
            return Optional.empty();
        }
        return Optional.of(entry);
    }

    /**
     * Mark a preview token as completed with the given import result.
     * Retains the entry in cache so lost-response retries return the same outcome.
     */
    public void markCompleted(String token, MemoryOperationResult result) {
        CachedPreview existing = cache.get(token);
        if (existing == null || existing.isExpired()) {
            return;
        }
        cache.put(token, new CachedPreview(
                existing.tenantId(), existing.userId(),
                existing.request(), existing.preview(),
                existing.expiresAt(), existing.contentDigest(),
                existing.operationToken(), result));
    }

    public void remove(String token) {
        cache.remove(token);
    }

    int size() {
        return cache.size();
    }

    private void evictExpired() {
        cache.entrySet().removeIf(e -> e.getValue().isExpired());
    }

    private void evictEarliestExpiry() {
        String oldestKey = null;
        Instant oldestExpiry = Instant.MAX;
        for (Map.Entry<String, CachedPreview> e : cache.entrySet()) {
            if (e.getValue().expiresAt().isBefore(oldestExpiry)) {
                oldestExpiry = e.getValue().expiresAt();
                oldestKey = e.getKey();
            }
        }
        if (oldestKey != null) {
            cache.remove(oldestKey);
        }
    }
}
