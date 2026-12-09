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

import ai.evacortex.nyravio.error.TenantResolutionException;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Routes JDBC connections to per-tenant DataSources based on the ambient
 * {@link TenantContext}.
 *
 * <p>Missing TenantContext causes an immediate failure — there is no
 * silent fallback to the control-plane database. Control-plane operations
 * (tenant registry, admin config) use the {@code controlPlaneDataSource}
 * directly via their own persistence unit.
 *
 * <p><b>Transaction guard:</b> once a DataSource is resolved within an
 * active transaction, the routing key is pinned. Any attempt to route to
 * a different tenant within the same transaction is rejected — this
 * prevents accidental cross-tenant data leaks through connection reuse.
 */
public class TenantRoutingDataSource extends AbstractRoutingDataSource {

    /**
     * Resource key for binding the transaction-scoped tenant ID via
     * {@link TransactionSynchronizationManager}. The bound value is
     * cleaned up automatically when the transaction completes.
     */
    static final Object TX_TENANT_KEY = new Object();

    private final TenantDataSourceRegistry registry;

    public TenantRoutingDataSource(TenantDataSourceRegistry registry,
                                   DataSource controlPlaneDataSource) {
        this.registry = registry;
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
            throw new TenantResolutionException(
                    "TenantContext is not set — tenant persistence requires an active tenant. "
                            + "Control-plane operations must use the controlPlaneDataSource directly.");
        }

        enforceTransactionGuard(tenantId);

        return registry.resolve(tenantId);
    }

    /**
     * Pins the tenant key for the duration of the current transaction.
     * A mismatch between the pinned key and the current TenantContext
     * within the same transaction indicates a programming error that
     * could lead to cross-tenant data access.
     */
    private void enforceTransactionGuard(String tenantId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            return;
        }

        String bound = (String) TransactionSynchronizationManager.getResource(TX_TENANT_KEY);
        if (bound == null) {
            TransactionSynchronizationManager.bindResource(TX_TENANT_KEY, tenantId);
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCompletion(int status) {
                            TransactionSynchronizationManager.unbindResourceIfPossible(TX_TENANT_KEY);
                        }
                    });
        } else if (!bound.equals(tenantId)) {
            throw new TenantResolutionException(
                    "Tenant context changed within an active transaction: "
                            + "bound='" + bound + "', current='" + tenantId + "'. "
                            + "Cross-tenant routing within a transaction is forbidden.");
        }
    }
}
