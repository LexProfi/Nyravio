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
package ai.evacortex.nyravio.config;

import ai.evacortex.nyravio.common.AsyncContextSnapshot;
import org.springframework.core.task.TaskDecorator;

/**
 * Decorates tasks submitted to Spring-managed executors with context
 * propagation. Captures tenant, MDC and security context at submission
 * time and installs/cleans up on the executing thread.
 *
 * <p>When {@code requireTenant} is true, submission without an active
 * {@link ai.evacortex.nyravio.tenant.TenantContext} fails immediately
 * — this enforces fail-closed semantics for tenant-scoped executors.
 */
public class ContextPropagatingTaskDecorator implements TaskDecorator {

    private final boolean requireTenant;

    public ContextPropagatingTaskDecorator(boolean requireTenant) {
        this.requireTenant = requireTenant;
    }

    @Override
    public Runnable decorate(Runnable runnable) {
        AsyncContextSnapshot snapshot = requireTenant
                ? AsyncContextSnapshot.captureRequiringTenant()
                : AsyncContextSnapshot.capture();
        return snapshot.wrap(runnable);
    }
}
