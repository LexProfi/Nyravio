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

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.node.ArrayNode;

/**
 * Native assistant parts live only inside one tool-loop subscription. Identity
 * prevents reconstructed history or re-written tool arguments from claiming a turn.
 * Nothing is attached to chat messages, events or request metadata.
 */
final class ProviderContinuation {
    // Aggregate wire budget across turns, including opaque signatures.
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private final ProviderRoute owner;
    private final java.util.Set<MessageEntry> errors = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
    private final String model;
    private final Map<MessageEntry, ArrayNode> turns = new IdentityHashMap<>();
    private ArrayNode pending;
    private int remaining = MAX_BYTES;
    private boolean closed;

    ProviderContinuation(ProviderRoute owner, String model) {
        this.owner = owner;
        this.model = model;
    }

    synchronized void check(ProviderRoute actual, String requested, ProviderType protocol) {
        if (closed || actual.connection() != owner.connection() || owner.connection().providerType() != protocol
                || !java.util.Objects.equals(owner.tenantId(), actual.tenantId())
                || !java.util.Objects.equals(owner.correlationId(), actual.correlationId())
                || !model.equals(requested)) {
            throw new IllegalStateException("Invalid provider continuation scope");
        }
    }

    synchronized void charge(String data) {
        if (closed || (remaining -= data.getBytes(java.nio.charset.StandardCharsets.UTF_8).length) < 0) {
            throw new IllegalStateException("Provider continuation unavailable");
        }
    }

    synchronized void stage(ArrayNode parts) {
        if (!closed && !parts.isEmpty()) pending = parts;
    }

    synchronized void bind(List<MessageEntry> messages, List<ToolCallResult> results) {
        if (pending == null) return;
        int first = messages.size() - results.size();
        for (int i = 0; i < results.size(); i++) {
            if (results.get(i) instanceof ToolCallResult.Failure || results.get(i) instanceof ToolCallResult.Denied) {
                errors.add(messages.get(first + i));
            }
        }
        MessageEntry assistant = messages.get(first - 1);
        if (assistant.role() != LlmRole.ASSISTANT || assistant.toolCalls() == null) {
            throw new IllegalStateException("Missing assistant turn");
        }
        turns.put(assistant, pending);
        pending = null;
    }

    synchronized boolean failed(MessageEntry entry) {
        return errors.contains(entry);
    }

    synchronized int extraTokens(java.util.function.ToIntFunction<CharSequence> estimate) {
        int extra = 0;
        for (var turn : turns.entrySet()) {
            extra += Math.max(0, estimate.applyAsInt(turn.getValue().toString())
                    - estimate.applyAsInt(turn.getKey().toolCalls()));
        }
        return extra;
    }

    synchronized ArrayNode parts(MessageEntry entry) {
        return turns.get(entry);
    }

    synchronized void close() {
        closed = true;
        pending = null;
        turns.clear();
        errors.clear();
    }
}
