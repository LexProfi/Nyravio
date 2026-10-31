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

public final class ToolHistoryCollector {

    private final int maxCallsPerIteration;
    private final List<ToolIteration> completedIterations = new ArrayList<>();
    private ToolCallAccumulator currentAccumulator;
    private List<ToolResultEntry> currentResults = new ArrayList<>();

    public ToolHistoryCollector(int maxCallsPerIteration) {
        this.maxCallsPerIteration = maxCallsPerIteration;
        this.currentAccumulator = new ToolCallAccumulator(maxCallsPerIteration);
    }

    public void observe(StreamEvent event) {
        switch (event) {
            case StreamEvent.ToolCallDelta delta ->
                    currentAccumulator.observe(event);
            case StreamEvent.ToolResultEvent result ->
                    currentResults.add(new ToolResultEntry(
                            result.toolCallId(), result.content()));
            case StreamEvent.IterationComplete ic ->
                    flushIteration();
            default -> {}
        }
    }

    public List<ToolIteration> getIterations() {
        flushIteration();
        return List.copyOf(completedIterations);
    }

    public boolean hasToolHistory() {
        return !completedIterations.isEmpty()
                || !currentAccumulator.getAccumulatedCalls().isEmpty();
    }

    private void flushIteration() {
        List<AccumulatedToolCall> calls =
                currentAccumulator.getAccumulatedCalls();
        if (calls.isEmpty()) {
            currentResults = new ArrayList<>();
            return;
        }
        String json = ToolLoopOrchestrator
                .serializeToolCallsForHistory(calls);
        completedIterations.add(new ToolIteration(
                json, List.copyOf(currentResults)));
        currentAccumulator = new ToolCallAccumulator(maxCallsPerIteration);
        currentResults = new ArrayList<>();
    }

    public record ToolIteration(
            String toolCallsJson,
            List<ToolResultEntry> results) {}

    public record ToolResultEntry(
            String toolCallId,
            String content) {}
}
