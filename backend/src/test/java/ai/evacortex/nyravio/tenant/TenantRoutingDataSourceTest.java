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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.error.TenantResolutionException;
import java.sql.Connection;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class TenantRoutingDataSourceTest {

    private DataSource controlPlaneDs;
    private DataSource tenantDs;
    private TenantDataSourceRegistry registry;
    private TenantRoutingDataSource routingDs;

    @BeforeEach
    void setUp() {
        controlPlaneDs = mock(DataSource.class);
        tenantDs = mock(DataSource.class);
        registry = mock(TenantDataSourceRegistry.class);
        routingDs = new TenantRoutingDataSource(registry, controlPlaneDs);
        // Clean up any leftover state — transaction first, then context
        cleanupTransactionState();
        forceClearContext();
    }

    @AfterEach
    void cleanup() {
        cleanupTransactionState();
        forceClearContext();
    }

    @Test
    void nullContextThrows() {
        assertThatThrownBy(() -> routingDs.getConnection())
                .isInstanceOf(TenantResolutionException.class)
                .hasMessageContaining("TenantContext is not set");
    }

    @Test
    void setContextRoutesToTenantDataSource() throws Exception {
        Connection tenantConn = mock(Connection.class);
        when(registry.resolve("acme")).thenReturn(tenantDs);
        when(tenantDs.getConnection()).thenReturn(tenantConn);

        TenantContext.set("acme");
        Connection result = routingDs.getConnection();
        assertThat(result).isSameAs(tenantConn);
    }

    @Test
    void unknownTenantPropagatesException() {
        when(registry.resolve("unknown"))
                .thenThrow(new TenantResolutionException("Tenant not found"));

        TenantContext.set("unknown");
        assertThatThrownBy(() -> routingDs.getConnection())
                .isInstanceOf(TenantResolutionException.class)
                .hasMessageContaining("Tenant not found");
    }

    @Test
    void determineCurrentLookupKeyReflectsContext() {
        assertThat(routingDs.determineCurrentLookupKey()).isNull();

        TenantContext.set("test-tenant");
        assertThat(routingDs.determineCurrentLookupKey()).isEqualTo("test-tenant");
    }

    @Test
    void transactionGuardAllowsSameTenant() throws Exception {
        Connection tenantConn = mock(Connection.class);
        when(registry.resolve("acme")).thenReturn(tenantDs);
        when(tenantDs.getConnection()).thenReturn(tenantConn);

        beginTransaction();

        TenantContext.set("acme");
        routingDs.getConnection();
        // Second call with same tenant succeeds
        Connection result = routingDs.getConnection();
        assertThat(result).isSameAs(tenantConn);
    }

    @Test
    void transactionGuardRejectsDifferentTenantViaGetConnection() throws Exception {
        when(registry.resolve("acme")).thenReturn(tenantDs);
        when(tenantDs.getConnection()).thenReturn(mock(Connection.class));

        beginTransaction();

        TenantContext.set("acme");
        routingDs.getConnection();

        // Attempt to switch tenant via getConnection with different context
        // (simulates the case where context was changed externally)
        forceSetContext("other");
        assertThatThrownBy(() -> routingDs.getConnection())
                .isInstanceOf(TenantResolutionException.class)
                .hasMessageContaining("Tenant context changed within an active transaction")
                .hasMessageContaining("bound='acme'")
                .hasMessageContaining("current='other'");
    }

    @Test
    void contextSetRejectsDifferentTenantDuringTransaction() throws Exception {
        when(registry.resolve("acme")).thenReturn(tenantDs);
        when(tenantDs.getConnection()).thenReturn(mock(Connection.class));

        beginTransaction();
        TenantContext.set("acme");
        routingDs.getConnection(); // binds "acme" to the transaction

        // TenantContext.set("other") must fail — protects against Hibernate
        // connection reuse that bypasses determineTargetDataSource()
        assertThatThrownBy(() -> TenantContext.set("other"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Cannot switch tenant context")
                .hasMessageContaining("acme")
                .hasMessageContaining("other");
    }

    @Test
    void contextSetAllowsSameTenantDuringTransaction() throws Exception {
        when(registry.resolve("acme")).thenReturn(tenantDs);
        when(tenantDs.getConnection()).thenReturn(mock(Connection.class));

        beginTransaction();
        TenantContext.set("acme");
        routingDs.getConnection();

        // Re-setting the same tenant is safe
        TenantContext.set("acme");
        assertThat(TenantContext.get()).isEqualTo("acme");
    }

    @Test
    void contextClearRejectsDuringBoundTransaction() throws Exception {
        when(registry.resolve("acme")).thenReturn(tenantDs);
        when(tenantDs.getConnection()).thenReturn(mock(Connection.class));

        beginTransaction();
        TenantContext.set("acme");
        routingDs.getConnection();

        // Clearing context mid-transaction must fail
        assertThatThrownBy(() -> TenantContext.clear())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Cannot clear tenant context")
                .hasMessageContaining("acme");
    }

    @Test
    void transactionGuardResetsAfterTransactionCompletion() throws Exception {
        Connection tenantConn = mock(Connection.class);
        DataSource otherDs = mock(DataSource.class);
        Connection otherConn = mock(Connection.class);
        when(registry.resolve("acme")).thenReturn(tenantDs);
        when(registry.resolve("other")).thenReturn(otherDs);
        when(tenantDs.getConnection()).thenReturn(tenantConn);
        when(otherDs.getConnection()).thenReturn(otherConn);

        // First transaction
        beginTransaction();
        TenantContext.set("acme");
        routingDs.getConnection();

        // Complete first transaction — guard resets
        completeTransaction();

        // After transaction completes, context operations are free
        TenantContext.clear();
        TenantContext.set("other");

        // Second transaction with different tenant should succeed
        beginTransaction();
        Connection result = routingDs.getConnection();
        assertThat(result).isSameAs(otherConn);
    }

    @Test
    void noGuardOutsideTransaction() throws Exception {
        Connection acmeConn = mock(Connection.class);
        DataSource otherDs = mock(DataSource.class);
        Connection otherConn = mock(Connection.class);
        when(registry.resolve("acme")).thenReturn(tenantDs);
        when(registry.resolve("other")).thenReturn(otherDs);
        when(tenantDs.getConnection()).thenReturn(acmeConn);
        when(otherDs.getConnection()).thenReturn(otherConn);

        // Without a transaction, switching tenants is allowed
        TenantContext.set("acme");
        assertThat(routingDs.getConnection()).isSameAs(acmeConn);

        TenantContext.clear();
        TenantContext.set("other");
        assertThat(routingDs.getConnection()).isSameAs(otherConn);
    }

    // ── Eager binding tests ───────────────────────────────────────────

    @Test
    void eagerBindingOnSetDuringActiveTransaction() {
        beginTransaction();
        TenantContext.set("acme");

        // TX_TENANT_KEY must be bound immediately at set() time — not
        // deferred to getConnection(). This closes the window where
        // context could be changed between tx start and first connection.
        String bound = (String) TransactionSynchronizationManager
                .getResource(TenantRoutingDataSource.TX_TENANT_KEY);
        assertThat(bound).isEqualTo("acme");
    }

    @Test
    void rejectsTenantSwitchDuringTransactionBeforeAnyConnection() {
        beginTransaction();
        TenantContext.set("acme");

        // Even without calling getConnection(), switching tenant is rejected
        // because the eager binding is already in place.
        assertThatThrownBy(() -> TenantContext.set("other"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Cannot switch tenant context")
                .hasMessageContaining("acme");
    }

    @Test
    void rejectsClearDuringTransactionBeforeAnyConnection() {
        beginTransaction();
        TenantContext.set("acme");

        // Clearing context must also fail — the eager binding prevents it
        assertThatThrownBy(() -> TenantContext.clear())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Cannot clear tenant context")
                .hasMessageContaining("acme");
    }

    @Test
    void noEagerBindingOutsideTransaction() {
        // Without a transaction, set() does not create a binding
        TenantContext.set("acme");

        assertThat(TransactionSynchronizationManager
                .hasResource(TenantRoutingDataSource.TX_TENANT_KEY)).isFalse();
    }

    // ── Helpers ────────────────────────────────────────────────────────

    private void beginTransaction() {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.initSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(true);
    }

    private void completeTransaction() {
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_COMMITTED));
        TransactionSynchronizationManager.clearSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(false);
        TransactionSynchronizationManager.unbindResourceIfPossible(TenantRoutingDataSource.TX_TENANT_KEY);
    }

    private void cleanupTransactionState() {
        TransactionSynchronizationManager.unbindResourceIfPossible(TenantRoutingDataSource.TX_TENANT_KEY);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    /**
     * Bypasses the transaction guard for test cleanup. Uses the ThreadLocal
     * directly since TenantContext.clear() may throw during active transactions.
     */
    private static void forceClearContext() {
        try {
            TenantContext.clear();
        } catch (IllegalStateException ignored) {
            // Guard prevents clear during transaction — force via reflection
            // is fragile; instead, ensure transaction state is cleaned first.
        }
    }

    /**
     * Sets context bypassing the guard — only for testing getConnection()
     * behavior with inconsistent state.
     */
    private static void forceSetContext(String tenantId) {
        // Temporarily deactivate transaction to allow context change,
        // then reactivate
        TransactionSynchronizationManager.setActualTransactionActive(false);
        TenantContext.set(tenantId);
        TransactionSynchronizationManager.setActualTransactionActive(true);
    }
}
