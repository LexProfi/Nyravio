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
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

@Service
public class TokenRevocationCacheService {

    private static final Logger log = LoggerFactory.getLogger(TokenRevocationCacheService.class);

    private final TokenRevocationRepository repository;
    private final Duration cacheTtl;
    private static final int MAX_CACHED_JTIS = 10_000;

    private volatile Set<String> cachedJtis = Set.of();
    private volatile boolean cacheExhausted;
    private volatile Instant lastRefresh = Instant.EPOCH;
    private final ReentrantLock refreshLock = new ReentrantLock();

    public TokenRevocationCacheService(TokenRevocationRepository repository,
                                       IdentityProperties properties) {
        this.repository = repository;
        this.cacheTtl = Duration.ofSeconds(properties.revocationCacheTtlSeconds());
    }

    public boolean isRevoked(String jti) {
        refreshIfStale();
        if (cachedJtis.contains(jti)) {
            return true;
        }
        if (cacheExhausted) {
            return repository.existsByJti(jti);
        }
        return false;
    }

    private void refreshIfStale() {
        Instant now = Instant.now();
        if (Duration.between(lastRefresh, now).compareTo(cacheTtl) > 0) {
            refreshLock.lock();
            try {
                if (Duration.between(lastRefresh, Instant.now()).compareTo(cacheTtl) > 0) {
                    try {
                        var jtis = repository.findActiveJtis(
                                Instant.now(), PageRequest.of(0, MAX_CACHED_JTIS));
                        cachedJtis = Set.copyOf(jtis);
                        cacheExhausted = jtis.size() >= MAX_CACHED_JTIS;
                        lastRefresh = Instant.now();
                    } catch (Exception ex) {
                        log.warn("Failed to refresh revocation cache — using stale data", ex);
                    }
                }
            } finally {
                refreshLock.unlock();
            }
        }
    }

    void invalidate() {
        lastRefresh = Instant.EPOCH;
    }
}
