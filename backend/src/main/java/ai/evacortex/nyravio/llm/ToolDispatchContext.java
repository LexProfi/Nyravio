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

import java.time.Instant;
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
        ExecutionControl executionControl,
        String executionId,
        String preparedUserMessageId,
        java.util.List<String> dispatchedMemoryFactIds,
        Instant reservedAt,
        String reservationId,
        Instant identityExpiresAt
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

    public ToolDispatchContext(String tenantId, String userId, String projectId,
                               String correlationId, String conversationId,
                               Map<String, AtomicInteger> counters,
                               java.util.Set<String> allowedToolNames,
                               ExecutionControl executionControl) {
        this(tenantId, userId, projectId, correlationId, conversationId,
                counters, allowedToolNames, executionControl, null);
    }

    public ToolDispatchContext(String tenantId, String userId, String projectId,
                               String correlationId, String conversationId,
                               Map<String, AtomicInteger> counters,
                               java.util.Set<String> allowedToolNames,
                               ExecutionControl executionControl,
                               String executionId) {
        this(tenantId, userId, projectId, correlationId, conversationId,
                counters, allowedToolNames, executionControl, executionId,
                null, null, null, null, null);
    }

    public ToolDispatchContext(String tenantId, String userId, String projectId,
                               String correlationId, String conversationId,
                               Map<String, AtomicInteger> counters,
                               java.util.Set<String> allowedToolNames,
                               ExecutionControl executionControl,
                               String executionId,
                               String preparedUserMessageId) {
        this(tenantId, userId, projectId, correlationId, conversationId,
                counters, allowedToolNames, executionControl, executionId,
                preparedUserMessageId, null, null, null, null);
    }

    public ToolDispatchContext(String tenantId, String userId, String projectId,
                               String correlationId, String conversationId,
                               Map<String, AtomicInteger> counters,
                               java.util.Set<String> allowedToolNames,
                               ExecutionControl executionControl,
                               String executionId,
                               String preparedUserMessageId,
                               java.util.List<String> dispatchedMemoryFactIds) {
        this(tenantId, userId, projectId, correlationId, conversationId,
                counters, allowedToolNames, executionControl, executionId,
                preparedUserMessageId, dispatchedMemoryFactIds, null, null, null);
    }

    /**
     * 12-param backward-compatible constructor: delegates to canonical with
     * null reservationId and identityExpiresAt.
     */
    public ToolDispatchContext(String tenantId, String userId, String projectId,
                               String correlationId, String conversationId,
                               Map<String, AtomicInteger> counters,
                               java.util.Set<String> allowedToolNames,
                               ExecutionControl executionControl,
                               String executionId,
                               String preparedUserMessageId,
                               java.util.List<String> dispatchedMemoryFactIds,
                               Instant reservedAt) {
        this(tenantId, userId, projectId, correlationId, conversationId,
                counters, allowedToolNames, executionControl, executionId,
                preparedUserMessageId, dispatchedMemoryFactIds, reservedAt,
                null, null);
    }

    public ToolDispatchContext {
        if (executionId == null || executionId.isBlank()) {
            executionId = correlationId != null && !correlationId.isBlank()
                    ? correlationId : java.util.UUID.randomUUID().toString();
        }
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException(
                    "Tenant identity is required for tool dispatch");
        }
        if (dispatchedMemoryFactIds == null) {
            dispatchedMemoryFactIds = java.util.List.of();
        }
    }

    public ToolDispatchContext withToolInvocationCounters(
            Map<String, AtomicInteger> counters) {
        return new ToolDispatchContext(
                tenantId, userId, projectId, correlationId,
                conversationId, counters, allowedToolNames, executionControl,
                executionId, preparedUserMessageId, dispatchedMemoryFactIds,
                reservedAt, reservationId, identityExpiresAt);
    }

    public ToolDispatchContext withExecutionControl(ExecutionControl control) {
        return new ToolDispatchContext(tenantId, userId, projectId,
                correlationId, conversationId, toolInvocationCounters,
                allowedToolNames, control, executionId, preparedUserMessageId,
                dispatchedMemoryFactIds, reservedAt, reservationId,
                identityExpiresAt);
    }

    public ToolDispatchContext withExecutionId(String id) {
        return new ToolDispatchContext(tenantId, userId, projectId,
                correlationId, conversationId, toolInvocationCounters,
                allowedToolNames, executionControl, id, preparedUserMessageId,
                dispatchedMemoryFactIds, reservedAt, reservationId,
                identityExpiresAt);
    }

    public ToolDispatchContext withPreparedUserMessageId(String id) {
        return new ToolDispatchContext(tenantId, userId, projectId,
                correlationId, conversationId, toolInvocationCounters,
                allowedToolNames, executionControl, executionId, id,
                dispatchedMemoryFactIds, reservedAt, reservationId,
                identityExpiresAt);
    }

    public ToolDispatchContext withReservedAt(Instant instant) {
        return new ToolDispatchContext(tenantId, userId, projectId,
                correlationId, conversationId, toolInvocationCounters,
                allowedToolNames, executionControl, executionId,
                preparedUserMessageId, dispatchedMemoryFactIds, instant,
                reservationId, identityExpiresAt);
    }

    public ToolDispatchContext withReservationIdentity(
            Instant reservedAt, String reservationId, Instant identityExpiresAt) {
        return new ToolDispatchContext(tenantId, userId, projectId,
                correlationId, conversationId, toolInvocationCounters,
                allowedToolNames, executionControl, executionId,
                preparedUserMessageId, dispatchedMemoryFactIds, reservedAt,
                reservationId, identityExpiresAt);
    }
}
