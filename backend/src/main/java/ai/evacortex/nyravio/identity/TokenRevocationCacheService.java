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
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * In-memory cache of revoked token JTIs with a ~30-second TTL.
 * Provides fast revocation checks on the hot authentication path
 * per spec §3.9 without hitting the database on every request.
 */
@Service
public class TokenRevocationCacheService {

    private static final Logger log = LoggerFactory.getLogger(TokenRevocationCacheService.class);
    private static final Duration CACHE_TTL = Duration.ofSeconds(30);

    private final TokenRevocationRepository repository;
    private volatile Set<String> cachedJtis = Set.of();
    private volatile Instant lastRefresh = Instant.EPOCH;
    private final Object refreshLock = new Object();

    public TokenRevocationCacheService(TokenRevocationRepository repository) {
        this.repository = repository;
    }

    /** Returns {@code true} if the given JTI is on the revocation list. */
    public boolean isRevoked(String jti) {
        refreshIfStale();
        return cachedJtis.contains(jti);
    }

    private void refreshIfStale() {
        Instant now = Instant.now();
        if (Duration.between(lastRefresh, now).compareTo(CACHE_TTL) > 0) {
            synchronized (refreshLock) {
                if (Duration.between(lastRefresh, Instant.now()).compareTo(CACHE_TTL) > 0) {
                    try {
                        cachedJtis = Set.copyOf(repository.findAllJtis());
                        lastRefresh = Instant.now();
                    } catch (Exception ex) {
                        log.warn("Failed to refresh revocation cache — using stale data", ex);
                    }
                }
            }
        }
    }

    // visible for testing
    void invalidate() {
        lastRefresh = Instant.EPOCH;
    }
}
