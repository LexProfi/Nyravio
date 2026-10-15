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

/**
 * Stateful per-stream accumulator that collects
 * {@link StreamEvent.ToolCallDelta} fragments into complete
 * {@link AccumulatedToolCall} entries.
 *
 * <p>Not thread-safe — designed for use as a {@code doOnNext}
 * side-effect within a single Flux subscription (Reactive Streams
 * serial guarantee).
 *
 * <p>Index capping (spec §3.4): indices above {@code maxCalls - 1}
 * are clamped to prevent memory exhaustion from malicious indices.
 */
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

    /**
     * Observe a stream event. Called as a {@code doOnNext}
     * side-effect. Only {@link StreamEvent.ToolCallDelta} and
     * {@link StreamEvent.FinishEvent} are processed; all other
     * event types are silently ignored.
     */
    public void observe(StreamEvent event) {
        switch (event) {
            case StreamEvent.ToolCallDelta delta ->
                    accumulate(delta);
            case StreamEvent.FinishEvent finish ->
                    this.finishReason = finish.reason();
            default -> { /* ignore */ }
        }
    }

    /**
     * Returns accumulated tool calls that have a non-null name
     * (complete calls only). Incomplete calls (name still null
     * after accumulation) are filtered out.
     */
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

    /**
     * Returns {@code true} if the stream finished with
     * {@link FinishReason#TOOL_CALL} and at least one complete
     * tool call was accumulated.
     */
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
