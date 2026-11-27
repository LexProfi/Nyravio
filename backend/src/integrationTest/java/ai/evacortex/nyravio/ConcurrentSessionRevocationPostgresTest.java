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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * TEST-01: Concurrent session revocation and refresh against real PostgreSQL.
 *
 * <p>These tests do NOT use {@code @Transactional} on the test methods because
 * each thread must get its own transaction managed by the service layer. The
 * advisory lock in {@code SessionLockService} serializes concurrent operations
 * on the same (userId, tenantId) pair.
 */
@TestPropertySource(properties = "nyravio.identity.max-sessions-per-user=5")
class ConcurrentSessionRevocationPostgresTest extends PostgresIntegrationTestBase {

    private static final int MAX_SESSIONS = 5;

    @Autowired private TenantRepository tenantRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private SessionService sessionService;
    @Autowired private TokenRevocationRepository tokenRevocationRepository;
    @Autowired private TransactionTemplate transactionTemplate;
    @Autowired private JdbcTemplate jdbcTemplate;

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

        // All threads should have completed
        assertThat(revokeSuccesses.get() + revokeErrors.get()).isEqualTo(revokeThreads);
        assertThat(refreshAttempts.get()).isEqualTo(threadCount - revokeThreads);

        // All revokeAll calls should succeed (advisory lock serializes; multiple
        // calls are idempotent — revoking an already-empty set is not an error)
        assertThat(revokeSuccesses.get())
                .as("All revokeAll calls should succeed (idempotent under advisory lock)")
                .isEqualTo(revokeThreads);

        // After all concurrent operations, all sessions must be gone.
        // rotateSessionTokens updates an existing session in-place (no new session
        // creation). Once any revokeAll deletes all sessions, subsequent rotations
        // find no session and return empty. The advisory lock serializes all
        // operations, so the final state is deterministically zero sessions.
        long remainingCount = sessionRepository.countByUserIdAndTenantIdAndExpiresAtAfter(
                userId, tenantId, Instant.now());
        assertThat(remainingCount)
                .as("All sessions must be revoked — no session survives concurrent revokeAll + rotate")
                .isZero();

        // Verify all original session credentials were revoked through the production
        // bulk upsert path (INSERT ... ON CONFLICT (jti) DO NOTHING)
        for (int i = 0; i < 10; i++) {
            assertThat(tokenRevocationRepository.existsByJti("access-" + i))
                    .as("Original access token JTI 'access-%d' must be revoked", i)
                    .isTrue();
            assertThat(tokenRevocationRepository.existsByJti("refresh-" + i))
                    .as("Original refresh token JTI 'refresh-%d' must be revoked", i)
                    .isTrue();
        }
    }

    /**
     * TEST-01 concurrent duplicate insertion: multiple threads call revokeAllForUser
     * simultaneously on a user with pre-seeded sessions. All threads execute the
     * production bulk upsert (INSERT ... ON CONFLICT DO NOTHING) concurrently,
     * forcing the conflict branch under real contention.
     */
    @Test
    void concurrentBulkRevocationUpsertsHandleDuplicateJtis() throws Exception {
        String tenantId = "cbu-" + UUID.randomUUID().toString().substring(0, 8);
        String userId = transactionTemplate.execute(status -> {
            Tenant tenant = tenantRepository.save(new Tenant(tenantId, "CBU Test"));
            User user = userRepository.save(new User(
                    tenant.getId(), "cbu@test.com", "CBUUser", "$2a$04$dummy", Role.USER));

            Instant expires = Instant.now().plusSeconds(3600);
            for (int i = 0; i < 5; i++) {
                sessionRepository.save(new Session(
                        user.getId(), tenant.getId(),
                        "r-cbu-" + i, "a-cbu-" + i,
                        "agent", "127.0.0.1", expires));
            }
            return user.getId();
        });

        int threadCount = 8;
        CyclicBarrier barrier = new CyclicBarrier(threadCount);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger errors = new AtomicInteger();

        try (ExecutorService executor = Executors.newFixedThreadPool(threadCount)) {
            List<Future<?>> futures = new ArrayList<>();

            for (int i = 0; i < threadCount; i++) {
                futures.add(executor.submit(() -> {
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                        sessionService.revokeAllForUser(userId, tenantId);
                        successes.incrementAndGet();
                    } catch (Exception e) {
                        errors.incrementAndGet();
                    }
                }));
            }

            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        }

        // All threads should succeed — revokeAllForUser is idempotent
        assertThat(successes.get() + errors.get()).isEqualTo(threadCount);
        assertThat(successes.get())
                .as("All concurrent revokeAll calls should succeed (idempotent)")
                .isEqualTo(threadCount);

        // All sessions should be deleted
        long remaining = sessionRepository.countByUserIdAndTenantIdAndExpiresAtAfter(
                userId, tenantId, Instant.now());
        assertThat(remaining).as("All sessions must be revoked").isZero();

        // Every original JTI must have exactly one revocation entry (no duplicates)
        for (int i = 0; i < 5; i++) {
            assertThat(tokenRevocationRepository.existsByJti("a-cbu-" + i))
                    .as("Access JTI 'a-cbu-%d' must be revoked", i).isTrue();
            assertThat(tokenRevocationRepository.existsByJti("r-cbu-" + i))
                    .as("Refresh JTI 'r-cbu-%d' must be revoked", i).isTrue();
        }

        // Verify no duplicate revocation entries were created
        Long totalRevocations = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM token_revocations WHERE user_id = ? AND tenant_id = ?",
                Long.class, userId, tenantId);
        assertThat(totalRevocations)
                .as("Exactly 10 revocation entries (5 access + 5 refresh), no duplicates")
                .isEqualTo(10L);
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

        // All threads should complete — createSession uses FIFO eviction, not rejection
        assertThat(successes.get() + failures.get()).isEqualTo(threadCount);
        assertThat(failures.get())
                .as("All session creations should succeed (FIFO eviction, not rejection)")
                .isZero();
        assertThat(successes.get()).isEqualTo(threadCount);

        // Final session count must equal the configured limit
        long sessionCount = sessionRepository.countByUserIdAndTenantIdAndExpiresAtAfter(
                userId, tenantId, Instant.now());
        assertThat(sessionCount)
                .as("Session count must equal configured max (%d) after %d concurrent creations",
                        MAX_SESSIONS, threadCount)
                .isEqualTo(MAX_SESSIONS);

        // Evicted session credentials must be in token_revocations.
        // With advisory lock serialization: first MAX_SESSIONS sessions are created
        // without eviction; each subsequent creation evicts exactly one oldest session,
        // revoking both its access and refresh tokens.
        int expectedEvictions = threadCount - MAX_SESSIONS;
        long revokedCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM token_revocations WHERE user_id = ? AND tenant_id = ?",
                Long.class, userId, tenantId);
        assertThat(revokedCount)
                .as("Each of %d evicted sessions should have both access + refresh tokens revoked",
                        expectedEvictions)
                .isGreaterThanOrEqualTo(expectedEvictions * 2L);
    }
}
