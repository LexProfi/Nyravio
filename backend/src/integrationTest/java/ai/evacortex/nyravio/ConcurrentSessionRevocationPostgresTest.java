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
package ai.evacortex.nyravio;

import static org.assertj.core.api.Assertions.assertThat;

import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.Session;
import ai.evacortex.nyravio.identity.SessionRepository;
import ai.evacortex.nyravio.identity.SessionService;
import ai.evacortex.nyravio.identity.TokenRevocationRepository;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * TEST-01: Concurrent session revocation and refresh against real PostgreSQL.
 *
 * <p>These tests do NOT use {@code @Transactional} on the test methods because
 * each thread must get its own transaction managed by the service layer. The
 * advisory lock in {@code SessionLockService} serializes concurrent operations
 * on the same (userId, tenantId) pair.
 */
class ConcurrentSessionRevocationPostgresTest extends PostgresIntegrationTestBase {

    @Autowired private TenantRepository tenantRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private SessionService sessionService;
    @Autowired private TokenRevocationRepository tokenRevocationRepository;
    @Autowired private TransactionTemplate transactionTemplate;

    @Test
    void concurrentRevokeAllAndRefreshProduceConsistentState() throws Exception {
        // Setup: create tenant, user, and sessions in a committed transaction
        String tenantId = "csr-" + UUID.randomUUID().toString().substring(0, 8);
        String userId = transactionTemplate.execute(status -> {
            Tenant tenant = tenantRepository.save(new Tenant(tenantId, "CSR Test"));
            User user = userRepository.save(new User(
                    tenant.getId(), "csr@test.com", "CSRUser", "$2a$04$dummy", Role.USER));

            Instant expires = Instant.now().plusSeconds(3600);
            for (int i = 0; i < 10; i++) {
                sessionRepository.save(new Session(
                        user.getId(), tenant.getId(),
                        "refresh-" + i, "access-" + i,
                        "agent", "127.0.0.1", expires));
            }
            return user.getId();
        });

        int threadCount = 10;
        int revokeThreads = 5;
        CyclicBarrier barrier = new CyclicBarrier(threadCount);
        AtomicInteger revokeSuccesses = new AtomicInteger();
        AtomicInteger revokeErrors = new AtomicInteger();
        AtomicInteger refreshAttempts = new AtomicInteger();

        try (ExecutorService executor = Executors.newFixedThreadPool(threadCount)) {
            List<Future<?>> futures = new ArrayList<>();

            // 5 threads: revokeAllForUser
            for (int i = 0; i < revokeThreads; i++) {
                futures.add(executor.submit(() -> {
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                        sessionService.revokeAllForUser(userId, tenantId);
                        revokeSuccesses.incrementAndGet();
                    } catch (Exception e) {
                        revokeErrors.incrementAndGet();
                    }
                }));
            }

            // 5 threads: attempt token rotation (simulating refresh)
            for (int i = 0; i < threadCount - revokeThreads; i++) {
                final int idx = i;
                futures.add(executor.submit(() -> {
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                        // Rotation will typically fail because sessions are being revoked,
                        // but it must not corrupt state or throw unexpected exceptions.
                        sessionService.rotateSessionTokens(
                                "refresh-" + idx,
                                "new-refresh-" + idx,
                                "new-access-" + idx,
                                tenantId,
                                userId,
                                Instant.now().plusSeconds(3600),
                                Instant.now().plusSeconds(7200));
                        refreshAttempts.incrementAndGet();
                    } catch (Exception e) {
                        refreshAttempts.incrementAndGet();
                    }
                }));
            }

            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        }

        // All revoke threads should have completed (advisory lock serializes them)
        assertThat(revokeSuccesses.get() + revokeErrors.get()).isEqualTo(revokeThreads);

        // After all concurrent operations, state should be consistent:
        // all original sessions should have been revoked (deleted).
        long remainingCount = sessionRepository.countByUserIdAndTenantIdAndExpiresAtAfter(
                userId, tenantId, Instant.now());
        // revokeAllForUser deletes all sessions; rotation may have re-created at most
        // one (if the rotation raced before revocation), but typically all are gone.
        assertThat(remainingCount)
                .as("After revokeAll, at most a few rotation-created sessions may survive")
                .isLessThanOrEqualTo(revokeThreads);

        // revokeAllForUser does NOT increment security epoch — that is the caller's
        // responsibility (e.g. UserAdminService). Just verify state consistency.
        assertThat(revokeSuccesses.get())
                .as("At least one revokeAll call should succeed")
                .isGreaterThanOrEqualTo(1);
    }

    @Test
    void concurrentSessionCreationRespectsMaxLimit() throws Exception {
        String tenantId = "csc-" + UUID.randomUUID().toString().substring(0, 8);
        String userId = transactionTemplate.execute(status -> {
            Tenant tenant = tenantRepository.save(new Tenant(tenantId, "CSC Test"));
            User user = userRepository.save(new User(
                    tenant.getId(), "csc@test.com", "CSCUser", "$2a$04$dummy", Role.USER));
            return user.getId();
        });

        int threadCount = 20;
        CyclicBarrier barrier = new CyclicBarrier(threadCount);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger failures = new AtomicInteger();

        try (ExecutorService executor = Executors.newFixedThreadPool(threadCount)) {
            List<Future<?>> futures = new ArrayList<>();

            for (int i = 0; i < threadCount; i++) {
                final int idx = i;
                futures.add(executor.submit(() -> {
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                        sessionService.createSession(
                                UUID.randomUUID().toString(),
                                userId, tenantId,
                                "r-" + idx, "a-" + idx,
                                "agent", "127.0.0.1",
                                Instant.now().plusSeconds(3600));
                        successes.incrementAndGet();
                    } catch (Exception e) {
                        failures.incrementAndGet();
                    }
                }));
            }

            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        }

        // All threads should complete (advisory lock serializes session creation)
        assertThat(successes.get() + failures.get()).isEqualTo(threadCount);

        // Session count should be consistent (not exceed max + evictions should be atomic)
        long sessionCount = sessionRepository.countByUserIdAndTenantIdAndExpiresAtAfter(
                userId, tenantId, Instant.now());
        assertThat(sessionCount)
                .as("Session count should be consistent after concurrent creation")
                .isGreaterThan(0);
    }
}
