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

import org.junit.jupiter.api.Test;

class ResponseAccumulatorTest {
    @Test
    void interruptionSealsCumulativeMeasurementsEvenBetweenProgressEvents() {
        var acc = new ResponseAccumulator();
        var json = new tools.jackson.databind.ObjectMapper();
        var updates = reactor.core.publisher.Sinks.many().unicast().<StreamEvent>onBackpressureBuffer();
        var checkpoints = new java.util.concurrent.atomic.AtomicInteger();
        var subscription = LlmAdapter.normalizeCall(LlmAdapter.normalizeTurn(updates.asFlux()), 0)
                .contextWrite(c -> c.put(StreamEvent.UsageProgress.class, -1).put(ResponseAccumulator.class, acc))
                .doOnNext(e -> {
                    if (e instanceof StreamEvent.UsageProgress p && p.newDimension()) checkpoints.incrementAndGet();
                })
                .subscribe(acc::observe);
        updates.tryEmitNext(new StreamEvent.UsageReport(100, null, null, 20, null));
        for (int count : new int[]{0, 5, 100, 500, 500, 1500}) {
            updates.tryEmitNext(new StreamEvent.UsageReport(null, count, Math.min(10, count), null, null));
            var current = json.readTree(acc.sealUsage(null)).get("usage");
            assertThat(current.at("/totals/completionTokens").asInt()).isEqualTo(count);
            assertThat(current.at("/lastInputConfirmed").asBoolean()).isTrue();
        }
        subscription.dispose();
        var saved = json.readTree(acc.sealUsage("{\"prefixIndex\":{}}"));
        assertThat(saved.has("prefixIndex")).isTrue();
        assertThat(saved.at("/usage/totals/promptTokens").asInt()).isEqualTo(100);
        assertThat(saved.at("/usage/totals/completionTokens").asInt()).isEqualTo(1500);
        assertThat(saved.at("/usage/totals/cacheReadTokens").asInt()).isEqualTo(20);
        assertThat(saved.at("/usage/totals/reasoningTokens").asInt()).isEqualTo(10);
        assertThat(checkpoints.get()).isEqualTo(2);
    }

    @Test
    void aNewCallInvalidatesPriorWindowAttributionWithoutDroppingTotals() {
        var acc = new ResponseAccumulator();
        var json = new tools.jackson.databind.ObjectMapper();
        acc.beginCall(0);
        acc.observe(new StreamEvent.UsageReport(8000, 100, null, null, null, 0));
        acc.beginCall(1);
        acc.measure(new StreamEvent.UsageReport(9999, 120, null, null, null, 0));
        var pending = json.readTree(acc.sealUsage(null)).get("usage");
        assertThat(pending.at("/lastInputConfirmed").asBoolean()).isFalse();
        assertThat(pending.at("/totals/promptTokens").asInt()).isEqualTo(8000);
        acc.measure(new StreamEvent.UsageReport(20, null, null, null, null, 1));
        var sealed = json.readTree(acc.sealUsage(null)).get("usage");
        assertThat(sealed.at("/lastInputConfirmed").asBoolean()).isTrue();
        assertThat(sealed.at("/last/promptTokens").asInt()).isEqualTo(20);
        assertThat(sealed.at("/totals/promptTokens").asInt()).isEqualTo(8020);
        assertThat(json.readTree(acc.withUsage(null, true)).at("/usage/lastInputConfirmed").asBoolean()).isFalse();
        acc.observe(new StreamEvent.UsageReport(20, 3, null, null, null, 1));
        var completed = json.readTree(acc.withUsage(null, false)).get("usage");
        assertThat(completed.at("/totals/promptTokens").asInt()).isEqualTo(8020);
        assertThat(completed.at("/totals/completionTokens").asInt()).isEqualTo(103);
    }

    @Test
    void anOpenCallContributesOnceBeforeAndAfterItsFinalReport() {
        var acc = new ResponseAccumulator();
        acc.observe(new StreamEvent.UsageReport(100, 40, 10, 20, null, 0));
        var stream = LlmAdapter.normalizeCall(LlmAdapter.normalizeTurn(reactor.core.publisher.Flux.just(
                new StreamEvent.UsageReport(30, null, null, null, null),
                new StreamEvent.UsageReport(30, null, null, null, null),
                new StreamEvent.FinishEvent(FinishReason.STOP, null))), 1)
                .contextWrite(context -> context.put(StreamEvent.UsageProgress.class, -1));
        var events = stream.collectList().block();
        assertThat(events).hasSize(3);
        assertThat(events.getFirst()).isInstanceOf(StreamEvent.UsageProgress.class);
        acc.observe(events.getFirst());
        var json = new tools.jackson.databind.ObjectMapper();
        var pending = json.readTree(acc.withUsage(null, true)).get("usage");
        assertThat(pending.get("totals").get("promptTokens").asInt()).isEqualTo(130);
        assertThat(pending.get("interrupted").asBoolean()).isTrue();
        events.forEach(acc::observe);
        events.forEach(acc::observe);
        var saved = json.readTree(acc.withUsage(null, false)).get("usage");
        assertThat(saved.get("calls").size()).isEqualTo(2);
        assertThat(saved.get("totals")).isEqualTo(pending.get("totals"));
        assertThat(acc.getOutputTokens()).isNull();
    }


