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
 * can be installed on another thread and restored after the task completes.
 *
 * <p>Designed for use with {@link org.springframework.core.task.TaskDecorator}
 * to propagate context across async boundaries uniformly. The snapshot is
 * captured on the calling thread. On the target thread the previous context
 * is saved before install and restored in {@code finally}, supporting nested
 * execution safely.
 *
 * <p><b>Thread safety:</b> instances are immutable and safe to share. The
 * captured {@link SecurityContext} is a defensive copy — mutations on the
 * originating thread do not affect the snapshot. The {@link #wrap(Runnable)}
 * and {@link #wrap(Callable)} methods produce single-use wrappers — do not
 * submit the same wrapper to multiple threads.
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
                copySecurityContext(SecurityContextHolder.getContext()));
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
                copySecurityContext(SecurityContextHolder.getContext()));
    }

    /**
     * Wraps a {@link Runnable} so that this snapshot's context is installed
     * before execution and the previous context is restored afterward —
     * regardless of success or failure. Safe for nested invocation.
     */
    public Runnable wrap(Runnable task) {
        return () -> {
            String prevTenant = TenantContext.get();
            Map<String, String> prevMdc = MDC.getCopyOfContextMap();
            SecurityContext prevSecurity = SecurityContextHolder.getContext();
            try {
                install();
                task.run();
            } finally {
                restore(prevTenant, prevMdc, prevSecurity);
            }
        };
    }

    /**
     * Wraps a {@link Callable} so that this snapshot's context is installed
     * before execution and the previous context is restored afterward.
     */
    public <T> Callable<T> wrap(Callable<T> task) {
        return () -> {
            String prevTenant = TenantContext.get();
            Map<String, String> prevMdc = MDC.getCopyOfContextMap();
            SecurityContext prevSecurity = SecurityContextHolder.getContext();
            try {
                install();
                return task.call();
            } finally {
                restore(prevTenant, prevMdc, prevSecurity);
            }
        };
    }

    private void install() {
        if (tenantId != null) {
            TenantContext.set(tenantId);
        } else if (TenantContext.get() != null) {
            // Snapshot captured without tenant — enforce that state on target.
            TenantContext.clear();
        }
        if (mdcContext != null) {
            MDC.setContextMap(mdcContext);
        } else {
            MDC.clear();
        }
        // Fresh copy per execution so concurrent wrap() invocations on
        // the same snapshot do not share a mutable SecurityContext instance.
        SecurityContextHolder.setContext(securityContext != null
                ? copySecurityContext(securityContext)
                : SecurityContextHolder.createEmptyContext());
    }

    private void restore(String prevTenant,
                         Map<String, String> prevMdc,
                         SecurityContext prevSecurity) {
        // Restore tenant: set the previous value, or clear if there was none.
        // TenantContext.clear() rejects clearing when a transaction-scoped
        // binding exists; if the task we just ran left such a binding this
        // is a programming error — the exception is intentional.
        if (prevTenant != null) {
            TenantContext.set(prevTenant);
        } else if (TenantContext.get() != null) {
            // No previous tenant — clear whatever install() or the task set.
            TenantContext.clear();
        }

        // Restore MDC
        if (prevMdc != null) {
            MDC.setContextMap(prevMdc);
        } else {
            MDC.clear();
        }

        // Restore security context
        if (prevSecurity != null) {
            SecurityContextHolder.setContext(prevSecurity);
        } else {
            SecurityContextHolder.clearContext();
        }
    }

    /**
     * Creates an independent copy of the SecurityContext so the mutable
     * holder is not shared between threads.
     */
    private static SecurityContext copySecurityContext(SecurityContext original) {
        if (original == null) {
            return null;
        }
        SecurityContext copy = SecurityContextHolder.createEmptyContext();
        copy.setAuthentication(original.getAuthentication());
        return copy;
    }

    /** Returns the captured tenant identifier, or null if none was set. */
    public String tenantId() { return tenantId; }

    // Visible for testing
    Map<String, String> mdcContext() { return mdcContext; }
}
