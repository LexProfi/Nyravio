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
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.error.TenantResolutionException;
import ai.evacortex.nyravio.secret.SecretResolutionService;
import java.lang.reflect.Field;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

/**
 * Verifies fail-closed admission behavior when the control-plane
 * database is unreachable during pool revalidation.
 */
class TenantDataSourceRegistryTest {

    @Test
    void revalidationFailsClosedOnControlPlaneError() throws Exception {
        DataSource controlPlane = mock(DataSource.class);
        Connection conn = mock(Connection.class);
        when(controlPlane.getConnection()).thenReturn(conn);
        when(conn.prepareStatement(anyString()))
                .thenThrow(new SQLException("connection refused"));

        TenantProperties props = new TenantProperties(false, "default",
                new TenantProperties.PoolConfig(5, 1, 10_000, 600_000, 5_000));
        SecretResolutionService secrets = mock(SecretResolutionService.class);

        TenantDataSourceRegistry registry =
                new TenantDataSourceRegistry(controlPlane, props, secrets);

        // Inject a stale pool entry (validated 60s ago, past 5s interval)
        DataSource tenantDs = mock(DataSource.class);
        injectCachedPool(registry, "test-tenant",
                new TenantDataSourceRegistry.CachedPool(
                        tenantDs, Instant.now().minusSeconds(60)));

        // Resolve must fail — control-plane unreachable
        assertThatThrownBy(() -> registry.resolve("test-tenant"))
                .isInstanceOf(TenantResolutionException.class)
                .hasMessageContaining("control-plane unreachable");

        // Pool must NOT be evicted — retained for retry when CP recovers
        assertThat(getPoolsMap(registry).containsKey("test-tenant")).isTrue();
    }

    @Test
    void revalidationEvictsNonActiveTenant() throws Exception {
        DataSource controlPlane = mock(DataSource.class);
        Connection conn = mock(Connection.class);
        var ps = mock(java.sql.PreparedStatement.class);
        var rs = mock(java.sql.ResultSet.class);
        when(controlPlane.getConnection()).thenReturn(conn);
        when(conn.prepareStatement(anyString())).thenReturn(ps);
        when(ps.executeQuery()).thenReturn(rs);
        when(rs.next()).thenReturn(true);
        when(rs.getString("status")).thenReturn("SUSPENDED");

        TenantProperties props = new TenantProperties(false, "default",
                new TenantProperties.PoolConfig(5, 1, 10_000, 600_000, 5_000));
        SecretResolutionService secrets = mock(SecretResolutionService.class);

        TenantDataSourceRegistry registry =
                new TenantDataSourceRegistry(controlPlane, props, secrets);

        DataSource tenantDs = mock(DataSource.class);
        injectCachedPool(registry, "suspended-tenant",
                new TenantDataSourceRegistry.CachedPool(
                        tenantDs, Instant.now().minusSeconds(60)));

        // Resolve must fail — tenant suspended
        assertThatThrownBy(() -> registry.resolve("suspended-tenant"))
                .isInstanceOf(TenantResolutionException.class)
                .hasMessageContaining("not active");

        // Pool must be evicted
        assertThat(getPoolsMap(registry).containsKey("suspended-tenant")).isFalse();
    }

    // ── Helpers ──────────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    private static void injectCachedPool(TenantDataSourceRegistry registry,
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