    @Test
    void rejectsEntireOversizedFragmentWithoutPartialMutation() {
        ResponseAccumulator acc = new ResponseAccumulator();
        acc.observe(new StreamEvent.ContentDelta("prefix"));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> acc.observe(
                new StreamEvent.ContentDelta("x".repeat(ResponseAccumulator.MAX_CONTENT_LENGTH))))
                .isInstanceOf(IllegalStateException.class);
        assertThat(acc.getContent()).isEqualTo("prefix");
    }

    @Test
    void rejectsArtifactFragmentBeyondRemainingCapacity() {
        ResponseAccumulator acc = new ResponseAccumulator();
        acc.observe(new StreamEvent.ArtifactEvent("a", "code", null, null, "prefix", null));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> acc.observe(
                new StreamEvent.ArtifactEvent("a", "code", null, null,
                        "x".repeat(ResponseAccumulator.MAX_CONTENT_LENGTH), null)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(acc.getArtifacts().getFirst().content()).isEqualTo("prefix");
    }

    @Test
    void collectsSingleContentDelta() {
        ResponseAccumulator acc = new ResponseAccumulator();
        acc.observe(new StreamEvent.ContentDelta("Hello"));

        assertThat(acc.getContent()).isEqualTo("Hello");
        assertThat(acc.hasContent()).isTrue();
    }

    @Test
    void collectsMultipleContentDeltas() {
        ResponseAccumulator acc = new ResponseAccumulator();
        acc.observe(new StreamEvent.ContentDelta("Hello"));
        acc.observe(new StreamEvent.ContentDelta(" "));
        acc.observe(new StreamEvent.ContentDelta("world"));

        assertThat(acc.getContent()).isEqualTo("Hello world");
    }

    @Test
    void capturesUsageReport() {
        ResponseAccumulator acc = new ResponseAccumulator();
        acc.observe(new StreamEvent.UsageReport(100, 50, null, null, null));

        assertThat(acc.getUsageReport()).isNotNull();
        assertThat(acc.getUsageReport().inputTokens()).isEqualTo(100);
        assertThat(acc.getUsageReport().outputTokens()).isEqualTo(50);
        assertThat(acc.getOutputTokens()).isEqualTo(50);
    }

    @Test
    void capturesFinishEvent() {
        ResponseAccumulator acc = new ResponseAccumulator();
        acc.observe(new StreamEvent.FinishEvent(FinishReason.STOP, null));

        assertThat(acc.getFinishReason()).isEqualTo(FinishReason.STOP);
    }

    @Test
    void ignoresToolCallDeltas() {
        ResponseAccumulator acc = new ResponseAccumulator();
        acc.observe(new StreamEvent.ToolCallDelta(0, "call_1", "func", "{\"a\":1}"));
        acc.observe(new StreamEvent.ContentDelta("response"));

        assertThat(acc.getContent()).isEqualTo("response");
    }

    @Test
    void ignoresThinkingDeltas() {
        ResponseAccumulator acc = new ResponseAccumulator();
        acc.observe(new StreamEvent.ThinkingDelta("let me think..."));
        acc.observe(new StreamEvent.ContentDelta("answer"));

        assertThat(acc.getContent()).isEqualTo("answer");
    }

    @Test
    void emptyStreamReturnsNull() {
        ResponseAccumulator acc = new ResponseAccumulator();

        assertThat(acc.getContent()).isNull();
        assertThat(acc.hasContent()).isFalse();
        assertThat(acc.getFinishReason()).isNull();
        assertThat(acc.getUsageReport()).isNull();
        assertThat(acc.getOutputTokens()).isNull();
    }

    @Test
    void nullContentDeltaTextIgnored() {
        ResponseAccumulator acc = new ResponseAccumulator();
        acc.observe(new StreamEvent.ContentDelta(null));
        acc.observe(new StreamEvent.ContentDelta("text"));

        assertThat(acc.getContent()).isEqualTo("text");
    }

    @Test
    void usageReportsAccumulate() {
        ResponseAccumulator acc = new ResponseAccumulator();
        acc.observe(new StreamEvent.UsageReport(10, 0, null, 5, null));
        acc.observe(new StreamEvent.UsageReport(0, 100, 50, null, null));

        assertThat(acc.getUsageReport().inputTokens()).isEqualTo(10);
        assertThat(acc.getUsageReport().outputTokens()).isEqualTo(100);
        assertThat(acc.getUsageReport().reasoningTokens()).isEqualTo(50);
        assertThat(acc.getUsageReport().cacheReadTokens()).isEqualTo(5);
        assertThat(acc.getOutputTokens()).isEqualTo(100);
    }

    @Test
    void finishReasonExtractedFromEvent() {
        ResponseAccumulator acc = new ResponseAccumulator();
        acc.observe(new StreamEvent.FinishEvent(FinishReason.LENGTH, "max tokens"));

        assertThat(acc.getFinishReason()).isEqualTo(FinishReason.LENGTH);
    }

    @Test
    void fullStreamSequence() {
        ResponseAccumulator acc = new ResponseAccumulator();
        acc.observe(new StreamEvent.ContentDelta("The answer"));
        acc.observe(new StreamEvent.ContentDelta(" is 42."));
        acc.observe(new StreamEvent.UsageReport(50, 10, null, null, null));
        acc.observe(new StreamEvent.FinishEvent(FinishReason.STOP, null));

        assertThat(acc.getContent()).isEqualTo("The answer is 42.");
        assertThat(acc.hasContent()).isTrue();
        assertThat(acc.getOutputTokens()).isEqualTo(10);
        assertThat(acc.getFinishReason()).isEqualTo(FinishReason.STOP);
    }

    @Test
    void contentResetOnToolCallFinish() {
        ResponseAccumulator acc = new ResponseAccumulator();
        acc.observe(new StreamEvent.ContentDelta("Let me search"));
        acc.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));

        assertThat(acc.hasContent()).isFalse();
        assertThat(acc.getContent()).isNull();

        acc.observe(new StreamEvent.ContentDelta("Here is the answer"));
        acc.observe(new StreamEvent.FinishEvent(FinishReason.STOP, null));

        assertThat(acc.getContent()).isEqualTo("Here is the answer");
    }

    @Test
    void capturesAgentTaskIdFromTaskStarted() {
        ResponseAccumulator acc = new ResponseAccumulator();
        assertThat(acc.getAgentTaskId()).isNull();

        acc.observe(new StreamEvent.TaskStarted(
                "task-42", "running", "inline"));

        assertThat(acc.getAgentTaskId()).isEqualTo("task-42");
    }

    @Test
    void multiIterationOnlyKeepsFinalContent() {
        ResponseAccumulator acc = new ResponseAccumulator();
        acc.observe(new StreamEvent.TaskStarted(
                "task-1", "running", "inline"));
        acc.observe(new StreamEvent.ContentDelta("Narration 1"));
        acc.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));
        acc.observe(new StreamEvent.ContentDelta("Narration 2"));
        acc.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));
        acc.observe(new StreamEvent.ContentDelta("Final answer"));
        acc.observe(new StreamEvent.FinishEvent(FinishReason.STOP, null));

        assertThat(acc.getContent()).isEqualTo("Final answer");
        assertThat(acc.getAgentTaskId()).isEqualTo("task-1");
        assertThat(acc.getFinishReason()).isEqualTo(FinishReason.STOP);
    }

    @Test
    void artifactEventWithNullIdIsIgnored() {
        ResponseAccumulator acc = new ResponseAccumulator();
        acc.observe(new StreamEvent.ArtifactEvent(
                null, "code", "title", "java", "content", null));

        assertThat(acc.hasArtifacts()).isFalse();
        assertThat(acc.getArtifacts()).isEmpty();
    }

    @Test
    void artifactEventsWithSameIdMergeContent() {
        ResponseAccumulator acc = new ResponseAccumulator();
        acc.observe(new StreamEvent.ArtifactEvent(
                "art-1", "code", "My Code", "java",
                "public class ", null));
        acc.observe(new StreamEvent.ArtifactEvent(
                "art-1", "code", null, "java",
                "Foo {}", null));

        assertThat(acc.hasArtifacts()).isTrue();
        assertThat(acc.getArtifacts()).hasSize(1);
        assertThat(acc.getArtifacts().get(0).content())
                .isEqualTo("public class Foo {}");
        assertThat(acc.getArtifacts().get(0).title())
                .isEqualTo("My Code");
    }

    @Test
    void artifactsSurviveToolCallContentReset() {
        ResponseAccumulator acc = new ResponseAccumulator();
        acc.observe(new StreamEvent.ArtifactEvent(
                "art-1", "code", "Artifact", "java",
                "class A {}", null));
        acc.observe(new StreamEvent.ContentDelta("Narration"));
        acc.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));

        assertThat(acc.hasContent()).isFalse();
        assertThat(acc.hasArtifacts()).isTrue();
        assertThat(acc.getArtifacts()).hasSize(1);
        assertThat(acc.getArtifacts().get(0).artifactId())
                .isEqualTo("art-1");
    }

    @Test
    void multipleTaskStartedEventsLastWins() {
        ResponseAccumulator acc = new ResponseAccumulator();
        acc.observe(new StreamEvent.TaskStarted(
                "task-1", "running", "inline"));
        acc.observe(new StreamEvent.TaskStarted(
                "task-2", "running", "inline"));

        assertThat(acc.getAgentTaskId()).isEqualTo("task-2");
    }
}
