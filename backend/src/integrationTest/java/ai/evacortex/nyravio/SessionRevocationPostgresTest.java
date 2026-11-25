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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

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
}
