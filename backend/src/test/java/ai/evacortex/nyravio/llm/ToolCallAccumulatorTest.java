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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class ToolCallAccumulatorTest {

    private static final int DEFAULT_MAX_CALLS = 64;

    @Test
    void singleToolCallAcrossMultipleDeltas() {
        ToolCallAccumulator acc = new ToolCallAccumulator(DEFAULT_MAX_CALLS);

        acc.observe(new StreamEvent.ToolCallDelta(
                0, "call_1", "get_weather", ""));
        acc.observe(new StreamEvent.ToolCallDelta(
                0, null, null, "{\"city\""));
        acc.observe(new StreamEvent.ToolCallDelta(
                0, null, null, ":\"NYC\"}"));
        acc.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));

        assertThat(acc.hasToolCalls()).isTrue();
        List<AccumulatedToolCall> calls = acc.getAccumulatedCalls();
        assertThat(calls).hasSize(1);
        assertThat(calls.get(0).index()).isEqualTo(0);
        assertThat(calls.get(0).toolCallId()).isEqualTo("call_1");
        assertThat(calls.get(0).name()).isEqualTo("get_weather");
        assertThat(calls.get(0).arguments())
                .isEqualTo("{\"city\":\"NYC\"}");
    }

    @Test
    void parallelToolCallsAtDifferentIndices() {
        ToolCallAccumulator acc = new ToolCallAccumulator(DEFAULT_MAX_CALLS);

        acc.observe(new StreamEvent.ToolCallDelta(
                0, "call_1", "search", ""));
        acc.observe(new StreamEvent.ToolCallDelta(
                1, "call_2", "calc", ""));
        acc.observe(new StreamEvent.ToolCallDelta(
                0, null, null, "{\"q\":\"test\"}"));
        acc.observe(new StreamEvent.ToolCallDelta(
                1, null, null, "{\"expr\":\"2+2\"}"));
        acc.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));

        List<AccumulatedToolCall> calls = acc.getAccumulatedCalls();
        assertThat(calls).hasSize(2);
        assertThat(calls.get(0).name()).isEqualTo("search");
        assertThat(calls.get(0).arguments())
                .isEqualTo("{\"q\":\"test\"}");
        assertThat(calls.get(1).name()).isEqualTo("calc");
        assertThat(calls.get(1).arguments())
                .isEqualTo("{\"expr\":\"2+2\"}");
    }

    @Test
    void outOfRangeIndexFailsClosedInsteadOfAliasingAnotherTool() {
        ToolCallAccumulator acc = new ToolCallAccumulator(4);

        acc.observe(new StreamEvent.ToolCallDelta(
                100, "call_x", "big_index", "{\"a\":1}"));
        acc.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));

        List<AccumulatedToolCall> calls = acc.getAccumulatedCalls();
        assertThat(calls).isEmpty();
        assertThat(acc.hasMalformedToolCalls()).isTrue();
        assertThat(acc.hasToolCalls()).isFalse();
    }

    @Test
    void indexAtMaxMinusOneAccepted() {
        ToolCallAccumulator acc = new ToolCallAccumulator(4);

        acc.observe(new StreamEvent.ToolCallDelta(
                3, "call_1", "exact_max", "{}"));
        acc.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));

        List<AccumulatedToolCall> calls = acc.getAccumulatedCalls();
        assertThat(calls).hasSize(1);
        assertThat(calls.get(0).index()).isEqualTo(3);
    }

    @Test
    void sparseIndicesHandledCorrectly() {
        ToolCallAccumulator acc = new ToolCallAccumulator(DEFAULT_MAX_CALLS);

        acc.observe(new StreamEvent.ToolCallDelta(
                0, "call_1", "fn_a", "{\"a\":1}"));
        acc.observe(new StreamEvent.ToolCallDelta(
                5, "call_2", "fn_b", "{\"b\":2}"));
        acc.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));

        List<AccumulatedToolCall> calls = acc.getAccumulatedCalls();
        assertThat(calls).hasSize(2);
        assertThat(calls.get(0).index()).isEqualTo(0);
        assertThat(calls.get(1).index()).isEqualTo(5);
    }

    @Test
    void finishReasonTracked() {
        ToolCallAccumulator acc = new ToolCallAccumulator(DEFAULT_MAX_CALLS);

        assertThat(acc.finishReason()).isNull();

        acc.observe(new StreamEvent.FinishEvent(
                FinishReason.STOP, null));
        assertThat(acc.finishReason()).isEqualTo(FinishReason.STOP);
    }

    @Test
    void finishReasonToolCall() {
        ToolCallAccumulator acc = new ToolCallAccumulator(DEFAULT_MAX_CALLS);
        acc.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));
        assertThat(acc.finishReason())
                .isEqualTo(FinishReason.TOOL_CALL);
    }

    @Test
    void duplicatedFinishCannotOverrideEarlierTerminalStatus() {
        ToolCallAccumulator acc = new ToolCallAccumulator(4);
        acc.observe(new StreamEvent.ToolCallDelta(
                0, "side-effect-1", "delete_file", "{}"));
        acc.observe(new StreamEvent.FinishEvent(FinishReason.STOP, null));
        acc.observe(new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null));

        assertThat(acc.finishReason()).isEqualTo(FinishReason.STOP);
        assertThat(acc.hasMalformedToolCalls()).isTrue();
        assertThat(acc.hasToolCalls()).isFalse();
        assertThat(acc.getAccumulatedCalls()).isEmpty();
    }

    @Test
    void lateArgumentFragmentsAfterFinishInvalidateToolBatch() {
        ToolCallAccumulator acc = new ToolCallAccumulator(4);
        acc.observe(new StreamEvent.ToolCallDelta(
                0, "side-effect-1", "delete_file", "{}"));
        acc.observe(new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null));
        acc.observe(new StreamEvent.ToolCallDelta(
                0, null, null, "{\"path\":\"should-not-execute\"}"));

        assertThat(acc.hasMalformedToolCalls()).isTrue();
        assertThat(acc.hasToolCalls()).isFalse();
        assertThat(acc.getAccumulatedCalls()).isEmpty();
    }

    @Test
    void hasToolCallsFalseWithStopFinishReason() {
        ToolCallAccumulator acc = new ToolCallAccumulator(DEFAULT_MAX_CALLS);

        acc.observe(new StreamEvent.ToolCallDelta(
                0, "call_1", "fn", "{}"));
        acc.observe(new StreamEvent.FinishEvent(
                FinishReason.STOP, null));

        assertThat(acc.hasMalformedToolCalls()).isTrue();
        assertThat(acc.hasToolCalls()).isFalse();
    }

    @Test
    void truncatedProviderToolCallCannotBeAcceptedAsOrdinaryTextAnswer() {
        ToolCallAccumulator acc = new ToolCallAccumulator(4);
        acc.observe(new StreamEvent.ToolCallDelta(
                0, "id", "delete_file", "{\"path\":"));
        acc.observe(new StreamEvent.FinishEvent(FinishReason.LENGTH, null));

        assertThat(acc.hasMalformedToolCalls()).isTrue();
        assertThat(acc.hasToolCalls()).isFalse();
    }

    @Test
    void hasToolCallsFalseWhenNoCalls() {
        ToolCallAccumulator acc = new ToolCallAccumulator(DEFAULT_MAX_CALLS);

        acc.observe(new StreamEvent.ContentDelta("Hello"));
        acc.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));

        assertThat(acc.hasToolCalls()).isFalse();
    }

    @Test
    void incompleteCallFilteredOut() {
        ToolCallAccumulator acc = new ToolCallAccumulator(DEFAULT_MAX_CALLS);

        acc.observe(new StreamEvent.ToolCallDelta(
                0, "call_1", null, "{\"partial\":true}"));
        acc.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));

        assertThat(acc.getAccumulatedCalls()).isEmpty();
        assertThat(acc.hasToolCalls()).isFalse();
    }

    @Test
    void nonToolCallEventsIgnored() {
        ToolCallAccumulator acc = new ToolCallAccumulator(DEFAULT_MAX_CALLS);

        acc.observe(new StreamEvent.ContentDelta("Hello"));
        acc.observe(new StreamEvent.ThinkingDelta("thinking"));
        acc.observe(new StreamEvent.UsageReport(
                100, 50, null, null, null));
        acc.observe(new StreamEvent.StatusEvent(
                "op1", "label", null, StatusPhase.STARTED));

        assertThat(acc.getAccumulatedCalls()).isEmpty();
        assertThat(acc.finishReason()).isNull();
    }

    @Test
    void emptyAccumulator() {
        ToolCallAccumulator acc = new ToolCallAccumulator(DEFAULT_MAX_CALLS);

        assertThat(acc.getAccumulatedCalls()).isEmpty();
        assertThat(acc.finishReason()).isNull();
        assertThat(acc.hasToolCalls()).isFalse();
    }

    @Test
    void argumentsConcatenationPreservesOrder() {
        ToolCallAccumulator acc = new ToolCallAccumulator(DEFAULT_MAX_CALLS);

        acc.observe(new StreamEvent.ToolCallDelta(
                0, "c1", "fn", ""));
        acc.observe(new StreamEvent.ToolCallDelta(
                0, null, null, "{"));
        acc.observe(new StreamEvent.ToolCallDelta(
                0, null, null, "\"key\""));
        acc.observe(new StreamEvent.ToolCallDelta(
                0, null, null, ":"));
        acc.observe(new StreamEvent.ToolCallDelta(
                0, null, null, "\"value\""));
        acc.observe(new StreamEvent.ToolCallDelta(
                0, null, null, "}"));
        acc.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));

        assertThat(acc.getAccumulatedCalls().get(0).arguments())
                .isEqualTo("{\"key\":\"value\"}");
    }

    @Test
    void constructorRejectsZeroMaxCalls() {
        assertThatThrownBy(() -> new ToolCallAccumulator(0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void constructorRejectsNegativeMaxCalls() {
        assertThatThrownBy(() -> new ToolCallAccumulator(-1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void toolCallIdUpdatedByLaterDelta() {
        ToolCallAccumulator acc = new ToolCallAccumulator(DEFAULT_MAX_CALLS);

        acc.observe(new StreamEvent.ToolCallDelta(
                0, null, "fn", "{\"a\":1}"));
        acc.observe(new StreamEvent.ToolCallDelta(
                0, "late_id", null, null));
        acc.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));

        assertThat(acc.getAccumulatedCalls().get(0).toolCallId())
                .isEqualTo("late_id");
    }

    @Test
    void emptyArgumentsResultsInJsonObject() {
        ToolCallAccumulator acc = new ToolCallAccumulator(DEFAULT_MAX_CALLS);

        acc.observe(new StreamEvent.ToolCallDelta(
                0, "c1", "fn", ""));
        acc.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));

        assertThat(acc.getAccumulatedCalls().get(0).arguments())
                .isEqualTo("{}");
    }

    @Test
    void nullArgumentFragmentNotAppended() {
        ToolCallAccumulator acc = new ToolCallAccumulator(DEFAULT_MAX_CALLS);

        acc.observe(new StreamEvent.ToolCallDelta(
                0, "c1", "fn", null));
        acc.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));

        assertThat(acc.getAccumulatedCalls().get(0).arguments())
                .isEqualTo("{}");
    }

    @Test
    void negativeToolIndexFailsClosedWithoutIndexException() {
        ToolCallAccumulator acc = new ToolCallAccumulator(4);
        acc.observe(new StreamEvent.ToolCallDelta(-1, "bad", "delete", "{}"));
        acc.observe(new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null));
        assertThat(acc.hasMalformedToolCalls()).isTrue();
        assertThat(acc.getAccumulatedCalls()).isEmpty();
    }

    @Test
    void duplicateToolCallIdsFailClosedInsteadOfExecutingTwice() {
        ToolCallAccumulator acc = new ToolCallAccumulator(4);
        acc.observe(new StreamEvent.ToolCallDelta(0, "same", "first", "{}"));
        acc.observe(new StreamEvent.ToolCallDelta(1, "same", "second", "{}"));
        acc.observe(new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null));
        assertThat(acc.hasMalformedToolCalls()).isTrue();
        assertThat(acc.hasToolCalls()).isFalse();
        assertThat(acc.getAccumulatedCalls()).isEmpty();
    }

    @Test
    void missingToolCallIdFailsClosed() {
        ToolCallAccumulator acc = new ToolCallAccumulator(4);
        acc.observe(new StreamEvent.ToolCallDelta(0, null, "delete", "{}"));
        acc.observe(new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null));
        assertThat(acc.hasMalformedToolCalls()).isTrue();
        assertThat(acc.getAccumulatedCalls()).isEmpty();
    }

    @Test
    void oversizedToolArgumentsFailClosedBeforeExecution() {
        ToolCallAccumulator acc = new ToolCallAccumulator(4);
        acc.observe(new StreamEvent.ToolCallDelta(0, "sideeffect", "write",
                "x".repeat(270_000)));
        acc.observe(new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null));
        assertThat(acc.hasMalformedToolCalls()).isTrue();
        assertThat(acc.getAccumulatedCalls()).isEmpty();
    }

    @Test
    void cannotReplaceEstablishedToolIdAfterArgumentsHaveStreamed() {
        ToolCallAccumulator acc = new ToolCallAccumulator(4);
        acc.observe(new StreamEvent.ToolCallDelta(
                0, "first_id", "read_file", "{\"path\":"));
        acc.observe(new StreamEvent.ToolCallDelta(
                0, "different_id", null, "\"secret\"}"));
        acc.observe(new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null));

        assertThat(acc.hasMalformedToolCalls()).isTrue();
        assertThat(acc.getAccumulatedCalls()).isEmpty();
    }

    @Test
    void cannotSwitchToolNameWhileReusingAnIndex() {
        ToolCallAccumulator acc = new ToolCallAccumulator(4);
        acc.observe(new StreamEvent.ToolCallDelta(
                0, "call_1", "read_file", "{\"path\":\"x\"}"));
        acc.observe(new StreamEvent.ToolCallDelta(
                0, null, "delete_file", ""));
        acc.observe(new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null));

        assertThat(acc.hasMalformedToolCalls()).isTrue();
        assertThat(acc.hasToolCalls()).isFalse();
        assertThat(acc.getAccumulatedCalls()).isEmpty();
    }

    @Test
    void invalidJsonArgumentsRejectEntireToolBatch() {
        ToolCallAccumulator acc = new ToolCallAccumulator(4);
        acc.observe(new StreamEvent.ToolCallDelta(
                0, "good", "read", "{\"path\":\"x\"}"));
        acc.observe(new StreamEvent.ToolCallDelta(
                1, "bad", "delete", "{\"path\":"));
        acc.observe(new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null));

        assertThat(acc.hasMalformedToolCalls()).isTrue();
        assertThat(acc.getAccumulatedCalls()).isEmpty();
        assertThat(acc.hasToolCalls()).isFalse();
    }

    @Test
    void nonObjectJsonArgumentsCannotExecuteTool() {
        for (String arguments : List.of("null", "[]", "\"unexpected\"")) {
            ToolCallAccumulator acc = new ToolCallAccumulator(4);
            acc.observe(new StreamEvent.ToolCallDelta(
                    0, "call", "write", arguments));
            acc.observe(new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null));
            assertThat(acc.hasMalformedToolCalls()).isTrue();
            assertThat(acc.getAccumulatedCalls()).isEmpty();
        }
    }

    @Test
    void singleMaxCallSlot() {
        ToolCallAccumulator acc = new ToolCallAccumulator(1);

        acc.observe(new StreamEvent.ToolCallDelta(
                0, "c1", "fn1", "{}"));
        acc.observe(new StreamEvent.ToolCallDelta(
                1, "c2", "fn2", "{}"));
        acc.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));

        List<AccumulatedToolCall> calls = acc.getAccumulatedCalls();
        assertThat(calls).isEmpty();
        assertThat(acc.hasMalformedToolCalls()).isTrue();
    }

    @Test
    void validatedToolsEventCaptured() {
        ToolCallAccumulator acc = new ToolCallAccumulator(DEFAULT_MAX_CALLS);
        assertThat(acc.validatedToolNames()).isNull();

        acc.observe(new StreamEvent.ValidatedToolsEvent(
                java.util.Set.of("search_knowledge", "remember")));

        assertThat(acc.validatedToolNames())
                .containsExactlyInAnyOrder("search_knowledge", "remember");
    }

    @Test
    void validatedToolsEventUpdatedBySubsequentEvents() {
        ToolCallAccumulator acc = new ToolCallAccumulator(DEFAULT_MAX_CALLS);
        acc.observe(new StreamEvent.ValidatedToolsEvent(
                java.util.Set.of("remember", "forget")));
        acc.observe(new StreamEvent.ValidatedToolsEvent(
                java.util.Set.of("search_knowledge")));

        assertThat(acc.validatedToolNames())
                .containsExactly("search_knowledge");
    }
}
