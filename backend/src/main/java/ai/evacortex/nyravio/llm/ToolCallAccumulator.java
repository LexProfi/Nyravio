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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public final class ToolCallAccumulator {

    private final int maxCalls;
    private final List<MutableSlot> slots;
    private FinishReason finishReason;
    private boolean invalidToolCallSeen;
    private Set<String> validatedToolNames;
    private java.util.Map<String, String> validatedAux;
    private java.util.List<MessageEntry> validatedMessages;
    private ChatCompletionRequest validatedRequest;
    private static final int MAX_TOOL_ARGUMENT_CHARS = 262_144;
    private static final ObjectMapper JSON = new ObjectMapper();

    public ToolCallAccumulator(int maxCalls) {
        if (maxCalls <= 0) {
            throw new IllegalArgumentException(
                    "maxCalls must be positive");
        }
        this.maxCalls = maxCalls;
        this.slots = new ArrayList<>();
    }

    public void observe(StreamEvent event) {
        switch (event) {
            case StreamEvent.ToolCallDelta delta -> {
                if (finishReason != null) {
                    invalidToolCallSeen = true;
                } else {
                    accumulate(delta);
                }
            }
            case StreamEvent.FinishEvent finish -> {
                if (finishReason != null || finish.reason() == null) {
                    invalidToolCallSeen = true;
                } else {
                    finishReason = finish.reason();
                }
            }
            case StreamEvent.ValidatedToolsEvent vte -> {
                validatedToolNames = vte.toolNames();
            }
            case StreamEvent.ValidatedAuxEvent vae -> {
                validatedAux = vae.auxiliaryFields();
                validatedMessages = vae.messages();
                validatedRequest = vae.request();
            }
            default -> {}
        }
    }

    public List<AccumulatedToolCall> getAccumulatedCalls() {
        // Do not execute a valid-looking prefix if any other streamed
        // tool slot is malformed: providers expect a complete atomic batch.
        if (hasMalformedSlots()) {
            return List.of();
        }
        return slots.stream()
                .filter(s -> s != null)
                .map(s -> new AccumulatedToolCall(
                        s.index, s.toolCallId, s.name,
                        s.arguments.isEmpty() ? "{}" : s.arguments.toString()))
                .toList();
    }

    /** Invalid provider frames must not be treated as a successful tool turn. */
    public boolean hasMalformedToolCalls() {
        boolean hasAnySlot = slots.stream().anyMatch(s -> s != null);
        // A provider may report STOP/LENGTH after emitting tool-call deltas.
        // That is not a completed text response: fail closed, otherwise its
        // tool requests silently disappear and the chat can claim success.
        if (hasAnySlot && finishReason != FinishReason.TOOL_CALL) {
            return true;
        }
        return (finishReason == FinishReason.TOOL_CALL && !hasAnySlot)
                || (hasAnySlot && hasMalformedSlots())
                || invalidToolCallSeen;
    }

    private boolean hasMalformedSlots() {
        if (invalidToolCallSeen) return true;
        Set<String> ids = new HashSet<>();
        for (MutableSlot slot : slots) {
            if (slot == null) continue;
            if (slot.toolCallId == null || slot.toolCallId.isBlank()
                    || slot.toolCallId.length() > 255
                    || slot.name == null || slot.name.isBlank()
                    || slot.name.length() > 256
                    || !ids.add(slot.toolCallId)) {
                return true;
            }
            // Validate the complete argument payload before any built-in,
            // external or side-effect tool receives it. An object is required
            // by the function-call contract; a malformed or truncated JSON
            // fragment must fail the entire provider-level batch.
            try {
                JsonNode arguments = JSON.readTree(slot.arguments.isEmpty()
                        ? "{}" : slot.arguments.toString());
                if (arguments == null || !arguments.isObject()) {
                    return true;
                }
            } catch (Exception malformed) {
                return true;
            }
        }
        return false;
    }

    public FinishReason finishReason() {
        return finishReason;
    }

    public boolean hasToolCalls() {
        return finishReason == FinishReason.TOOL_CALL
                && !hasMalformedToolCalls()
                && !getAccumulatedCalls().isEmpty();
    }

    public Set<String> validatedToolNames() {
        return validatedToolNames;
    }

    public java.util.Map<String, String> validatedAux() {
        return validatedAux;
    }

    public java.util.List<MessageEntry> validatedMessages() {
        return validatedMessages;
    }

    public ChatCompletionRequest validatedRequest() {
        return validatedRequest;
    }

    private void accumulate(StreamEvent.ToolCallDelta delta) {
        int idx = delta.index();
        if (idx < 0 || idx >= maxCalls) {
            // Clamping indices silently merges distinct calls and can
            // dispatch the wrong arguments to a side-effect tool.
            invalidToolCallSeen = true;
            return;
        }

        while (slots.size() <= idx) {
            slots.add(null);
        }

        MutableSlot slot = slots.get(idx);
        if (slot == null) {
            slot = new MutableSlot(idx);
            slots.set(idx, slot);
        }

        if (delta.toolCallId() != null) {
            // The provider may supply a tool ID late, but it cannot replace
            // an already established identity with a different one.
            if (slot.toolCallId != null
                    && !slot.toolCallId.equals(delta.toolCallId())) {
                invalidToolCallSeen = true;
                return;
            }
            slot.toolCallId = delta.toolCallId();
        }
        if (delta.name() != null) {
            if (slot.name != null && !slot.name.equals(delta.name())) {
                // The same index must never switch to a different tool once
                // arguments have been streamed; this can invoke a wrong
                // side-effect handler with the previous tool's arguments.
                invalidToolCallSeen = true;
                return;
            }
            slot.name = delta.name();
        }
        if (delta.argumentFragment() != null) {
            if ((long) slot.arguments.length() + delta.argumentFragment().length()
                    > MAX_TOOL_ARGUMENT_CHARS) {
                invalidToolCallSeen = true;
                return;
            }
            slot.arguments.append(delta.argumentFragment());
        }
    }

    private static final class MutableSlot {
        final int index;
        String toolCallId;
        String name;
        final StringBuilder arguments = new StringBuilder();

        MutableSlot(int index) {
            this.index = index;
        }
    }
}
