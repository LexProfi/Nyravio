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

import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Ambient tenant identity for the current thread.
 *
 * <p><b>Transaction guard:</b> once a tenant DataSource has been resolved
 * within an active transaction (indicated by a bound resource on
 * {@link TenantRoutingDataSource#TX_TENANT_KEY}), neither {@link #set}
 * nor {@link #clear} may change the identity. This prevents silent
 * cross-tenant routing when Hibernate reuses an already-acquired connection
 * within the same persistence context.
 */
public final class TenantContext {

    private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();

    private TenantContext() {}

    public static void set(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("Tenant ID must not be null or blank");
        }
        rejectIfBoundToOtherTenant(tenantId);
        CURRENT.set(tenantId);
    }

    public static String require() {
        String id = CURRENT.get();
        if (id == null) {
            throw new IllegalStateException("No tenant context — tenant must be resolved before access");
        }
        return id;
    }

    public static String get() {
        return CURRENT.get();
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
}
