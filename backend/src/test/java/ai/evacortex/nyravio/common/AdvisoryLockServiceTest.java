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
package ai.evacortex.nyravio.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class AdvisoryLockServiceTest {

    @Test
    void reservedButNotYetAcquiredEntryCannotBeReplaced() {
        var registry = new AdvisoryLockService.KeyedLocks();
        var reserved = registry.retain(1L);

        // Other keys can come and go while a thread holds a reservation.
        for (long key = 2; key <= 12_000; key++) {
            var transientEntry = registry.retain(key);
            transientEntry.lock.lock();
            registry.release(key, transientEntry);
        }

        var second = registry.retain(1L);
        assertThat(second).isSameAs(reserved);
        reserved.lock.lock();
        registry.release(1L, reserved);
        second.lock.lock();
        registry.release(1L, second);

        var fresh = registry.retain(1L);
        assertThat(fresh).isNotSameAs(reserved);
        fresh.lock.lock();
        registry.release(1L, fresh);
    }

    @Test
    void waitingThreadKeepsIdentityAcrossOwnerRelease() throws Exception {
        var registry = new AdvisoryLockService.KeyedLocks();
        var owner = registry.retain(1L);
        owner.lock.lock();
        var retained = new CountDownLatch(1);
        var acquired = new CountDownLatch(1);

        try (var executor = Executors.newSingleThreadExecutor()) {
            var waiter = executor.submit(() -> {
                var entry = registry.retain(1L);
                retained.countDown();
                entry.lock.lock();
                try {
                    acquired.countDown();
                    return entry;
                } finally {
                    registry.release(1L, entry);
                }
            });
            boolean released = false;
            try {
                assertThat(retained.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(acquired.getCount()).isEqualTo(1);
                var third = registry.retain(1L);
                assertThat(third).isSameAs(owner);
                third.lock.lock();
                registry.release(1L, third);
                registry.release(1L, owner);
                released = true;
                assertThat(waiter.get(5, TimeUnit.SECONDS)).isSameAs(owner);
            } finally {
                if (!released) {
                    registry.release(1L, owner);
                }
            }
        }
    }
}
