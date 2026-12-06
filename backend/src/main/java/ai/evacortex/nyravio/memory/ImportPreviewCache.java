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
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * In-memory bounded cache for import preview payloads.
 * Max 100 entries, 5-minute TTL per entry.
 * Key: SHA-256 digest of serialized import payload scoped to tenant:user.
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
            Instant expiresAt
    ) {
        boolean isExpired() {
            return Instant.now().isAfter(expiresAt);
        }
    }

    private final ConcurrentHashMap<String, CachedPreview> cache = new ConcurrentHashMap<>();

    public void put(String token, String tenantId, String userId,
                    MemoryImportRequest request, ImportPreviewResponse preview) {
        evictExpired();
        if (cache.size() >= MAX_ENTRIES) {
            evictOldest();
        }
        cache.put(token, new CachedPreview(
                tenantId, userId, request, preview, Instant.now().plus(TTL)));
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

    public void remove(String token) {
        cache.remove(token);
    }

    int size() {
        return cache.size();
    }

    private void evictExpired() {
        cache.entrySet().removeIf(e -> e.getValue().isExpired());
    }

    private void evictOldest() {
        Iterator<Map.Entry<String, CachedPreview>> it = cache.entrySet().iterator();
        if (it.hasNext()) {
            it.next();
            it.remove();
        }
    }
}
