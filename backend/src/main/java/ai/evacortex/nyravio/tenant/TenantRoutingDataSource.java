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
 * <p><b>Transaction guard:</b> the tenant identity is immutably bound to
 * each transaction scope. Binding is layered for defense-in-depth:
 * <ol>
 *   <li>{@link TenantContext#set} binds eagerly when called during an
 *       active transaction (covers tenant set inside @Transactional).</li>
 *   <li>{@link TenantAwareTransactionManager} binds at transaction start
 *       when TenantContext is already set (covers the common filter→tx
 *       flow).</li>
 *   <li>{@link #enforceTransactionGuard} binds as a safety net on the
 *       first {@code getConnection()} call if neither prior path fired
 *       (e.g., manual transaction management in tests).</li>
 * </ol>
 * A mismatch between the bound key and the current TenantContext at any
 * point within the transaction is rejected immediately.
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
     * Verifies the transaction-scoped tenant binding on each connection
     * acquisition. If neither {@link TenantContext#set} nor
     * {@link TenantAwareTransactionManager} bound eagerly (e.g., manual
     * transaction management in tests), this method acts as a safety net
     * and creates the binding here.
     */
    void enforceTransactionGuard(String tenantId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            return;
        }

        String bound = (String) TransactionSynchronizationManager.getResource(TX_TENANT_KEY);
        if (bound == null) {
            // Safety-net binding — primary binding is in TenantContext.set()
            // and TenantAwareTransactionManager.
            TenantContext.bindToTransactionIfActive(tenantId);
        } else if (!bound.equals(tenantId)) {
            throw new TenantResolutionException(
                    "Tenant context changed within an active transaction: "
                            + "bound='" + bound + "', current='" + tenantId + "'. "
                            + "Cross-tenant routing within a transaction is forbidden.");
        }
    }
}
