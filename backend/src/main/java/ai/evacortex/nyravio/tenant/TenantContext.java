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

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Ambient tenant identity for the current thread.
 *
 * <p><b>Transaction guard:</b> the tenant identity is immutably bound to
 * the transaction scope. Binding happens eagerly — either when
 * {@link #set(String)} is called within an active transaction, or when
 * {@link TenantAwareTransactionManager} starts a new transaction with
 * an ambient tenant already set. {@link TenantRoutingDataSource} verifies
 * the binding on each {@code getConnection()} call and acts as a safety
 * net if neither eager path fired.
 *
 * <p>Once bound, neither {@link #set} nor {@link #clear} may change the
 * identity until the transaction completes. This prevents silent
 * cross-tenant routing when Hibernate reuses an already-acquired connection
 * within the same persistence context.
 */
public final class TenantContext {

    private record Binding(String id, boolean verified) {}

    private static final ThreadLocal<Binding> CURRENT = new ThreadLocal<>();

    private TenantContext() {}

    public static void set(String tenantId) {
        bind(tenantId, false);
    }

    static void setVerified(String tenantId) {
        bind(tenantId, true);
    }

    static boolean isVerified(String id) {
        Binding binding = CURRENT.get();
        return binding != null && binding.verified() && binding.id().equals(id);
    }

    private static void bind(String tenantId, boolean verified) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("Tenant ID must not be null or blank");
        }
        rejectIfBoundToOtherTenant(tenantId);
        CURRENT.set(new Binding(tenantId, verified));
        bindToTransactionIfActive(tenantId);
    }

    public static String require() {
        String id = get();
        if (id == null) {
            throw new IllegalStateException("No tenant context — tenant must be resolved before access");
        }
        return id;
    }

    public static String get() {
        Binding binding = CURRENT.get();
        return binding == null ? null : binding.id();
    }

    public static void clear() {
        rejectIfBoundToAnyTenant();
        CURRENT.remove();
    }

    /**
     * Throws if the current thread holds a transaction-scoped tenant
     * binding that differs from the requested tenant ID.
     */
    private static void rejectIfBoundToOtherTenant(String newTenantId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            return;
        }
        String bound = (String) TransactionSynchronizationManager
                .getResource(TenantRoutingDataSource.TX_TENANT_KEY);
        if (bound != null && !bound.equals(newTenantId)) {
            throw new IllegalStateException(
                    "Cannot switch tenant context from '" + bound + "' to '"
                            + newTenantId + "' within an active transaction. "
                            + "Complete the transaction first.");
        }
    }

    /**
     * Throws if the current thread holds any transaction-scoped tenant binding.
     * Clearing context mid-transaction would leave Hibernate's cached connection
     * pointing at the wrong DataSource.
     */
    private static void rejectIfBoundToAnyTenant() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            return;
        }
        String bound = (String) TransactionSynchronizationManager
                .getResource(TenantRoutingDataSource.TX_TENANT_KEY);
        if (bound != null) {
            throw new IllegalStateException(
                    "Cannot clear tenant context (bound='" + bound
                            + "') within an active transaction. "
                            + "Complete the transaction first.");
        }
    }

    /**
     * Eagerly binds the tenant identity to the current transaction scope.
     * Called from {@link #set(String)} (when invoked during an active
     * transaction) and from {@link TenantAwareTransactionManager} (when a
     * new transaction starts with an ambient tenant already set).
     *
     * <p>No-op if the transaction is not active, synchronization has not been
     * initialized, or the key is already bound. Skipping in these cases is
     * safe — {@link TenantRoutingDataSource#enforceTransactionGuard} acts
     * as a safety-net binding on the first {@code getConnection()} call.
     */
    static void bindToTransactionIfActive(String tenantId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) return;
        if (!TransactionSynchronizationManager.isSynchronizationActive()) return;
        if (TransactionSynchronizationManager.hasResource(TenantRoutingDataSource.TX_TENANT_KEY)) return;

        TransactionSynchronizationManager.bindResource(TenantRoutingDataSource.TX_TENANT_KEY, tenantId);
        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {
                        TransactionSynchronizationManager.unbindResourceIfPossible(
                                TenantRoutingDataSource.TX_TENANT_KEY);
                    }
                });
    }
}
