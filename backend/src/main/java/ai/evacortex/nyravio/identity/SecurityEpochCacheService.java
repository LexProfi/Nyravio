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
package ai.evacortex.nyravio.identity;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class SecurityEpochCacheService {

    static final int MAX_CACHED_USERS = 10_000;
    private static final long EVICTION_INTERVAL_MS = 30_000;

    private final UserRepository userRepository;
    private final Duration entryTtl;

    record CachedEpoch(long epoch, Instant fetchedAt) {}

    private final ConcurrentHashMap<String, CachedEpoch> cache = new ConcurrentHashMap<>();

    public SecurityEpochCacheService(UserRepository userRepository,
                                     IdentityProperties properties) {
        this.userRepository = userRepository;
        this.entryTtl = Duration.ofSeconds(properties.securityEpochCacheTtlSeconds());
    }

    public boolean isEpochCurrent(String userId, long tokenEpoch) {
        CachedEpoch cached = cache.get(userId);
        if (cached != null && Duration.between(cached.fetchedAt, Instant.now()).compareTo(entryTtl) <= 0) {
            return tokenEpoch >= cached.epoch;
        }

        Optional<Long> dbEpoch = userRepository.findSecurityEpochById(userId);
        if (dbEpoch.isEmpty()) {
            return false;
        }

        long currentEpoch = dbEpoch.get();
        putWithCapEnforcement(userId, new CachedEpoch(currentEpoch, Instant.now()));
        return tokenEpoch >= currentEpoch;
    }

    public void evict(String userId) {
        cache.remove(userId);
    }

    @Scheduled(fixedDelay = EVICTION_INTERVAL_MS)
    void evictStaleEntries() {
        Instant cutoff = Instant.now().minus(entryTtl);
        cache.entrySet().removeIf(entry -> entry.getValue().fetchedAt.isBefore(cutoff));
    }

    private void putWithCapEnforcement(String userId, CachedEpoch entry) {
        cache.put(userId, entry);
        if (cache.size() > MAX_CACHED_USERS) {
            cache.entrySet().stream()
                    .min(Comparator.comparing(e -> e.getValue().fetchedAt))
                    .ifPresent(oldest -> cache.remove(oldest.getKey(), oldest.getValue()));
        }
    }
}
