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
        ExecutionControl executionControl,
        String executionId,
        String preparedUserMessageId,
        Integer preparedUserMessageRevision,
        String resolvedModelId,
        DispatchedFacts dispatchedFacts
) {

    /** Per-execution, text-free proof from the most recent accepted provider request. */
    public static final class DispatchedFacts {
        private final ResponseProvenance provenance;

        public DispatchedFacts() { this(new ResponseProvenance()); }

        DispatchedFacts(ResponseProvenance provenance) { this.provenance = provenance; }

        public ResponseProvenance provenance() { return provenance; }

        private volatile MessageEntry.CanvasRange selection;

        public MessageEntry.CanvasRange selection() { return selection; }

        private volatile Map<String, Integer> versions = Map.of();

        public static final String IDS = "nyravio.memory_fact_ids";
        public static final String BLOCK = "nyravio.memory_facts";

        void record(ChatCompletionRequest request) {
            selection = request.messages().stream()
                    .filter(m -> m.origin() == MessageEntry.InstructionOrigin.CANVAS)
                    .flatMap(m -> m.canvas().stream()).findFirst().orElse(null);
            var aux = request.auxiliaryFields();
            versions = aux != null && aux.containsKey(IDS)
                    && request.messages().stream().anyMatch(m -> BLOCK.equals(m.name()))
                    ? Map.copyOf(parseFactIds(aux.get(IDS))) : Map.of();
        }

        public static Map<String, Integer> parseFactIds(String raw) {
            Map<String, Integer> result = new java.util.HashMap<>();
            if (raw == null || raw.isBlank()) {
                return result;
            }
            for (String entry : raw.split(",")) {
                String[] parts = entry.split(":", 2);
                if (parts.length == 2) {
                    try {
                        result.put(parts[0], Integer.parseInt(parts[1]));
                    } catch (NumberFormatException e) {
                        result.put(parts[0], -1);
                    }
                }
            }
            return result;
        }

        public Map<String, Integer> versions() {
            return versions;
        }
    }

    public ToolDispatchContext(String tenantId, String userId, String projectId, String correlationId,
                               String conversationId, Map<String, AtomicInteger> counters,
                               java.util.Set<String> allowedToolNames, ExecutionControl executionControl,
                               String executionId, String messageId, Integer revision, String model) {
        this(tenantId, userId, projectId, correlationId, conversationId, counters, allowedToolNames,
                executionControl, executionId, messageId, revision, model, null);
    }

    public ToolDispatchContext(String tenantId, String userId, String projectId, String correlationId,
                               String conversationId, Map<String, AtomicInteger> counters,
                               java.util.Set<String> allowedToolNames, ExecutionControl executionControl,
                               String executionId, String preparedUserMessageId, Integer preparedUserMessageRevision) {
        this(tenantId, userId, projectId, correlationId, conversationId, counters, allowedToolNames,
                executionControl, executionId, preparedUserMessageId, preparedUserMessageRevision, null);
    }

    public ToolDispatchContext(String tenantId, String userId, String projectId,
                               String correlationId, String conversationId) {
        this(tenantId, userId, projectId, correlationId, conversationId,
                null, null, null, null, null, null);
    }

    public ToolDispatchContext(String tenantId, String userId, String projectId,
                               String correlationId, String conversationId,
                               Map<String, AtomicInteger> counters) {
        this(tenantId, userId, projectId, correlationId, conversationId,
                counters, null, null, null, null, null);
    }

    public ToolDispatchContext(String tenantId, String userId, String projectId,
                               String correlationId, String conversationId,
                               Map<String, AtomicInteger> counters,
                               java.util.Set<String> allowedToolNames) {
        this(tenantId, userId, projectId, correlationId, conversationId,
                counters, allowedToolNames, null, null, null, null);
    }

    public ToolDispatchContext(String tenantId, String userId, String projectId,
                               String correlationId, String conversationId,
                               Map<String, AtomicInteger> counters,
                               java.util.Set<String> allowedToolNames,
                               ExecutionControl executionControl) {
        this(tenantId, userId, projectId, correlationId, conversationId,
                counters, allowedToolNames, executionControl, null, null, null);
    }

    public ToolDispatchContext(String tenantId, String userId, String projectId,
                               String correlationId, String conversationId,
                               Map<String, AtomicInteger> counters,
                               java.util.Set<String> allowedToolNames,
                               ExecutionControl executionControl,
                               String executionId) {
        this(tenantId, userId, projectId, correlationId, conversationId,
                counters, allowedToolNames, executionControl, executionId, null, null);
    }

    public ToolDispatchContext {
        if (dispatchedFacts == null) dispatchedFacts = new DispatchedFacts();
        if (executionId == null || executionId.isBlank()) {
            executionId = correlationId != null && !correlationId.isBlank()
                    ? correlationId : java.util.UUID.randomUUID().toString();
        }
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException(
                    "Tenant identity is required for tool dispatch");
        }
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException(
                    "User identity is required for tool dispatch");
        }
    }

    public ToolDispatchContext withToolInvocationCounters(
            Map<String, AtomicInteger> counters) {
        return new ToolDispatchContext(
                tenantId, userId, projectId, correlationId,
                conversationId, counters, allowedToolNames, executionControl,
                executionId, preparedUserMessageId, preparedUserMessageRevision, resolvedModelId, dispatchedFacts);
    }

    public ToolDispatchContext withExecutionControl(ExecutionControl control) {
        return new ToolDispatchContext(tenantId, userId, projectId,
                correlationId, conversationId, toolInvocationCounters,
                allowedToolNames, control, executionId, preparedUserMessageId,
                preparedUserMessageRevision, resolvedModelId, dispatchedFacts);
    }

    public Map<String, Integer> dispatchedVersions() {
        return dispatchedFacts == null ? Map.of() : dispatchedFacts.versions();
    }

    public ai.evacortex.nyravio.memory.MemoryReference memoryReference(String value) {
        if (value == null || !value.startsWith("mem:")) return null;
        var hit = executionControl == null ? null : executionControl.memoryHit(value);
        if (hit == null || !hit.inScope(tenantId, userId, conversationId, projectId)) {
            throw new IllegalArgumentException("Unknown or expired memory reference");
        }
        return hit;
    }

    public ToolDispatchContext withExecutionId(String id) {
        return new ToolDispatchContext(tenantId, userId, projectId,
                correlationId, conversationId, toolInvocationCounters,
                allowedToolNames, executionControl, id, preparedUserMessageId,
                preparedUserMessageRevision, resolvedModelId, dispatchedFacts);
    }

    public ToolDispatchContext withAllowedToolNames(java.util.Set<String> names) {
        return new ToolDispatchContext(tenantId, userId, projectId,
                correlationId, conversationId, toolInvocationCounters,
                names, executionControl, executionId, preparedUserMessageId,
                preparedUserMessageRevision, resolvedModelId, dispatchedFacts);
    }

    public ToolDispatchContext withPreparedUserMessageId(String messageId) {
        return new ToolDispatchContext(tenantId, userId, projectId,
                correlationId, conversationId, toolInvocationCounters,
                allowedToolNames, executionControl, executionId, messageId,
                preparedUserMessageRevision, resolvedModelId, dispatchedFacts);
    }

    public ToolDispatchContext withPreparedUserMessageRevision(Integer revision) {
        return new ToolDispatchContext(tenantId, userId, projectId,
                correlationId, conversationId, toolInvocationCounters,
                allowedToolNames, executionControl, executionId,
                preparedUserMessageId, revision, resolvedModelId, dispatchedFacts);
    }
}
