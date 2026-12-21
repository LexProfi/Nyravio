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

import ai.evacortex.nyravio.PostgresIntegrationTestBase;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantRepository;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class AccountPostgresTest extends PostgresIntegrationTestBase {
    private static final String TENANT = "test-tenant";
    private static final String PASSWORD = "initial-password1";
    private static final String REPLACEMENT = "replacement-password2";

    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired PasswordService passwords;
    @Autowired PasswordResetService resets;
    @Autowired PasswordResetTokenRepository resetTokens;
    @Autowired SessionService sessions;
    @Autowired SessionRepository sessionRows;
    @Autowired SecurityEpochCacheService epochs;
    @Autowired TransactionTemplate transactions;

    private User user;
    private final String sessionId = UUID.randomUUID().toString();
    private final String token = UUID.randomUUID().toString();

    @BeforeEach
    void createAccount() {
        TenantContext.set(TENANT);
        if (!tenants.existsById(TENANT)) tenants.save(new Tenant(TENANT, "Account"));
        user = users.save(new User(TENANT, UUID.randomUUID() + "@test.local", "Account",
                passwords.hash(PASSWORD), Role.USER));
        sessions.createSession(sessionId, user.getId(), TENANT, UUID.randomUUID().toString(),
                UUID.randomUUID().toString(), "browser", "192.0.2.1", Instant.now().plusSeconds(600));
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    private User stored() {
        return users.findById(user.getId()).orElseThrow();
    }

    @Test
    void rollbackRestoresResetTokenPasswordAndSessionWithoutEvictingEpoch() {
        var reset = resetTokens.save(new PasswordResetToken(user.getId(), TENANT,
                MfaService.sha256(token), Instant.now().plusSeconds(300)));
        long generation = epochs.evictionGeneration();
        transactions.executeWithoutResult(status -> {
            resets.confirmReset(token, REPLACEMENT, TENANT);
            assertThat(sessionRows.existsById(sessionId)).isFalse();
            status.setRollbackOnly();
        });
        assertThat(resetTokens.findById(reset.getId()).orElseThrow().isUsed()).isFalse();
        assertThat(stored().getPasswordHash()).isEqualTo(user.getPasswordHash());
        assertThat(stored().getSecurityEpoch()).isEqualTo(user.getSecurityEpoch());
        assertThat(sessionRows.existsById(sessionId)).isTrue();
        assertThat(epochs.evictionGeneration()).isEqualTo(generation);
        resets.confirmReset(token, REPLACEMENT, TENANT);
        assertThat(epochs.evictionGeneration()).isGreaterThan(generation);
        assertThat(resetTokens.findById(reset.getId()).orElseThrow().isUsed()).isTrue();
        assertThat(passwords.verify(REPLACEMENT, stored().getPasswordHash())).isTrue();
        assertThat(sessionRows.existsById(sessionId)).isFalse();
    }

    @Test
    void concurrentConfirmationsConsumeOneResetTokenOnce() throws Exception {
        var reset = resetTokens.save(new PasswordResetToken(user.getId(), TENANT,
                MfaService.sha256(token), Instant.now().plusSeconds(300)));
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(() -> confirm(reset.getId(), barrier));
            var second = pool.submit(() -> confirm(reset.getId(), barrier));
            assertThat(first.get(20, TimeUnit.SECONDS)).isNotEqualTo(second.get(20, TimeUnit.SECONDS));
        }
        assertThat(stored().getSecurityEpoch()).isEqualTo(user.getSecurityEpoch() + 1);
        assertThat(sessionRows.existsById(sessionId)).isFalse();
    }

    private boolean confirm(String id, CyclicBarrier barrier) {
        TenantContext.set(TENANT);
        try {
            return transactions.execute(status -> {
                // Both persistence contexts hold the unused token before either confirmation.
                assertThat(resetTokens.findById(id).orElseThrow().isUsed()).isFalse();
                try {
                    barrier.await(10, TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                resets.confirmReset(token, REPLACEMENT, TENANT);
                return true;
            });
        } catch (InvalidResetTokenException rejected) {
            return false;
        } finally {
            TenantContext.clear();
        }
    }
}
