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
import ai.evacortex.nyravio.notification.NotificationService;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantRepository;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

class ResetNotificationPostgresTest extends PostgresIntegrationTestBase {
    @EnableTransactionManagement
    static class Transactions {}

    @Autowired private TransactionTemplate transactions;
    @Autowired private TenantRepository tenants;
    @Autowired private UserRepository users;
    @Autowired private JdbcTemplate jdbc;

    private final String tenant = UUID.randomUUID().toString();
    private final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
    private PasswordResetService resets;
    private User user;
    private int sends;
    private String deliveredHash;
    private Runnable duringDelivery = () -> {};

    @BeforeEach
    void setup(@Autowired ApplicationContext parent) {
        TenantContext.set(tenant);
        tenants.save(new Tenant(tenant, "Reset"));
        user = users.save(new User(tenant, "owner@example.test", "Owner", "unused", Role.USER));
        // Override only the external transport while sharing the real repositories and transaction manager.
        context.setParent(parent);
        context.registerBean(NotificationService.class, () -> new NotificationService() {
            @Override public boolean isAvailable() { return true; }

            @Override
            public void sendPasswordResetNotification(String email, String raw, String tenantId) {
                assertThat(tenantId).isEqualTo(tenant);
                assertThat(email).isEqualTo(user.getEmail());
                sends++;
                deliveredHash = MfaService.sha256(raw);
                duringDelivery.run();
            }
        }, definition -> definition.setPrimary(true));
        context.register(Transactions.class, PasswordResetService.class);
        context.refresh();
        resets = context.getBean(PasswordResetService.class);
    }

    @AfterEach
    void close() {
        context.close();
        TenantContext.clear();
    }

    @Test
    void rollbackNeverContactsTheTransport() {
        transactions.executeWithoutResult(status -> {
            resets.requestReset(user.getEmail(), tenant);
            status.setRollbackOnly();
        });
        assertThat(sends).isZero();
        assertThat(activeLinks()).isZero();
    }

    @Test
    void deliverySeesCommittedLinkAndAnUnlockedAccountFromAnotherConnection() {
        duringDelivery = () -> inAnotherThread(() -> transactions.executeWithoutResult(status -> {
            assertThat(jdbc.queryForObject("select id from users where id = ? for update nowait",
                    String.class, user.getId())).isEqualTo(user.getId());
            assertThat(activeLinks()).isOne();
        }));
        resets.requestReset(user.getEmail(), tenant);
        assertThat(sends).isOne();
    }

    @Test
    void replacementCommittedBeforeDeliverySuppressesTheSupersededLink() {
        transactions.executeWithoutResult(status -> {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    inAnotherThread(() -> resets.requestReset(user.getEmail(), tenant));
                }
            });
            resets.requestReset(user.getEmail(), tenant);
        });
        assertThat(sends).isOne();
        assertThat(activeLinks()).isOne();
        assertThat(jdbc.queryForObject("""
                select count(*) from password_reset_tokens
                where tenant_id = ? and user_id = ? and token_hash = ? and used_at is null
                """, Integer.class, tenant, user.getId(), deliveredHash)).isOne();
    }

    @Test
    void deliveryFailureCannotRevealAnAccountOrUndoIssuance() {
        duringDelivery = () -> { throw new IllegalStateException("Transport unavailable"); };
        resets.requestReset("unknown@example.test", tenant);
        assertThat(sends).isZero();
        resets.requestReset(user.getEmail(), tenant);
        assertThat(sends).isOne();
        assertThat(activeLinks()).isOne();
    }

    private int activeLinks() {
        return jdbc.queryForObject("""
                select count(*) from password_reset_tokens
                where tenant_id = ? and user_id = ? and used_at is null and expires_at >= current_timestamp
                """, Integer.class, tenant, user.getId());
    }

    private void inAnotherThread(Runnable task) {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            executor.submit(() -> {
                TenantContext.set(tenant);
                try {
                    task.run();
                } finally {
                    TenantContext.clear();
                }
            }).get(10, TimeUnit.SECONDS);
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }
}
