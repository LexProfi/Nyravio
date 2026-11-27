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
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Verifies token revocation and security epoch operations against real
 * PostgreSQL, exercising production code paths (not raw JDBC).
 *
 * <p>TEST-01: {@link #duplicateRevocationIsIdempotent()} calls
 * {@link SessionService#revokeAllForUser} which triggers the
 * database-aware {@code BulkRevocationOperationsImpl} with real
 * {@code INSERT ... ON CONFLICT (jti) DO NOTHING} on PostgreSQL.
 *
 * <p>TEST-02: {@link #securityEpochIncrementIsAtomic()} calls
 * {@link UserRepository#incrementSecurityEpoch} which executes the
 * production JPQL {@code UPDATE User SET securityEpoch = securityEpoch + 1}.
 */
class SessionRevocationPostgresTest extends PostgresIntegrationTestBase {

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private SessionRepository sessionRepository;

    @Autowired
    private SessionService sessionService;

    @Autowired
    private TokenRevocationRepository tokenRevocationRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @Transactional
    void duplicateRevocationIsIdempotent() {
        Tenant tenant = tenantRepository.save(new Tenant("rev-test", "Rev Test"));
        User user = userRepository.save(
                new User(tenant.getId(), "rev@test.com", "RevUser", "$2a$04$dummy", Role.USER));

        Instant expires = Instant.now().plusSeconds(3600);
        Session s1 = sessionRepository.save(new Session(
                user.getId(), tenant.getId(), "refresh-1", "access-1", "agent", "127.0.0.1", expires));
        Session s2 = sessionRepository.save(new Session(
                user.getId(), tenant.getId(), "refresh-2", "access-2", "agent", "127.0.0.1", expires));

        // First revocation — creates token_revocations rows via ON CONFLICT DO NOTHING
        sessionService.revokeAllForUser(user.getId(), tenant.getId());

        assertThat(tokenRevocationRepository.existsByJti(s1.getAccessTokenJti())).isTrue();
        assertThat(tokenRevocationRepository.existsByJti(s1.getRefreshTokenJti())).isTrue();
        assertThat(tokenRevocationRepository.existsByJti(s2.getAccessTokenJti())).isTrue();
        assertThat(tokenRevocationRepository.existsByJti(s2.getRefreshTokenJti())).isTrue();

        long countAfterFirst = tokenRevocationRepository.countByExpiresAtAfter(Instant.now());

        // Create new sessions and revoke again — idempotent for already-revoked JTIs
        Session s3 = sessionRepository.save(new Session(
                user.getId(), tenant.getId(), "refresh-3", "access-3", "agent", "127.0.0.1", expires));
        sessionService.revokeAllForUser(user.getId(), tenant.getId());

        assertThat(tokenRevocationRepository.existsByJti(s3.getAccessTokenJti())).isTrue();
        assertThat(tokenRevocationRepository.existsByJti(s3.getRefreshTokenJti())).isTrue();

        // Original revocations still present (not duplicated or lost)
        assertThat(tokenRevocationRepository.existsByJti(s1.getAccessTokenJti())).isTrue();
        assertThat(tokenRevocationRepository.existsByJti(s2.getRefreshTokenJti())).isTrue();
    }

    @Test
    @Transactional
    void securityEpochIncrementIsAtomic() {
        Tenant tenant = tenantRepository.save(new Tenant("epoch-test", "Epoch"));
        User user = userRepository.save(
                new User(tenant.getId(), "epoch@test.com", "Epoch", "$2a$04$dummy", Role.USER));

        assertThat(user.getSecurityEpoch()).isZero();

        // Increment via production repository method
        int rows = userRepository.incrementSecurityEpoch(user.getId());
        assertThat(rows).isEqualTo(1);

        Long epoch = userRepository.findSecurityEpochById(user.getId()).orElse(null);
        assertThat(epoch).isEqualTo(1L);

        // Increment again
        userRepository.incrementSecurityEpoch(user.getId());
        epoch = userRepository.findSecurityEpochById(user.getId()).orElse(null);
        assertThat(epoch).isEqualTo(2L);
    }

    /**
     * TEST-01 production upsert: exercises the actual
     * {@code INSERT ... ON CONFLICT (jti) DO NOTHING} path by revoking
     * sessions, re-creating them with the same JTIs, and revoking again.
     * Verifies duplicate handling, ownership, and monotonic retention.
     */
    @Test
    @Transactional
    void productionUpsertHandlesDuplicateJtiWithOwnershipAndRetention() {
        Tenant tenant = tenantRepository.save(new Tenant("upsert-dup", "Upsert Dup"));
        User user = userRepository.save(new User(
                tenant.getId(), "upsert@test.com", "UpsertUser", "$2a$04$dummy", Role.USER));

        Instant expires = Instant.now().plusSeconds(3600);
        sessionRepository.save(new Session(
                user.getId(), tenant.getId(),
                "r-upsert-1", "a-upsert-1", "agent", "127.0.0.1", expires));
        sessionRepository.save(new Session(
                user.getId(), tenant.getId(),
                "r-upsert-2", "a-upsert-2", "agent", "127.0.0.1", expires));

        // First bulk revocation through the production code path
        sessionService.revokeAllForUser(user.getId(), tenant.getId());

        // Verify all 4 JTIs are revoked
        assertThat(tokenRevocationRepository.existsByJti("a-upsert-1")).isTrue();
        assertThat(tokenRevocationRepository.existsByJti("r-upsert-1")).isTrue();
        assertThat(tokenRevocationRepository.existsByJti("a-upsert-2")).isTrue();
        assertThat(tokenRevocationRepository.existsByJti("r-upsert-2")).isTrue();

        // Verify ownership on persisted revocation entries
        Long userOwnedCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM token_revocations "
                + "WHERE user_id = ? AND tenant_id = ? AND jti IN (?, ?, ?, ?)",
                Long.class, user.getId(), tenant.getId(),
                "a-upsert-1", "r-upsert-1", "a-upsert-2", "r-upsert-2");
        assertThat(userOwnedCount)
                .as("All 4 revocation entries must have correct user_id and tenant_id")
                .isEqualTo(4);

        // Record created_at of the first insertion for monotonic retention check
        Instant originalCreatedAt = jdbcTemplate.queryForObject(
                "SELECT created_at FROM token_revocations WHERE jti = ?",
                Instant.class, "a-upsert-1");
        assertThat(originalCreatedAt).isNotNull();

        long countAfterFirst = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM token_revocations WHERE user_id = ?",
                Long.class, user.getId());

        // Re-create sessions with the SAME JTIs
        sessionRepository.save(new Session(
                user.getId(), tenant.getId(),
                "r-upsert-1", "a-upsert-1", "agent", "127.0.0.1", expires));
        sessionRepository.save(new Session(
                user.getId(), tenant.getId(),
                "r-upsert-2", "a-upsert-2", "agent", "127.0.0.1", expires));

        // Second revocation — same JTIs go through ON CONFLICT (jti) DO NOTHING
        sessionService.revokeAllForUser(user.getId(), tenant.getId());

        // Entries still exist (not accidentally deleted or corrupted)
        assertThat(tokenRevocationRepository.existsByJti("a-upsert-1")).isTrue();
        assertThat(tokenRevocationRepository.existsByJti("r-upsert-2")).isTrue();

        // Count unchanged — ON CONFLICT DO NOTHING did not create duplicate entries
        long countAfterSecond = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM token_revocations WHERE user_id = ?",
                Long.class, user.getId());
        assertThat(countAfterSecond)
                .as("Duplicate JTIs must be silently ignored — no new entries created")
                .isEqualTo(countAfterFirst);

        // Monotonic retention: original created_at timestamp is preserved
        Instant retainedCreatedAt = jdbcTemplate.queryForObject(
                "SELECT created_at FROM token_revocations WHERE jti = ?",
                Instant.class, "a-upsert-1");
        assertThat(retainedCreatedAt)
                .as("Original created_at must be preserved (DO NOTHING, not DO UPDATE)")
                .isEqualTo(originalCreatedAt);
    }

    /**
     * TEST-01 rollback: verifies that if the transaction containing the
     * production bulk revocation rolls back, no token_revocations entries
     * are persisted.
     */
    @Test
    void productionUpsertRollbackDoesNotPersist() {
        String tenantId = "rb-" + UUID.randomUUID().toString().substring(0, 8);
        String userId = transactionTemplate.execute(status -> {
            Tenant tenant = tenantRepository.save(new Tenant(tenantId, "Rollback Test"));
            User user = userRepository.save(new User(
                    tenant.getId(), "rb@test.com", "RBUser", "$2a$04$dummy", Role.USER));

            Instant expires = Instant.now().plusSeconds(3600);
            sessionRepository.save(new Session(
                    user.getId(), tenant.getId(),
                    "r-rb-1", "a-rb-1", "agent", "127.0.0.1", expires));
            sessionRepository.save(new Session(
                    user.getId(), tenant.getId(),
                    "r-rb-2", "a-rb-2", "agent", "127.0.0.1", expires));
            return user.getId();
        });

        // Execute bulk revocation inside a transaction that is marked for rollback
        transactionTemplate.execute(status -> {
            // Call the production bulk upsert (INSERT ... ON CONFLICT DO NOTHING)
            sessionRepository.bulkRevokeTokens(userId, tenantId);

            // Within the transaction, the entries should be visible
            assertThat(tokenRevocationRepository.existsByJti("a-rb-1"))
                    .as("Revocation visible within the same transaction")
                    .isTrue();

            // Force rollback
            status.setRollbackOnly();
            return null;
        });

        // After rollback, no revocation entries should exist
        assertThat(tokenRevocationRepository.existsByJti("a-rb-1"))
                .as("Rollback must erase all revocation entries")
                .isFalse();
        assertThat(tokenRevocationRepository.existsByJti("r-rb-1"))
                .as("Rollback must erase all revocation entries")
                .isFalse();
        assertThat(tokenRevocationRepository.existsByJti("a-rb-2"))
                .as("Rollback must erase all revocation entries")
                .isFalse();
        assertThat(tokenRevocationRepository.existsByJti("r-rb-2"))
                .as("Rollback must erase all revocation entries")
                .isFalse();
    }
}
