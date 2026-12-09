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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.error.TenantResolutionException;
import ai.evacortex.nyravio.secret.SecretResolutionService;
import java.lang.reflect.Field;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.concurrent.ConcurrentHashMap;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Verifies admission and pool lifecycle:
 * <ul>
 *   <li>Authoritative admission rejects suspended tenant immediately
 *       (no stale TTL cache)</li>
 *   <li>Fail-closed admission when control-plane is unreachable</li>
 *   <li>Per-transaction admission deduplication avoids per-query overhead</li>
 * </ul>
 */
class TenantDataSourceRegistryTest {

    @AfterEach
    void cleanup() {
        TransactionSynchronizationManager.unbindResourceIfPossible(
                TenantDataSourceRegistry.ADMISSION_GATE_KEY);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    @Test
    void admissionFailsClosedOnControlPlaneError() throws Exception {
        DataSource controlPlane = mock(DataSource.class);
        Connection conn = mock(Connection.class);
        when(controlPlane.getConnection()).thenReturn(conn);
        when(conn.prepareStatement(anyString()))
                .thenThrow(new SQLException("connection refused"));

        TenantDataSourceRegistry registry = createRegistry(controlPlane);

        // Inject a pool so we can verify it's retained
        DataSource tenantDs = mock(DataSource.class);
        injectPool(registry, "test-tenant",
                new TenantDataSourceRegistry.CachedPool(tenantDs));

        // Resolve must fail — control-plane unreachable
        assertThatThrownBy(() -> registry.resolve("test-tenant"))
                .isInstanceOf(TenantResolutionException.class)
                .hasMessageContaining("control-plane unreachable");

        // Pool must NOT be evicted — retained for retry when CP recovers
        assertThat(getPoolsMap(registry).containsKey("test-tenant")).isTrue();
    }

    @Test
    void suspendedTenantRejectedImmediatelyWithCachedPool() throws Exception {
        // Simulates cross-instance suspension: pool is cached from before
        // suspension, but authoritative check sees SUSPENDED immediately.
        Connection conn = mock(Connection.class);
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        DataSource controlPlane = mock(DataSource.class);
        when(controlPlane.getConnection()).thenReturn(conn);
        when(conn.prepareStatement(anyString())).thenReturn(ps);
        when(ps.executeQuery()).thenReturn(rs);
        when(rs.next()).thenReturn(true);
        when(rs.getString("status")).thenReturn("SUSPENDED");

        TenantDataSourceRegistry registry = createRegistry(controlPlane);

        DataSource tenantDs = mock(DataSource.class);
        injectPool(registry, "suspended-tenant",
                new TenantDataSourceRegistry.CachedPool(tenantDs));

        // Must reject immediately — no TTL grace period
        assertThatThrownBy(() -> registry.resolve("suspended-tenant"))
                .isInstanceOf(TenantResolutionException.class)
                .hasMessageContaining("not active");

        // Pool must be evicted
        assertThat(getPoolsMap(registry).containsKey("suspended-tenant"))
                .isFalse();
    }

    @Test
    void admissionDeduplicatedWithinTransaction() throws Exception {
        Connection conn = mock(Connection.class);
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        DataSource controlPlane = mock(DataSource.class);
        when(controlPlane.getConnection()).thenReturn(conn);
        when(conn.prepareStatement(anyString())).thenReturn(ps);
        when(ps.executeQuery()).thenReturn(rs);
        when(rs.next()).thenReturn(true);
        when(rs.getString("status")).thenReturn("ACTIVE");

        TenantDataSourceRegistry registry = createRegistry(controlPlane);

        DataSource tenantDs = mock(DataSource.class);
        injectPool(registry, "dedup-tenant",
                new TenantDataSourceRegistry.CachedPool(tenantDs));

        // Start a transaction
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);

        registry.resolve("dedup-tenant"); // first call → authoritative check
        registry.resolve("dedup-tenant"); // second call → deduplicated

        // Control-plane queried exactly once (admission), not per-resolve
        verify(conn, times(1)).prepareStatement(anyString());
    }

    @Test
    void admissionGateCleanedUpOnTransactionCompletion() throws Exception {
        Connection conn = mock(Connection.class);
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        DataSource controlPlane = mock(DataSource.class);
        when(controlPlane.getConnection()).thenReturn(conn);
        when(conn.prepareStatement(anyString())).thenReturn(ps);
        when(ps.executeQuery()).thenReturn(rs);
        when(rs.next()).thenReturn(true);
        when(rs.getString("status")).thenReturn("ACTIVE");

        TenantDataSourceRegistry registry = createRegistry(controlPlane);

        DataSource tenantDs = mock(DataSource.class);
        injectPool(registry, "cleanup-tenant",
                new TenantDataSourceRegistry.CachedPool(tenantDs));

        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);

        registry.resolve("cleanup-tenant");

        // Gate resource bound
        assertThat(TransactionSynchronizationManager.hasResource(
                TenantDataSourceRegistry.ADMISSION_GATE_KEY)).isTrue();

        // Simulate transaction completion
        for (TransactionSynchronization sync :
                TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCompletion(TransactionSynchronization.STATUS_COMMITTED);
        }

