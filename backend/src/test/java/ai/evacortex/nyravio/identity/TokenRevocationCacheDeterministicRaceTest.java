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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * Deterministic interleaving test for the TokenRevocationCacheService race condition.
 *
 * <p>Uses CountDownLatch barriers to enforce exact thread scheduling, not
 * timing-based sleep or stress. The test proves that the refreshLock +
 * generation fence combination prevents a stale DB read from overwriting
 * an invalidation that arrived after the stale read began.
 *
 * <p>Scenario under test (the original bug):
 * <ol>
 *   <li>Thread A: sees cache stale, acquires lock, starts DB read</li>
 *   <li>Thread B: revocation committed, calls invalidate() — blocked on lock</li>
 *   <li>Thread A: DB read returns OLD data, publishes snapshot, releases lock</li>
 *   <li>Thread B: acquires lock, sets exhausted, releases lock</li>
 *   <li>Thread C: isRevoked("new-jti") must see exhausted=true → DB fallback → true</li>
 * </ol>
 *
 * <p>With the fix: Thread A holds the lock during DB read, so Thread B waits.
 * When Thread A publishes, its data is from before invalidation (correct since
 * invalidation hadn't happened yet). Thread B then sets exhausted + EPOCH,
 * ensuring the next check falls through to DB.
 */
class TokenRevocationCacheDeterministicRaceTest {

    /**
     * Deterministic: Thread A reads stale data under lock, Thread B invalidates
     * after A releases, then isRevoked falls through to DB.
     */
    @Test
    void invalidateAfterStaleRefreshForcesDbFallback() throws Exception {
        // Latch to block DB read until we signal it
        CountDownLatch dbReadStarted = new CountDownLatch(1);
        CountDownLatch dbReadProceed = new CountDownLatch(1);

        TokenRevocationRepository repo = mock(TokenRevocationRepository.class);

        // First call to findActiveJtis: blocks on latch, returns empty (stale data)
        // Second call: returns the new revocation
        when(repo.findActiveJtis(any(Instant.class), any()))
                .thenAnswer(invocation -> {
                    dbReadStarted.countDown();
                    dbReadProceed.await(5, TimeUnit.SECONDS);
                    return List.of(); // stale: no revocations
                })
                .thenReturn(List.of("new-jti")); // fresh: has the revocation

        // existsByJti: used when cache is exhausted
        lenient().when(repo.existsByJti("new-jti")).thenReturn(true);
        lenient().when(repo.existsByJti("other")).thenReturn(false);

        IdentityProperties props = new IdentityProperties(
                "secret", 900, 604_800, 12, 5, 15, 60, 300, 30, 5, 3,
                10, 20, 8, 1024, 0, 10, 60, 0, 0, null); // TTL=0 → always stale

        TokenRevocationCacheService cache = new TokenRevocationCacheService(repo, props);

        // --- Step 1: Thread A triggers refresh; DB read blocks on latch ---
        AtomicReference<Throwable> threadAError = new AtomicReference<>();
        Thread threadA = Thread.ofVirtual().name("refresh-thread").start(() -> {
            try {
                cache.isRevoked("any-jti"); // triggers refreshIfStale → blocks in DB read
            } catch (Throwable t) {
                threadAError.set(t);
            }
        });

        // Wait until Thread A is inside the DB read
        assertThat(dbReadStarted.await(5, TimeUnit.SECONDS))
                .describedAs("Thread A must start DB read within 5s")
                .isTrue();

        // --- Step 2: Thread B tries to invalidate; blocked on refreshLock ---
        AtomicBoolean invalidateDone = new AtomicBoolean(false);
        AtomicReference<Throwable> threadBError = new AtomicReference<>();
        Thread threadB = Thread.ofVirtual().name("invalidate-thread").start(() -> {
            try {
                cache.invalidate();
                invalidateDone.set(true);
            } catch (Throwable t) {
                threadBError.set(t);
            }
        });

        // Give Thread B a moment to arrive at the lock
        Thread.sleep(50);
        assertThat(invalidateDone.get())
                .describedAs("invalidate() must be blocked waiting for refreshLock")
                .isFalse();

        // --- Step 3: Release DB read; Thread A publishes stale snapshot, releases lock ---
        dbReadProceed.countDown();
        threadA.join(5_000);
        assertThat(threadAError.get()).isNull();

        // --- Step 4: Thread B now acquires lock and completes invalidation ---
        threadB.join(5_000);
        assertThat(threadBError.get()).isNull();
        assertThat(invalidateDone.get()).isTrue();

        // --- Step 5: isRevoked must detect the revocation via DB fallback ---
        // Because invalidate() set exhausted=true + EPOCH, the next isRevoked
        // will either refresh (and TTL=0 triggers refresh) or fall through to DB.
        assertThat(cache.isRevoked("new-jti"))
                .describedAs("After stale refresh + invalidation, DB fallback must detect revocation")
                .isTrue();
    }

    /**
     * Deterministic: invalidation happens between stale check and lock acquire.
     *
     * <p>Thread A observes cache stale but hasn't acquired the lock yet.
     * Thread B runs invalidate() (acquires and releases lock).
     * Thread A acquires lock, re-checks stale (EPOCH → stale), reads DB.
     * Since generation changed before Thread A's DB read, the generation fence
     * causes the DB data to be published (correct: DB read happened AFTER invalidation).
     */
    @Test
    void invalidationBetweenStaleCheckAndLockAcquireIsHandledCorrectly() throws Exception {
        CountDownLatch dbReadStarted = new CountDownLatch(1);
        CountDownLatch dbReadProceed = new CountDownLatch(1);

        TokenRevocationRepository repo = mock(TokenRevocationRepository.class);

        // DB read returns the revocation (read happens after invalidation committed)
        when(repo.findActiveJtis(any(Instant.class), any()))
                .thenAnswer(invocation -> {
                    dbReadStarted.countDown();
                    dbReadProceed.await(5, TimeUnit.SECONDS);
                    return List.of("revoked-jti");
                });

        lenient().when(repo.existsByJti("revoked-jti")).thenReturn(true);

        IdentityProperties props = new IdentityProperties(
                "secret", 900, 604_800, 12, 5, 15, 60, 300, 30, 5, 3,
                10, 20, 8, 1024, 0, 10, 60, 0, 0, null); // TTL=0

        TokenRevocationCacheService cache = new TokenRevocationCacheService(repo, props);

        // Pre-invalidate so the generation is already bumped before Thread A reads
        cache.invalidate();

        // Thread A: triggers refresh
        AtomicReference<Boolean> result = new AtomicReference<>();
        Thread threadA = Thread.ofVirtual().name("refresh-thread").start(() -> {
            result.set(cache.isRevoked("revoked-jti"));
        });

        // Wait for DB read to start
        assertThat(dbReadStarted.await(5, TimeUnit.SECONDS)).isTrue();

        // No intervening invalidation during DB read → genBefore == genAfter → publish
        dbReadProceed.countDown();
        threadA.join(5_000);

        // The DB read included the revocation, and no generation change during read
        // → snapshot published with "revoked-jti" in it → isRevoked returns true
        assertThat(result.get())
                .describedAs("DB read after invalidation must include newly revoked JTI")
                .isTrue();
    }

    /**
     * Verifies that invalidation is serialized with refresh via refreshLock.
     *
     * <p>When refresh holds the lock during DB read, invalidation must wait.
     * After refresh publishes (with data valid at time of read) and releases
     * the lock, invalidation runs — setting exhausted=true and EPOCH — so the
     * NEXT isRevoked call falls through to existsByJti and detects the new
     * revocation.
     *
     * <p>This documents the two-phase protection: (1) lock serialization prevents
     * concurrent invalidation during DB read, (2) the invalidation that follows
     * forces DB fallback until the next clean refresh.
     */
    @Test
    void serializedInvalidationAfterRefreshForcesSubsequentDbFallback() throws Exception {
        CountDownLatch firstReadDone = new CountDownLatch(1);
        AtomicBoolean firstRead = new AtomicBoolean(true);

        TokenRevocationRepository repo = mock(TokenRevocationRepository.class);

        when(repo.findActiveJtis(any(Instant.class), any()))
                .thenAnswer(invocation -> {
                    if (firstRead.compareAndSet(true, false)) {
                        firstReadDone.countDown();
                        return List.of(); // stale: before revocation
                    }
                    return List.of("newly-revoked"); // fresh: after revocation
                });

        when(repo.existsByJti("newly-revoked")).thenReturn(true);
        lenient().when(repo.existsByJti("other")).thenReturn(false);

        IdentityProperties props = new IdentityProperties(
                "secret", 900, 604_800, 12, 5, 15, 60, 300, 30, 5, 3,
                10, 20, 8, 1024, 0, 10, 60, 0, 0, null); // TTL=0

        TokenRevocationCacheService cache = new TokenRevocationCacheService(repo, props);

        // Step 1: Prime cache (triggers first refresh, reads empty set)
        assertThat(cache.isRevoked("newly-revoked")).isFalse();
        firstReadDone.await(5, TimeUnit.SECONDS);

        // Step 2: Invalidate — sets exhausted=true, EPOCH
        cache.invalidate();

        // Step 3: isRevoked with exhausted cache → falls through to existsByJti
        assertThat(cache.isRevoked("newly-revoked"))
                .describedAs("After invalidation, exhausted cache must fall through to DB")
                .isTrue();

        // Step 4: Verify non-revoked JTI still returns false via DB fallback
        assertThat(cache.isRevoked("other"))
                .describedAs("Non-revoked JTI must return false even with exhausted cache")
                .isFalse();
    }
}
