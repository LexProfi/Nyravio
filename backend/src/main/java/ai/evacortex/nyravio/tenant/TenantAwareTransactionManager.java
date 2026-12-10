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

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.ResourceTransactionManager;

/**
 * Decorates the tenant {@link PlatformTransactionManager} to bind
 * the ambient {@link TenantContext} identity to the transaction scope
 * immediately when the transaction starts.
 *
 * <p>Without this, the tenant identity is only bound on the first
 * {@code getConnection()} call (via
 * {@link TenantRoutingDataSource#enforceTransactionGuard}), leaving a
 * window between transaction start and first connection acquisition where
 * the context could be changed without detection. This decorator closes
 * that window by binding eagerly.
 *
 * <p>For {@code PROPAGATION_REQUIRED} joining an existing transaction,
 * the outer binding is already in place. For
 * {@code PROPAGATION_REQUIRES_NEW}, Spring suspends the outer
 * transaction's resources and starts fresh — this decorator binds the
 * current tenant to the new transaction independently.
 *
 * <p>Only wraps the <em>tenant</em> transaction manager. The control-plane
 * transaction manager operates without ambient tenant context and does
 * not need this decoration.
 */
public class TenantAwareTransactionManager
        implements PlatformTransactionManager, ResourceTransactionManager {

    private final PlatformTransactionManager delegate;

    public TenantAwareTransactionManager(PlatformTransactionManager delegate) {
        this.delegate = delegate;
    }

    @Override
    public TransactionStatus getTransaction(TransactionDefinition definition)
            throws TransactionException {
        TransactionStatus status = delegate.getTransaction(definition);
        if (status.isNewTransaction()) {
            String tenantId = TenantContext.get();
            if (tenantId != null) {
                TenantContext.bindToTransactionIfActive(tenantId);
            }
        }
        return status;
    }

    @Override
    public void commit(TransactionStatus status) throws TransactionException {
        delegate.commit(status);
    }

    @Override
    public void rollback(TransactionStatus status) throws TransactionException {
        delegate.rollback(status);
    }

    @Override
    public Object getResourceFactory() {
        if (delegate instanceof ResourceTransactionManager rtm) {
            return rtm.getResourceFactory();
        }
        return delegate;
    }
}