        // Gate resource cleaned up
        assertThat(TransactionSynchronizationManager.hasResource(
                TenantDataSourceRegistry.ADMISSION_GATE_KEY)).isFalse();
    }

    // ── REQUIRES_NEW / REQUIRED admission gate propagation ────────────

    @Test
    void requiresNewReceivesFreshAdmissionCheck() throws Exception {
        DataSource txDataSource = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .generateUniqueName(true)
                .build();
        DataSourceTransactionManager txManager =
                new DataSourceTransactionManager(txDataSource);

        Connection cpConn = mock(Connection.class);
        PreparedStatement cpPs = mock(PreparedStatement.class);
        ResultSet cpRs = mock(ResultSet.class);
        DataSource controlPlane = mock(DataSource.class);
        when(controlPlane.getConnection()).thenReturn(cpConn);
        when(cpConn.prepareStatement(anyString())).thenReturn(cpPs);
        when(cpPs.executeQuery()).thenReturn(cpRs);
        when(cpRs.next()).thenReturn(true);
        when(cpRs.getString("status")).thenReturn("ACTIVE");

        TenantDataSourceRegistry registry = createRegistry(controlPlane);
        DataSource tenantDs = mock(DataSource.class);
        injectPool(registry, "tx-tenant",
                new TenantDataSourceRegistry.CachedPool(tenantDs));

        TransactionTemplate outer = new TransactionTemplate(txManager);
        outer.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);

        TransactionTemplate inner = new TransactionTemplate(txManager);
        inner.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        outer.executeWithoutResult(outerStatus -> {
            registry.resolve("tx-tenant");   // 1st: authoritative check
            registry.resolve("tx-tenant");   // 2nd: deduplicated

            inner.executeWithoutResult(innerStatus -> {
                // Gate must NOT be inherited from suspended outer TX
                assertThat(TransactionSynchronizationManager.hasResource(
                        TenantDataSourceRegistry.ADMISSION_GATE_KEY)).isFalse();
                registry.resolve("tx-tenant"); // 3rd: new authoritative check
            });

            // After inner TX: outer gate must be restored
            assertThat(TransactionSynchronizationManager.hasResource(
                    TenantDataSourceRegistry.ADMISSION_GATE_KEY)).isTrue();
            registry.resolve("tx-tenant");   // 4th: deduplicated
        });

        // Exactly 2 authoritative checks: outer first + inner first
        verify(cpConn, times(2)).prepareStatement(anyString());
    }

    @Test
    void requiredJoinReusesTxAdmissionGate() throws Exception {
        DataSource txDataSource = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .generateUniqueName(true)
                .build();
        DataSourceTransactionManager txManager =
                new DataSourceTransactionManager(txDataSource);

        Connection cpConn = mock(Connection.class);
        PreparedStatement cpPs = mock(PreparedStatement.class);
        ResultSet cpRs = mock(ResultSet.class);
        DataSource controlPlane = mock(DataSource.class);
        when(controlPlane.getConnection()).thenReturn(cpConn);
        when(cpConn.prepareStatement(anyString())).thenReturn(cpPs);
        when(cpPs.executeQuery()).thenReturn(cpRs);
        when(cpRs.next()).thenReturn(true);
        when(cpRs.getString("status")).thenReturn("ACTIVE");

        TenantDataSourceRegistry registry = createRegistry(controlPlane);
        DataSource tenantDs = mock(DataSource.class);
        injectPool(registry, "tx-tenant",
                new TenantDataSourceRegistry.CachedPool(tenantDs));

        TransactionTemplate outer = new TransactionTemplate(txManager);
        outer.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);

        TransactionTemplate inner = new TransactionTemplate(txManager);
        inner.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);

        outer.executeWithoutResult(outerStatus -> {
            registry.resolve("tx-tenant");   // authoritative check

            inner.executeWithoutResult(innerStatus -> {
                // REQUIRED joins outer TX — gate inherited
                assertThat(TransactionSynchronizationManager.hasResource(
                        TenantDataSourceRegistry.ADMISSION_GATE_KEY)).isTrue();
                registry.resolve("tx-tenant"); // deduplicated
            });

            registry.resolve("tx-tenant");   // still deduplicated
        });

        // Only 1 authoritative check — REQUIRED joins, no new check
        verify(cpConn, times(1)).prepareStatement(anyString());
    }

    // ── Helpers ──────────────────────────────────────────────────────────

    private static TenantDataSourceRegistry createRegistry(DataSource controlPlane) {
        TenantProperties props = new TenantProperties(false, "default",
                new TenantProperties.PoolConfig(5, 1, 10_000, 600_000, 5_000));
        SecretResolutionService secrets = mock(SecretResolutionService.class);
        return new TenantDataSourceRegistry(controlPlane, props, secrets);
    }

    private static void injectPool(TenantDataSourceRegistry registry,
                                    String tenantId,
                                    TenantDataSourceRegistry.CachedPool pool)
            throws Exception {
        getPoolsMap(registry).put(tenantId, pool);
    }

    @SuppressWarnings("unchecked")
    private static ConcurrentHashMap<String, TenantDataSourceRegistry.CachedPool>
    getPoolsMap(TenantDataSourceRegistry registry) throws Exception {
        Field field = TenantDataSourceRegistry.class.getDeclaredField("pools");
        field.setAccessible(true);
        return (ConcurrentHashMap<String, TenantDataSourceRegistry.CachedPool>)
                field.get(registry);
    }
}
