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
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class SecurityEpochCacheService {

    private static final Logger log = LoggerFactory.getLogger(SecurityEpochCacheService.class);
    static final int MAX_CACHED_USERS = 10_000;
    private static final long EVICTION_INTERVAL_MS = 30_000;

    private final UserRepository userRepository;
    private final Duration entryTtl;

    record CachedEpoch(long epoch, Instant fetchedAt) {}

    private final ConcurrentHashMap<String, CachedEpoch> cache = new ConcurrentHashMap<>();

    /**
     * Incremented on each eviction. Prevents a concurrent DB read that
     * started before the eviction from writing a stale epoch back into
     * the cache after the eviction has cleared it.
     */
    private final AtomicLong evictionGeneration = new AtomicLong(0);

    public SecurityEpochCacheService(UserRepository userRepository,
                                     IdentityProperties properties) {
        this.userRepository = userRepository;
        this.entryTtl = Duration.ofSeconds(properties.securityEpochCacheTtlSeconds());
    }

    public boolean isEpochCurrent(String userId, long tokenEpoch) {
        CachedEpoch cached = cache.get(userId);
        if (cached != null && Duration.between(cached.fetchedAt, Instant.now()).compareTo(entryTtl) <= 0) {
            return tokenEpoch == cached.epoch;
        }

        long genBefore = evictionGeneration.get();
        Optional<Long> dbEpoch;
        try {
            dbEpoch = userRepository.findSecurityEpochById(userId);
        } catch (Exception ex) {
            log.warn("Epoch DB lookup failed — rejecting token (fail-closed)", ex);
            return false;
        }
        if (dbEpoch.isEmpty()) {
            return false;
        }

        long currentEpoch = dbEpoch.get();

        if (evictionGeneration.get() != genBefore) {
            try {
                dbEpoch = userRepository.findSecurityEpochById(userId);
            } catch (Exception ex) {
                log.warn("Epoch DB re-read failed — rejecting token (fail-closed)", ex);
                return false;
            }
            return dbEpoch.isPresent() && tokenEpoch == dbEpoch.get();
        }

        CachedEpoch newEntry = new CachedEpoch(currentEpoch, Instant.now());
        cache.compute(userId, (k, existing) ->
                evictionGeneration.get() == genBefore ? newEntry : existing);
        enforceCapIfNeeded();
        return tokenEpoch == currentEpoch;
    }

    public void evictAfterCommit(String userId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            evict(userId);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                evict(userId);
            }
        });
    }

    public void evict(String userId) {
        evictionGeneration.incrementAndGet();
        cache.remove(userId);
    }

    long evictionGeneration() {
        return evictionGeneration.get();
    }

    @Scheduled(fixedDelay = EVICTION_INTERVAL_MS)
    void evictStaleEntries() {
        Instant cutoff = Instant.now().minus(entryTtl);
        cache.entrySet().removeIf(entry -> entry.getValue().fetchedAt.isBefore(cutoff));
    }

    private void enforceCapIfNeeded() {
        if (cache.size() > MAX_CACHED_USERS) {
            cache.entrySet().stream()
                    .min(Comparator.comparing(e -> e.getValue().fetchedAt))
                    .ifPresent(oldest -> cache.remove(oldest.getKey(), oldest.getValue()));
        }
    }
}
