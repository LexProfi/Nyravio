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
package ai.evacortex.nyravio.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Verifies {@link TenantAwareTransactionManager} with real Spring
 * transaction infrastructure (not mocks). Uses an H2 DataSource and
 * {@link DataSourceTransactionManager} to exercise REQUIRED,
 * REQUIRES_NEW, commit, and rollback flows.
 */
class TenantAwareTransactionManagerTest {

    private TenantAwareTransactionManager txManager;

    @BeforeEach
    void setUp() {
        DataSource dataSource = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .generateUniqueName(true)
                .build();
        txManager = new TenantAwareTransactionManager(
                new DataSourceTransactionManager(dataSource));
        forceClearAll();
    }

    @AfterEach
    void cleanup() {
        forceClearAll();
    }

    @Test
    void requiredPropagationBindsTenantOnNewTransaction() {
        TenantContext.set("acme");
        TransactionTemplate tt = newTemplate(TransactionDefinition.PROPAGATION_REQUIRED);

        tt.executeWithoutResult(status -> {
            assertThat(boundTenant()).isEqualTo("acme");
        });

        assertThat(TransactionSynchronizationManager
                .hasResource(TenantRoutingDataSource.TX_TENANT_KEY)).isFalse();
        TenantContext.clear();
    }

    @Test
    void joinExistingTransactionPreservesOuterBinding() {
        TenantContext.set("acme");
        TransactionTemplate outer = newTemplate(TransactionDefinition.PROPAGATION_REQUIRED);

        outer.executeWithoutResult(outerStatus -> {
            assertThat(boundTenant()).isEqualTo("acme");

            TransactionTemplate inner = newTemplate(TransactionDefinition.PROPAGATION_REQUIRED);
            inner.executeWithoutResult(innerStatus ->
                    assertThat(boundTenant()).isEqualTo("acme"));

            assertThat(boundTenant()).isEqualTo("acme");
        });

        TenantContext.clear();
    }

    @Test
    void requiresNewWithSameTenantSucceeds() {
        TenantContext.set("acme");
        TransactionTemplate outer = newTemplate(TransactionDefinition.PROPAGATION_REQUIRED);

        outer.executeWithoutResult(outerStatus -> {
            assertThat(boundTenant()).isEqualTo("acme");

            TransactionTemplate inner = newTemplate(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            inner.executeWithoutResult(innerStatus ->
                    assertThat(boundTenant()).isEqualTo("acme"));

            assertThat(boundTenant()).isEqualTo("acme");
        });

        TenantContext.clear();
    }

    @Test
    void commitCleansUpBinding() {
        TenantContext.set("acme");
        TransactionTemplate tt = newTemplate(TransactionDefinition.PROPAGATION_REQUIRED);

        tt.executeWithoutResult(status ->
                assertThat(boundTenant()).isEqualTo("acme"));

        assertThat(TransactionSynchronizationManager
                .hasResource(TenantRoutingDataSource.TX_TENANT_KEY)).isFalse();
        TenantContext.clear();
    }

    @Test
    void rollbackCleansUpBinding() {
        TenantContext.set("acme");
        TransactionTemplate tt = newTemplate(TransactionDefinition.PROPAGATION_REQUIRED);

        try {
            tt.executeWithoutResult(status -> {
                assertThat(boundTenant()).isEqualTo("acme");
                throw new RuntimeException("force rollback");
            });
        } catch (RuntimeException expected) {
            // Expected — rollback triggered
        }

        assertThat(TransactionSynchronizationManager
                .hasResource(TenantRoutingDataSource.TX_TENANT_KEY)).isFalse();
        TenantContext.clear();
    }

    @Test
    void tenantSwitchBetweenTransactionsAllowed() {
        TenantContext.set("acme");
        TransactionTemplate tt = newTemplate(TransactionDefinition.PROPAGATION_REQUIRED);

        tt.executeWithoutResult(status ->
                assertThat(boundTenant()).isEqualTo("acme"));

        TenantContext.clear();
        TenantContext.set("other");

        tt.executeWithoutResult(status ->
                assertThat(boundTenant()).isEqualTo("other"));

        TenantContext.clear();
    }

    @Test
    void noBindingWhenTenantContextIsNull() {
        TransactionTemplate tt = newTemplate(TransactionDefinition.PROPAGATION_REQUIRED);

        tt.executeWithoutResult(status ->
                assertThat(TransactionSynchronizationManager
                        .hasResource(TenantRoutingDataSource.TX_TENANT_KEY)).isFalse());
    }

    @Test
    void tenantSwitchWithinTransactionRejected() {
        TenantContext.set("acme");
        TransactionTemplate tt = newTemplate(TransactionDefinition.PROPAGATION_REQUIRED);

        tt.executeWithoutResult(status -> {
            assertThat(boundTenant()).isEqualTo("acme");

            assertThatThrownBy(() -> TenantContext.set("other"))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Cannot switch tenant context");
        });

        TenantContext.clear();
    }

    @Test
    void clearWithinTransactionRejected() {
        TenantContext.set("acme");
        TransactionTemplate tt = newTemplate(TransactionDefinition.PROPAGATION_REQUIRED);

        tt.executeWithoutResult(status -> {
            assertThat(boundTenant()).isEqualTo("acme");

            assertThatThrownBy(() -> TenantContext.clear())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Cannot clear tenant context");
        });

        TenantContext.clear();
    }

    // ── Helpers ──────────────────────────────────────────────────────────

    private TransactionTemplate newTemplate(int propagation) {
        TransactionTemplate tt = new TransactionTemplate(txManager);
        tt.setPropagationBehavior(propagation);
        return tt;
    }

    private static String boundTenant() {
        return (String) TransactionSynchronizationManager
                .getResource(TenantRoutingDataSource.TX_TENANT_KEY);
    }

    private static void forceClearAll() {
        TransactionSynchronizationManager.unbindResourceIfPossible(
                TenantRoutingDataSource.TX_TENANT_KEY);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(false);
        try {
            TenantContext.clear();
        } catch (IllegalStateException ignored) {
            // Guard may prevent clear — tx state already cleaned above
        }
    }
}
