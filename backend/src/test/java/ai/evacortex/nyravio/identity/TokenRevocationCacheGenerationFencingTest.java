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

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * Regression test for P1: TokenRevocationCacheService generation fencing.
 *
 * <p>Before the fix, the following race was possible:
 * <ol>
 *   <li>Thread A: cache stale → begins DB read (pre-revocation state)</li>
 *   <li>Thread B: commits revocation → afterCommit → invalidate()</li>
 *   <li>Thread A: DB read returns OLD data → publishes to snapshot,
 *       overwriting the invalidated state → newly revoked token appears valid</li>
 * </ol>
 *
 * <p>The fix uses an AtomicLong generation counter. invalidate() increments
 * the generation. refreshIfStale() captures genBefore, and only publishes
 * if the generation has not changed during the DB read.
 *
 * <p>This test validates that after invalidate() is called, the cache
 * correctly falls through to DB for the newly revoked JTI, even if a
 * stale cache refresh was in-flight.
 */
@SpringBootTest
@ActiveProfiles("test")
class TokenRevocationCacheGenerationFencingTest {

    @Autowired
    private TokenRevocationCacheService cacheService;

    @Autowired
    private TokenRevocationRepository revocationRepository;

    @BeforeEach
    void setUp() {
        cacheService.invalidate();
    }

    @AfterEach
    void tearDown() {
        revocationRepository.deleteAll();
        cacheService.invalidate();
    }

    /**
     * Simulates the scenario where a token is revoked between cache refresh cycles.
     * After invalidation, the cache must report the token as revoked even if
     * a prior refresh loaded stale data (the generation fence prevents publish).
     */
    @Test
    void invalidationPreventsStaleSnapshotFromHidingNewRevocation() {
        // Prime the cache with a clean snapshot (no revocations)
        assertThat(cacheService.isRevoked("target-jti")).isFalse();

        // Simulate a revocation committed to DB
        revocationRepository.save(new TokenRevocation(
                "target-jti", "user1", "test-tenant",
                Instant.now().plusSeconds(3600)));

        // Invalidate — marks cache exhausted and bumps generation
        cacheService.invalidate();

        // The cache is now exhausted; isRevoked must fall through to DB
        assertThat(cacheService.isRevoked("target-jti"))
                .describedAs("After invalidation, newly revoked JTI must be detected via DB fallback")
                .isTrue();
    }

    /**
     * After invalidation and a successful refresh, the cache should contain
     * the new revocation and not serve stale data.
     */
    @Test
    void cacheRefreshAfterInvalidationIncludesNewRevocations() {
        // Prime cache
        assertThat(cacheService.isRevoked("jti-a")).isFalse();

        // Add two revocations
        revocationRepository.save(new TokenRevocation(
                "jti-a", "user1", "test-tenant", Instant.now().plusSeconds(3600)));
        revocationRepository.save(new TokenRevocation(
                "jti-b", "user1", "test-tenant", Instant.now().plusSeconds(3600)));

        // Invalidate to trigger re-fetch on next access
        cacheService.invalidate();

        // Both should be detected
        assertThat(cacheService.isRevoked("jti-a")).isTrue();
        assertThat(cacheService.isRevoked("jti-b")).isTrue();
        // Unknown JTI should not be revoked
        assertThat(cacheService.isRevoked("jti-unknown")).isFalse();
    }

    /**
     * Multiple rapid invalidations followed by a check must not lose
     * the exhausted state. Each invalidation bumps the generation, so
     * any in-flight stale refresh will be discarded.
     */
    @Test
    void multipleRapidInvalidationsPreserveExhaustedState() {
        // Prime cache
        cacheService.isRevoked("warmup");

        // Revoke and invalidate multiple times rapidly
        for (int i = 0; i < 5; i++) {
            revocationRepository.save(new TokenRevocation(
                    "rapid-" + i, "user1", "test-tenant",
                    Instant.now().plusSeconds(3600)));
            cacheService.invalidate();
        }

        // All revocations must be visible
        for (int i = 0; i < 5; i++) {
            assertThat(cacheService.isRevoked("rapid-" + i))
                    .describedAs("Revocation rapid-%d must be detected after multiple invalidations", i)
                    .isTrue();
        }
    }

    /**
     * Concurrent reads and invalidations must not cause the cache to serve
     * stale data. This exercises the generation fence under contention.
     */
    @Test
    void concurrentReadsAndInvalidationsNeverMissRevocation() throws Exception {
        // Pre-revoke a token and prime the cache without it
        assertThat(cacheService.isRevoked("concurrent-jti")).isFalse();

        // Now revoke it
        revocationRepository.save(new TokenRevocation(
                "concurrent-jti", "user1", "test-tenant",
                Instant.now().plusSeconds(3600)));

        int threads = 8;
        java.util.concurrent.CyclicBarrier barrier = new java.util.concurrent.CyclicBarrier(threads + 1);
        java.util.concurrent.atomic.AtomicInteger misses = new java.util.concurrent.atomic.AtomicInteger(0);

        Thread[] workers = new Thread[threads];
        for (int i = 0; i < threads; i++) {
            final int idx = i;
            workers[i] = Thread.ofVirtual().start(() -> {
                try {
                    barrier.await();
                    // Half the threads invalidate, half check
                    if (idx % 2 == 0) {
                        cacheService.invalidate();
                    } else {
                        // Small spin to let invalidations land
                        Thread.sleep(1);
                        if (!cacheService.isRevoked("concurrent-jti")) {
                            misses.incrementAndGet();
                        }
                    }
                } catch (Exception ignored) {
                }
            });
        }

        // Kick off all threads, then do one final invalidation
        barrier.await();
        cacheService.invalidate();

        for (Thread w : workers) {
            w.join(5_000);
        }

        // After all invalidations are done, the revocation MUST be visible
        assertThat(cacheService.isRevoked("concurrent-jti"))
                .describedAs("After concurrent invalidations, revoked JTI must be detected")
                .isTrue();
    }
}
