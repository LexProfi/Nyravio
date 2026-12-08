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

import java.sql.Connection;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TenantRoutingDataSourceTest {

    private DataSource controlPlaneDs;
    private DataSource tenantDs;
    private TenantDataSourceRegistry registry;
    private TenantRoutingDataSource routingDs;

    @BeforeEach
    void setUp() throws Exception {
        controlPlaneDs = mock(DataSource.class);
        tenantDs = mock(DataSource.class);
        registry = mock(TenantDataSourceRegistry.class);
        routingDs = new TenantRoutingDataSource(registry, controlPlaneDs);
        TenantContext.clear();
    }

    @AfterEach
    void cleanup() {
        TenantContext.clear();
    }

    @Test
    void nullContextRoutesToControlPlane() throws Exception {
        Connection cpConn = mock(Connection.class);
        when(controlPlaneDs.getConnection()).thenReturn(cpConn);

        Connection result = routingDs.getConnection();
        assertThat(result).isSameAs(cpConn);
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
                .thenThrow(new ai.evacortex.nyravio.error.TenantResolutionException(
                        "Tenant not found"));

        TenantContext.set("unknown");
        assertThatThrownBy(() -> routingDs.getConnection())
                .hasMessageContaining("Tenant not found");
    }

    @Test
    void determineCurrentLookupKeyReflectsContext() {
        assertThat(routingDs.determineCurrentLookupKey()).isNull();

        TenantContext.set("test-tenant");
        assertThat(routingDs.determineCurrentLookupKey()).isEqualTo("test-tenant");
    }
}
