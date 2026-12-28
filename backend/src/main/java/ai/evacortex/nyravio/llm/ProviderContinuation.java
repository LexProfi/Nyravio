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
    private byte[] prefix;
    private int prefixLength;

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

    synchronized int round() { return turns.size(); }

    synchronized boolean hasThinking() {
        for (var turn : turns.values()) {
            for (var block : turn) {
                if ("thinking".equals(block.path("type").asString(""))
                        || "redacted_thinking".equals(block.path("type").asString(""))) return true;
            }
        }
        return false;
    }

    /**
     * Compare only the previously submitted prefix. A policy change, removal of sensitive
     * evidence or a refreshed result takes precedence over replaying now-invalid reasoning.
     * Arrays are the same subscription-local nodes used by the outbound assistant messages.
     */
    synchronized void reconcilePrefix(tools.jackson.databind.node.ObjectNode request) {
        var messages = request.path("messages");
        if (prefix != null && (messages.size() < prefixLength
                || !java.util.Arrays.equals(prefix, fingerprint(request, prefixLength)))) {
            for (var turn : turns.values()) {
                for (int i = turn.size() - 1; i >= 0; i--) {
                    String type = turn.get(i).path("type").asString("");
                    if ("thinking".equals(type) || "redacted_thinking".equals(type)) turn.remove(i);
                }
            }
        }
        prefixLength = messages.size();
        prefix = fingerprint(request, prefixLength);
    }

    private static byte[] fingerprint(tools.jackson.databind.node.ObjectNode request, int count) {
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            for (String field : List.of("system", "tools")) {
                digest.update(request.path(field).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                digest.update((byte) 0);
            }
            var messages = request.path("messages");
            for (int i = 0; i < count; i++) {
                digest.update(messages.get(i).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            return digest.digest();
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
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
        prefix = null;
        turns.clear();
        errors.clear();
    }
}
