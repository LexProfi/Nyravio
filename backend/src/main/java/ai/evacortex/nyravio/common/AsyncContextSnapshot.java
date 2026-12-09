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
package ai.evacortex.nyravio.common;

import ai.evacortex.nyravio.tenant.TenantContext;
import java.util.Map;
import java.util.concurrent.Callable;
import org.slf4j.MDC;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Immutable snapshot of ambient thread context (tenant, MDC, security) that
 * can be installed on another thread and cleaned up after the task completes.
 *
 * <p>Designed for use with {@link org.springframework.core.task.TaskDecorator}
 * to propagate context across async boundaries uniformly. The snapshot is
 * captured on the calling thread and restored/cleared on the target thread.
 *
 * <p><b>Thread safety:</b> instances are immutable and safe to share. The
 * {@link #wrap(Runnable)} and {@link #wrap(Callable)} methods produce
 * single-use wrappers — do not submit the same wrapper to multiple threads.
 */
public final class AsyncContextSnapshot {

    private final String tenantId;
    private final Map<String, String> mdcContext;
    private final SecurityContext securityContext;

    private AsyncContextSnapshot(String tenantId,
                                  Map<String, String> mdcContext,
                                  SecurityContext securityContext) {
        this.tenantId = tenantId;
        this.mdcContext = mdcContext;
        this.securityContext = securityContext;
    }

    /**
     * Captures the current thread's context. Tenant may be absent.
     */
    public static AsyncContextSnapshot capture() {
        return new AsyncContextSnapshot(
                TenantContext.get(),
                MDC.getCopyOfContextMap(),
                SecurityContextHolder.getContext());
    }

    /**
     * Captures the current thread's context, requiring an active tenant.
     *
     * @throws IllegalStateException if {@link TenantContext#get()} is null
     */
    public static AsyncContextSnapshot captureRequiringTenant() {
        String tenant = TenantContext.get();
        if (tenant == null) {
            throw new IllegalStateException(
                    "Tenant context required for async dispatch but none is set. "
                            + "Tenant-scoped operations must be submitted from a "
                            + "thread with an active tenant context.");
        }
        return new AsyncContextSnapshot(
                tenant,
                MDC.getCopyOfContextMap(),
                SecurityContextHolder.getContext());
    }

    /**
     * Wraps a {@link Runnable} so that this snapshot's context is installed
     * before execution and cleaned up afterward — regardless of success or
     * failure.
     */
    public Runnable wrap(Runnable task) {
        return () -> {
            install();
            try {
                task.run();
            } finally {
                cleanup();
            }
        };
    }

    /**
     * Wraps a {@link Callable} so that this snapshot's context is installed
     * before execution and cleaned up afterward.
     */
    public <T> Callable<T> wrap(Callable<T> task) {
        return () -> {
            install();
            try {
                return task.call();
            } finally {
                cleanup();
            }
        };
    }

    private void install() {
        if (tenantId != null) {
            TenantContext.set(tenantId);
        }
        if (mdcContext != null) {
            MDC.setContextMap(mdcContext);
        } else {
            MDC.clear();
        }
        if (securityContext != null) {
            SecurityContextHolder.setContext(securityContext);
        }
    }

    private void cleanup() {
        // TenantContext.clear() is safe on a virtual thread with no active
        // transaction — the guard in TenantContext only rejects clearing
        // when a transaction-scoped binding exists.
        if (tenantId != null) {
            TenantContext.clear();
        }
        MDC.clear();
        SecurityContextHolder.clearContext();
    }

    // Visible for testing
    String tenantId() { return tenantId; }
    Map<String, String> mdcContext() { return mdcContext; }
}
