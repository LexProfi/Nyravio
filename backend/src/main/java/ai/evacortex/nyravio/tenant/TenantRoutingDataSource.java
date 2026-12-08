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

import java.util.Map;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;

/**
 * Routes JDBC connections based on the ambient {@link TenantContext}.
 *
 * <ul>
 *   <li>Null context → control-plane DataSource (tenant registry, pre-auth lookups)</li>
 *   <li>Set context → per-tenant DataSource resolved via {@link TenantDataSourceRegistry}</li>
 * </ul>
 *
 * <p>No cross-DataSource fallback: if a tenant's DataSource is unavailable the
 * call fails rather than silently routing to the control-plane database.
 */
public class TenantRoutingDataSource extends AbstractRoutingDataSource {

    private final TenantDataSourceRegistry registry;
    private final DataSource controlPlaneDataSource;

    public TenantRoutingDataSource(TenantDataSourceRegistry registry,
                                   DataSource controlPlaneDataSource) {
        this.registry = registry;
        this.controlPlaneDataSource = controlPlaneDataSource;
        // AbstractRoutingDataSource requires at least one target; routing is
        // handled entirely by determineTargetDataSource().
        setTargetDataSources(Map.of("__control_plane__", controlPlaneDataSource));
        setDefaultTargetDataSource(controlPlaneDataSource);
        afterPropertiesSet();
    }

    @Override
    protected Object determineCurrentLookupKey() {
        return TenantContext.get();
    }

    @Override
    protected DataSource determineTargetDataSource() {
        String tenantId = TenantContext.get();
        if (tenantId == null) {
            return controlPlaneDataSource;
        }
        return registry.resolve(tenantId);
    }
}
