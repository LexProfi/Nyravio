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
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Short-lived cache for session existence checks during JWT validation.
 * Fail-closed: any infrastructure failure returns {@code false} (session
 * not found), causing the request to be rejected.
 */
@Service
public class SessionExistenceCacheService {

    private static final Logger log = LoggerFactory.getLogger(SessionExistenceCacheService.class);
    static final int MAX_CACHED_SESSIONS = 10_000;
    private static final long EVICTION_INTERVAL_MS = 15_000;

    private final SessionRepository sessionRepository;
    private final Duration entryTtl;

    record CachedSessionState(boolean exists, Instant fetchedAt) {}

    private final ConcurrentHashMap<String, CachedSessionState> cache = new ConcurrentHashMap<>();

    public SessionExistenceCacheService(SessionRepository sessionRepository,
                                         IdentityProperties properties) {
        this.sessionRepository = sessionRepository;
        this.entryTtl = Duration.ofSeconds(properties.sessionExistenceCacheTtlSeconds());
    }

    /**
     * Check if a session exists and is not expired.  Uses a short-TTL cache
     * to reduce DB load during bursts of requests with the same session.
     * On DB failure, returns {@code false} (fail-closed).
     */
    public boolean isSessionValid(String sessionId) {
        CachedSessionState cached = cache.get(sessionId);
        if (cached != null && Duration.between(cached.fetchedAt, Instant.now()).compareTo(entryTtl) <= 0) {
            return cached.exists;
        }

        boolean exists;
        try {
            exists = sessionRepository.existsByIdAndExpiresAtAfter(sessionId, Instant.now());
        } catch (Exception ex) {
            log.warn("Session existence DB check failed — assuming not found (fail-closed)", ex);
            return false;
        }

        CachedSessionState entry = new CachedSessionState(exists, Instant.now());
        cache.put(sessionId, entry);
        enforceCapIfNeeded();
        return exists;
    }

    public void evict(String sessionId) {
        cache.remove(sessionId);
    }

    public void invalidateAll() {
        cache.clear();
    }

    @Scheduled(fixedDelay = EVICTION_INTERVAL_MS)
    void evictStaleEntries() {
        Instant cutoff = Instant.now().minus(entryTtl);
        cache.entrySet().removeIf(entry -> entry.getValue().fetchedAt.isBefore(cutoff));
    }

    private void enforceCapIfNeeded() {
        if (cache.size() > MAX_CACHED_SESSIONS) {
            cache.entrySet().stream()
                    .min(Comparator.comparing(e -> e.getValue().fetchedAt))
                    .ifPresent(oldest -> cache.remove(oldest.getKey(), oldest.getValue()));
        }
    }
}
