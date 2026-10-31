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

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class ToolHistoryCollectorTest {

    private static final int MAX_CALLS = 64;

    @Test
    void singleToolCallIterationCollected() {
        ToolHistoryCollector collector = new ToolHistoryCollector(MAX_CALLS);

        collector.observe(new StreamEvent.ToolCallDelta(
                0, "call_1", "generate_image", ""));
        collector.observe(new StreamEvent.ToolCallDelta(
                0, null, null, "{\"prompt\":\"cat\"}"));
        collector.observe(new StreamEvent.ToolResultEvent(
                "call_1", "{\"url\":\"https://img/cat.png\"}"));
        collector.observe(new StreamEvent.IterationComplete(0));

        List<ToolHistoryCollector.ToolIteration> iterations =
                collector.getIterations();
        assertThat(iterations).hasSize(1);
        assertThat(iterations.get(0).toolCallsJson())
                .contains("call_1")
                .contains("generate_image")
                .contains("{\\\"prompt\\\":\\\"cat\\\"}");
        assertThat(iterations.get(0).results()).hasSize(1);
        assertThat(iterations.get(0).results().get(0).toolCallId())
                .isEqualTo("call_1");
        assertThat(iterations.get(0).results().get(0).content())
                .isEqualTo("{\"url\":\"https://img/cat.png\"}");
    }

    @Test
    void multipleParallelToolCallsInSingleIteration() {
        ToolHistoryCollector collector = new ToolHistoryCollector(MAX_CALLS);

        collector.observe(new StreamEvent.ToolCallDelta(
                0, "call_a", "search", ""));
        collector.observe(new StreamEvent.ToolCallDelta(
                0, null, null, "{\"q\":\"test\"}"));
        collector.observe(new StreamEvent.ToolCallDelta(
                1, "call_b", "generate_image", ""));
        collector.observe(new StreamEvent.ToolCallDelta(
                1, null, null, "{\"prompt\":\"dog\"}"));
        collector.observe(new StreamEvent.ToolResultEvent(
                "call_a", "search results"));
        collector.observe(new StreamEvent.ToolResultEvent(
                "call_b", "image data"));
        collector.observe(new StreamEvent.IterationComplete(0));

        List<ToolHistoryCollector.ToolIteration> iterations =
                collector.getIterations();
        assertThat(iterations).hasSize(1);
        assertThat(iterations.get(0).toolCallsJson())
                .contains("call_a")
                .contains("call_b")
                .contains("search")
                .contains("generate_image");
        assertThat(iterations.get(0).results()).hasSize(2);
    }

    @Test
    void multiIterationLoopCollected() {
        ToolHistoryCollector collector = new ToolHistoryCollector(MAX_CALLS);

        collector.observe(new StreamEvent.ToolCallDelta(
                0, "call_1", "search", "{\"q\":\"a\"}"));
        collector.observe(new StreamEvent.ToolResultEvent(
                "call_1", "result_a"));
        collector.observe(new StreamEvent.IterationComplete(0));

        collector.observe(new StreamEvent.ToolCallDelta(
                0, "call_2", "generate_image", "{\"prompt\":\"b\"}"));
        collector.observe(new StreamEvent.ToolResultEvent(
                "call_2", "result_b"));
        collector.observe(new StreamEvent.IterationComplete(1));

        List<ToolHistoryCollector.ToolIteration> iterations =
                collector.getIterations();
        assertThat(iterations).hasSize(2);

        assertThat(iterations.get(0).toolCallsJson())
                .contains("call_1").contains("search");
        assertThat(iterations.get(0).results()).hasSize(1);
        assertThat(iterations.get(0).results().get(0).toolCallId())
                .isEqualTo("call_1");

        assertThat(iterations.get(1).toolCallsJson())
                .contains("call_2").contains("generate_image");
        assertThat(iterations.get(1).results()).hasSize(1);
        assertThat(iterations.get(1).results().get(0).toolCallId())
                .isEqualTo("call_2");
    }

    @Test
    void noToolCallsReturnsEmptyIterations() {
        ToolHistoryCollector collector = new ToolHistoryCollector(MAX_CALLS);

        collector.observe(new StreamEvent.ContentDelta("hello"));
        collector.observe(new StreamEvent.FinishEvent(
                FinishReason.STOP, null));

        assertThat(collector.hasToolHistory()).isFalse();
        assertThat(collector.getIterations()).isEmpty();
    }

    @Test
    void getIterationsAutoFlushesRemaining() {
        ToolHistoryCollector collector = new ToolHistoryCollector(MAX_CALLS);

        collector.observe(new StreamEvent.ToolCallDelta(
                0, "call_x", "my_tool", "{\"k\":\"v\"}"));
        collector.observe(new StreamEvent.ToolResultEvent(
                "call_x", "done"));

        assertThat(collector.hasToolHistory()).isTrue();

        List<ToolHistoryCollector.ToolIteration> iterations =
                collector.getIterations();
        assertThat(iterations).hasSize(1);
        assertThat(iterations.get(0).toolCallsJson()).contains("call_x");
        assertThat(iterations.get(0).results()).hasSize(1);
    }

    @Test
    void toolResultWithoutCallIsStillCollected() {
        ToolHistoryCollector collector = new ToolHistoryCollector(MAX_CALLS);

        collector.observe(new StreamEvent.ToolCallDelta(
                0, "call_1", "tool_a", "{}"));
        collector.observe(new StreamEvent.ToolResultEvent(
                "call_1", "res_1"));
        collector.observe(new StreamEvent.ToolResultEvent(
                "orphan_id", "orphan_result"));
        collector.observe(new StreamEvent.IterationComplete(0));

        List<ToolHistoryCollector.ToolIteration> iterations =
                collector.getIterations();
        assertThat(iterations).hasSize(1);
        assertThat(iterations.get(0).results()).hasSize(2);
    }

    @Test
    void iterationCompleteWithoutToolCallsIsNoOp() {
        ToolHistoryCollector collector = new ToolHistoryCollector(MAX_CALLS);

        collector.observe(new StreamEvent.IterationComplete(0));

        assertThat(collector.getIterations()).isEmpty();
        assertThat(collector.hasToolHistory()).isFalse();
    }

    @Test
    void unrelatedEventsIgnored() {
        ToolHistoryCollector collector = new ToolHistoryCollector(MAX_CALLS);

        collector.observe(new StreamEvent.ContentDelta("text"));
        collector.observe(new StreamEvent.ThinkingDelta("hmm"));
        collector.observe(new StreamEvent.UsageReport(10, 20, null, null, null));
        collector.observe(new StreamEvent.StatusEvent(
                null, "test", "detail", StatusPhase.STARTED));
        collector.observe(new StreamEvent.FinishEvent(
                FinishReason.STOP, null));

        assertThat(collector.hasToolHistory()).isFalse();
        assertThat(collector.getIterations()).isEmpty();
    }

    @Test
    void getIterationsCalledTwiceIsIdempotent() {
        ToolHistoryCollector collector = new ToolHistoryCollector(MAX_CALLS);

        collector.observe(new StreamEvent.ToolCallDelta(
                0, "call_1", "tool", "{}"));
        collector.observe(new StreamEvent.ToolResultEvent(
                "call_1", "ok"));
        collector.observe(new StreamEvent.IterationComplete(0));

        List<ToolHistoryCollector.ToolIteration> first =
                collector.getIterations();
        List<ToolHistoryCollector.ToolIteration> second =
                collector.getIterations();

        assertThat(first).hasSize(1);
        assertThat(second).hasSize(1);
        assertThat(first.get(0).toolCallsJson())
                .isEqualTo(second.get(0).toolCallsJson());
    }
}
