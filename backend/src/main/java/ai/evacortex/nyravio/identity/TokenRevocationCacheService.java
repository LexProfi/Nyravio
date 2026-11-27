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
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/**
 * In-process cache of revoked token JTIs for fast JWT validation.
 *
 * <p>Uses an immutable snapshot record published via a single volatile write
 * to guarantee that readers always see a consistent view of (jtis, exhausted,
 * refreshedAt) — no partial updates are possible.
 *
 * <p>When the cached set exceeds {@code MAX_CACHED_JTIS}, the snapshot is
 * marked {@code exhausted} and negative cache results fall through to a
 * direct DB check via {@code existsByJti}.
 */
@Service
public class TokenRevocationCacheService {

    private static final Logger log = LoggerFactory.getLogger(TokenRevocationCacheService.class);

    static final int MAX_CACHED_JTIS = 10_000;

    private final TokenRevocationRepository repository;
    private final Duration cacheTtl;

    /**
     * Immutable cache snapshot. All three fields are always consistent
     * because the entire record is published atomically via volatile write.
     */
    record CacheSnapshot(Set<String> jtis, boolean exhausted, Instant refreshedAt) {
        static final CacheSnapshot EMPTY = new CacheSnapshot(Set.of(), false, Instant.EPOCH);
    }

    private volatile CacheSnapshot snapshot = CacheSnapshot.EMPTY;
    private final ReentrantLock refreshLock = new ReentrantLock();
    /** Incremented on each invalidation; prevents a stale DB read from overwriting an invalidation. */
    private final AtomicLong invalidationGeneration = new AtomicLong(0);

    public TokenRevocationCacheService(TokenRevocationRepository repository,
                                       IdentityProperties properties) {
        this.repository = repository;
        this.cacheTtl = Duration.ofSeconds(properties.revocationCacheTtlSeconds());
    }

    /**
     * Check if a JTI has been revoked.
     *
     * <p>Reads a single volatile reference to get a consistent snapshot.
     * If the JTI is in the cached set, returns true immediately.
     * If the cache is exhausted (more revocations than the cache can hold),
     * falls back to a direct DB query for negative results.
     */
    public boolean isRevoked(String jti) {
        refreshIfStale();
        CacheSnapshot current = snapshot;
        if (current.jtis.contains(jti)) {
            return true;
        }
        if (current.exhausted) {
            try {
                return repository.existsByJti(jti);
            } catch (Exception ex) {
                log.warn("Revocation DB fallback failed — assuming revoked (fail-closed)", ex);
                return true;
            }
        }
        return false;
    }

    /**
     * Positive-only fast-reject: returns true only if the JTI is known-revoked
     * in the local cache. Never falls back to DB. Used as an optimization in
     * the authoritative authentication flow to short-circuit before the DB query.
     */
    public boolean isRevokedPositiveOnly(String jti) {
        CacheSnapshot current = snapshot;
        return current.jtis.contains(jti);
    }

    /**
     * Force the cache to refresh on the next check AND mark it exhausted
     * so that all negative results fall through to DB until refresh completes.
     *
     * <p>Must be called AFTER the transaction that created the revocation
     * records has committed (via afterCommit callback), so that the DB
     * fallback reads committed data.
     *
     * <p>Acquires {@code refreshLock} to serialize with snapshot publication
     * in {@code refreshIfStale()}, preventing the race where a stale refresh
     * overwrites a more recent invalidation.
     */
    void invalidate() {
        refreshLock.lock();
        try {
            invalidationGeneration.incrementAndGet();
            CacheSnapshot current = snapshot;
            // Keep existing jtis for positive hits, but force DB fallback for
            // any JTI not in the set (exhausted=true) until next refresh.
            snapshot = new CacheSnapshot(current.jtis, true, Instant.EPOCH);
        } finally {
            refreshLock.unlock();
        }
    }

    private void refreshIfStale() {
        CacheSnapshot current = snapshot;
        if (Duration.between(current.refreshedAt, Instant.now()).compareTo(cacheTtl) > 0) {
            refreshLock.lock();
            try {
                current = snapshot;
                if (Duration.between(current.refreshedAt, Instant.now()).compareTo(cacheTtl) > 0) {
                    long genBefore = invalidationGeneration.get();
                    try {
                        var jtis = repository.findActiveJtis(
                                Instant.now(), PageRequest.of(0, MAX_CACHED_JTIS));
                        boolean exhausted = jtis.size() >= MAX_CACHED_JTIS;
                        // Only publish if no invalidation occurred during DB read.
                        // If generation changed, the invalidated snapshot stays,
                        // forcing DB fallback until a clean refresh succeeds.
                        if (invalidationGeneration.get() == genBefore) {
                            snapshot = new CacheSnapshot(
                                    Set.copyOf(jtis), exhausted, Instant.now());
                        }
                    } catch (Exception ex) {
                        log.warn("Failed to refresh revocation cache — marking exhausted (fail-closed)", ex);
                        snapshot = new CacheSnapshot(current.jtis, true, Instant.EPOCH);
                    }
                }
            } finally {
                refreshLock.unlock();
            }
        }
    }
}
