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
package ai.evacortex.nyravio.llm;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

public record ToolDispatchContext(
        String tenantId,
        String userId,
        String projectId,
        String correlationId,
        String conversationId,
        Map<String, AtomicInteger> toolInvocationCounters,
        java.util.Set<String> allowedToolNames,
        ExecutionControl executionControl
) {

    public ToolDispatchContext(String tenantId, String userId, String projectId,
                               String correlationId, String conversationId) {
        this(tenantId, userId, projectId, correlationId, conversationId, null, null);
    }

    public ToolDispatchContext(String tenantId, String userId, String projectId,
                               String correlationId, String conversationId,
                               Map<String, AtomicInteger> counters) {
        this(tenantId, userId, projectId, correlationId, conversationId, counters, null);
    }

    public ToolDispatchContext(String tenantId, String userId, String projectId,
                               String correlationId, String conversationId,
                               Map<String, AtomicInteger> counters,
                               java.util.Set<String> allowedToolNames) {
        this(tenantId, userId, projectId, correlationId, conversationId,
                counters, allowedToolNames, null);
    }

    public ToolDispatchContext {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException(
                    "Tenant identity is required for tool dispatch");
        }
    }

    public ToolDispatchContext withToolInvocationCounters(
            Map<String, AtomicInteger> counters) {
        return new ToolDispatchContext(
                tenantId, userId, projectId, correlationId,
                conversationId, counters, allowedToolNames, executionControl);
    }

    public ToolDispatchContext withExecutionControl(ExecutionControl control) {
        return new ToolDispatchContext(tenantId, userId, projectId,
                correlationId, conversationId, toolInvocationCounters,
                allowedToolNames, control);
    }
}
