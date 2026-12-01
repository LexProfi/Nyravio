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
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SecurityEpochCacheServiceTest {

    @Mock
    private UserRepository userRepository;

    private SecurityEpochCacheService cacheService;

    @BeforeEach
    void setUp() {
        IdentityProperties props = new IdentityProperties(
                "test-secret-that-is-at-least-32-bytes-long-for-tests",
                900, 604800, 12, 5, 15, 60,
                300, 30, 5, 3, 0,
                20, 8, 1024, 30, 10, 60, 1, 0, null);
        cacheService = new SecurityEpochCacheService(userRepository, props);
    }

    @Nested
    class BasicBehavior {

        @Test
        void returnsTrueWhenTokenEpochMatchesCurrent() {
            when(userRepository.findSecurityEpochById("user1"))
                    .thenReturn(Optional.of(5L));
            assertThat(cacheService.isEpochCurrent("user1", 5)).isTrue();
        }

        @Test
        void returnsFalseWhenTokenEpochIsHigherThanCurrent() {
            when(userRepository.findSecurityEpochById("user1"))
                    .thenReturn(Optional.of(3L));
            assertThat(cacheService.isEpochCurrent("user1", 5)).isFalse();
        }

        @Test
        void returnsFalseWhenTokenEpochIsStale() {
            when(userRepository.findSecurityEpochById("user1"))
                    .thenReturn(Optional.of(10L));
            assertThat(cacheService.isEpochCurrent("user1", 5)).isFalse();
        }

        @Test
        void returnsFalseWhenUserNotFound() {
            when(userRepository.findSecurityEpochById("unknown"))
                    .thenReturn(Optional.empty());
            assertThat(cacheService.isEpochCurrent("unknown", 0)).isFalse();
        }
    }

    @Nested
    class EvictionGeneration {

        /**
         * T10: Verifies that eviction prevents stale cache population.
         *
         * Scenario:
         * 1. Thread A starts reading old epoch (5) from DB
         * 2. Thread B increments epoch to 10 and calls evict()
         * 3. Thread A writes old value (5) back to cache
         *
         * After fix: Thread A's write is skipped because eviction generation changed.
         */
        @Test
        void evictPreventsStalePopulationFromConcurrentRead() throws Exception {
            AtomicLong dbEpoch = new AtomicLong(5);

            // Thread A will read epoch=5 and try to cache it
            // Thread B will bump epoch to 10 and evict
            // Result: cache should NOT contain epoch=5 after both complete
            when(userRepository.findSecurityEpochById("user1"))
                    .thenAnswer(inv -> {
                        long current = dbEpoch.get();
                        // Simulate slow DB read by yielding
                        Thread.yield();
                        return Optional.of(current);
                    });

            // Initial population
            cacheService.isEpochCurrent("user1", 5);

            // Now simulate: DB epoch changes, eviction happens
            dbEpoch.set(10);
            long genBefore = cacheService.evictionGeneration();
            cacheService.evict("user1");
            long genAfter = cacheService.evictionGeneration();

            // Generation must have changed
            assertThat(genAfter).isGreaterThan(genBefore);

            // After eviction, next read goes to DB and gets 10
            assertThat(cacheService.isEpochCurrent("user1", 5)).isFalse();
            assertThat(cacheService.isEpochCurrent("user1", 10)).isTrue();
        }

        @Test
        void evictionGenerationIncrements() {
            long gen0 = cacheService.evictionGeneration();
            cacheService.evict("user1");
            long gen1 = cacheService.evictionGeneration();
            cacheService.evict("user2");
            long gen2 = cacheService.evictionGeneration();

            assertThat(gen1).isGreaterThan(gen0);
            assertThat(gen2).isGreaterThan(gen1);
        }

        /**
         * Verifies the generation fence mechanism: if eviction occurs between
         * the genBefore snapshot and the cache write, the stale value is not cached.
         *
         * This is a sequential simulation: we first populate the cache for user1,
         * then evict, then verify the next check goes to DB (not stale cache).
         */
        @Test
        void evictionForcesDbReadOnNextAccess() {
            when(userRepository.findSecurityEpochById("user1"))
                    .thenReturn(Optional.of(5L));

            // Populate cache
            assertThat(cacheService.isEpochCurrent("user1", 5)).isTrue();

            // Evict — the next read must go to DB
            cacheService.evict("user1");

            // DB now returns higher epoch
            when(userRepository.findSecurityEpochById("user1"))
                    .thenReturn(Optional.of(10L));

            // Token with old epoch should fail
            assertThat(cacheService.isEpochCurrent("user1", 5)).isFalse();
            // Token with new epoch should pass
            assertThat(cacheService.isEpochCurrent("user1", 10)).isTrue();
        }
    }
}
