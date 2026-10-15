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
import java.util.List;

public final class ToolCallAccumulator {

    private final int maxCalls;
    private final List<MutableSlot> slots;
    private FinishReason finishReason;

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
            case StreamEvent.ToolCallDelta delta ->
                    accumulate(delta);
            case StreamEvent.FinishEvent finish ->
                    this.finishReason = finish.reason();
            default -> {}
        }
    }

    public List<AccumulatedToolCall> getAccumulatedCalls() {
        return slots.stream()
                .filter(s -> s != null && s.name != null)
                .map(s -> new AccumulatedToolCall(
                        s.index, s.toolCallId, s.name,
                        s.arguments.toString()))
                .toList();
    }

    public FinishReason finishReason() {
        return finishReason;
    }

    public boolean hasToolCalls() {
        return finishReason == FinishReason.TOOL_CALL
                && !getAccumulatedCalls().isEmpty();
    }

    private void accumulate(StreamEvent.ToolCallDelta delta) {
        int idx = Math.min(delta.index(), maxCalls - 1);

        while (slots.size() <= idx) {
            slots.add(null);
        }

        MutableSlot slot = slots.get(idx);
        if (slot == null) {
            slot = new MutableSlot(idx);
            slots.set(idx, slot);
        }

        if (delta.toolCallId() != null) {
            slot.toolCallId = delta.toolCallId();
        }
        if (delta.name() != null) {
            slot.name = delta.name();
        }
        if (delta.argumentFragment() != null) {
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
