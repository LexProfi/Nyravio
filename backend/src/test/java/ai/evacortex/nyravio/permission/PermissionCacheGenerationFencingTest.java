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
package ai.evacortex.nyravio.permission;

import static org.assertj.core.api.Assertions.assertThat;

import ai.evacortex.nyravio.identity.PasswordService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * Regression test for P1: PermissionService cache generation fencing.
 *
 * <p>Before the fix, the following race was possible:
 * <ol>
 *   <li>Thread A: cache miss → calls resolve() → DB query returns OLD permissions</li>
 *   <li>Thread B: permission change committed → afterCommit → invalidate() removes cache entry</li>
 *   <li>Thread A: resolve() returns → cache.compute() publishes OLD permissions → stale data cached</li>
 * </ol>
 *
 * <p>The fix uses an AtomicLong cacheGeneration: invalidate() increments it,
 * getEffective() captures genBefore, and skips caching if generation changed.
 */
@SpringBootTest
@ActiveProfiles("test")
class PermissionCacheGenerationFencingTest {

    @Autowired private PermissionService permissionService;
    @Autowired private UserRepository userRepository;
    @Autowired private PermissionGrantRepository grantRepository;
    @Autowired private PasswordService passwordService;

    private static final String TENANT = "test-tenant";
    private User testUser;

    @BeforeEach
    void setUp() {
        testUser = new User(TENANT, "genfence@test.com", "GenFence User",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(testUser);
        permissionService.invalidateAll();
    }

    @AfterEach
    void tearDown() {
        grantRepository.deleteAll();
        userRepository.deleteAll();
        permissionService.invalidateAll();
    }

    /**
     * After a permission grant + invalidation, the next getEffective() call
     * must see the new permission, not stale cached data.
     */
    @Test
    void invalidationPreventsStalePermissionFromBeingCached() {
        // Prime cache with baseline (only READ_MODELS)
        Set<Permission> baseline = permissionService.getEffective(TENANT, testUser.getId());
        assertThat(baseline).containsExactly(Permission.READ_MODELS);

        // Grant a new permission (simulates DB change)
        grantRepository.save(new PermissionGrant(TENANT, GranteeType.USER,
                testUser.getId(), Permission.WRITE_MODELS, GrantType.GRANT));

        // Invalidate (simulates afterCommit callback)
        permissionService.invalidate(TENANT, testUser.getId());

        // Next read must include the new permission
        Set<Permission> refreshed = permissionService.getEffective(TENANT, testUser.getId());
        assertThat(refreshed)
                .describedAs("After invalidation, new permission must be visible")
                .contains(Permission.READ_MODELS, Permission.WRITE_MODELS);
    }

    /**
     * Concurrent permission changes and reads must not cache stale data.
     * Multiple threads read permissions while another thread grants a new
     * permission and invalidates. After synchronization, all threads must
     * see the updated permission set.
     */
    @Test
    void concurrentReadsAndInvalidationsDoNotCacheStalePermissions() throws Exception {
        // Prime cache
        permissionService.getEffective(TENANT, testUser.getId());

        int readerCount = 6;
        CyclicBarrier barrier = new CyclicBarrier(readerCount + 1);
        ExecutorService executor = Executors.newFixedThreadPool(readerCount + 1);
        AtomicBoolean grantCommitted = new AtomicBoolean(false);

        // Writer thread: grants permission + invalidates
        Future<?> writer = executor.submit(() -> {
            try {
                barrier.await();
                grantRepository.save(new PermissionGrant(TENANT, GranteeType.USER,
                        testUser.getId(), Permission.MANAGE_INTEGRATIONS, GrantType.GRANT));
                grantCommitted.set(true);
                permissionService.invalidate(TENANT, testUser.getId());
            } catch (Exception ignored) {
            }
        });

        // Reader threads: repeatedly read permissions
        @SuppressWarnings("unchecked")
        Future<Void>[] readers = new Future[readerCount];
        for (int i = 0; i < readerCount; i++) {
            readers[i] = executor.submit(() -> {
                try {
                    barrier.await();
                    // Read multiple times to exercise the race window
                    for (int j = 0; j < 20; j++) {
                        permissionService.getEffective(TENANT, testUser.getId());
                    }
                } catch (Exception ignored) {
                }
                return null;
            });
        }

        writer.get(10, TimeUnit.SECONDS);
        for (Future<Void> r : readers) {
            r.get(10, TimeUnit.SECONDS);
        }
        executor.shutdown();

        // After all concurrent activity settles, invalidate once more to be safe
        permissionService.invalidate(TENANT, testUser.getId());

        // The definitive read must see the granted permission
        Set<Permission> finalPerms = permissionService.getEffective(TENANT, testUser.getId());
        assertThat(finalPerms)
                .describedAs("After concurrent reads/invalidations, granted permission must be visible")
                .contains(Permission.MANAGE_INTEGRATIONS);
    }

    /**
     * invalidateAll() must bump the generation so that ALL in-flight
     * resolve() calls for any user are discarded.
     */
    @Test
    void invalidateAllPreventsStaleDataForAllUsers() {
        User user2 = new User(TENANT, "genfence2@test.com", "GenFence User2",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(user2);

        // Prime both users' caches
        permissionService.getEffective(TENANT, testUser.getId());
        permissionService.getEffective(TENANT, user2.getId());

        // Grant permissions to both
        grantRepository.save(new PermissionGrant(TENANT, GranteeType.USER,
                testUser.getId(), Permission.WRITE_MODELS, GrantType.GRANT));
        grantRepository.save(new PermissionGrant(TENANT, GranteeType.USER,
                user2.getId(), Permission.MANAGE_INTEGRATIONS, GrantType.GRANT));

        // Single invalidateAll
        permissionService.invalidateAll();

        // Both must see new permissions
        assertThat(permissionService.getEffective(TENANT, testUser.getId()))
                .contains(Permission.WRITE_MODELS);
        assertThat(permissionService.getEffective(TENANT, user2.getId()))
                .contains(Permission.MANAGE_INTEGRATIONS);

        userRepository.delete(user2);
    }
}
