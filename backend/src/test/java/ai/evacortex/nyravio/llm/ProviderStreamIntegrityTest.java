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
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class ProviderStreamIntegrityTest {
    private List<StreamEvent> read(LlmAdapter adapter, String... frames) {
        String wire = java.util.Arrays.stream(frames).map(frame -> "data: " + frame + "\n\n")
                .collect(java.util.stream.Collectors.joining());
        return adapter.translateStream(null, new ByteArrayInputStream(wire.getBytes(StandardCharsets.UTF_8)))
                .collectList().block();
    }

    @Test
    void refusalOverridesToolFinishAndNeverBecomesAnswerText() {
        for (var adapter : List.of(new OpenAiAdapter(new ObjectMapper()), new LocalAdapter(new ObjectMapper()))) {
            String refusal = """
                    {"choices":[{"delta":{"refusal":"declined"}}]}
                    """.strip();
            for (var reason : List.of("stop", "tool_calls", "content_filter")) {
                var events = read(adapter, refusal, refusal,
                        "{\"choices\":[{\"delta\":{},\"finish_reason\":\"" + reason + "\"}]}", "[DONE]");
                assertThat(events).containsExactly(new StreamEvent.FinishEvent(FinishReason.CONTENT_FILTER, null));
            }
            var incomplete = read(adapter, refusal, "[DONE]");
            assertThat(((StreamEvent.FinishEvent) incomplete.getLast()).reason()).isEqualTo(FinishReason.ERROR);
            assertThat(read(adapter, "{\"choices\":[{\"delta\":{\"refusal\":null},\"finish_reason\":\"stop\"}]}", "[DONE]"))
                    .containsExactly(new StreamEvent.FinishEvent(FinishReason.STOP, null));
        }
    }

    @Test
    void malformedAnthropicIndicesAndGoogleFunctionFieldsAreRejected() {
        var json = new ObjectMapper();
        for (String index : List.of("", "\"index\":null,", "\"index\":0.5,", "\"index\":\"0\",")) {
            var events = read(new AnthropicAdapter(json), "{\"type\":\"content_block_start\"," + index
                    + "\"content_block\":{\"type\":\"tool_use\",\"id\":\"call\",\"name\":\"lookup\",\"input\":{}}}",
                    "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"tool_use\"}}",
                    "{\"type\":\"message_stop\"}");
            assertThat(events.getLast()).isInstanceOfSatisfying(StreamEvent.FinishEvent.class,
                    finish -> assertThat(finish.reason()).isEqualTo(FinishReason.ERROR));
        }
        for (String function : List.of("{\"name\":12,\"args\":{}}", "{\"name\":\"lookup\",\"args\":[]}")) {
            var events = read(new GoogleAdapter(json), "{\"candidates\":[{\"content\":{\"parts\":[{\"functionCall\":"
                    + function + "}]},\"finishReason\":\"STOP\"}]}");
            assertThat(events.getLast()).isInstanceOfSatisfying(StreamEvent.FinishEvent.class,
                    finish -> assertThat(finish.reason()).isEqualTo(FinishReason.ERROR));
        }
    }

    @Test
    void malformedToolIndicesCannotExecuteCalls() {
        for (var adapter : List.of(new OpenAiAdapter(new ObjectMapper()), new LocalAdapter(new ObjectMapper()))) {
            for (String index : List.of("", "\"index\":null,", "\"index\":-1,", "\"index\":0.5,", "\"index\":\"0\",")) {
                var events = read(adapter, "{\"choices\":[{\"delta\":{\"tool_calls\":[{" + index
                        + "\"id\":\"call\",\"function\":{\"name\":\"lookup\",\"arguments\":\"{}\"}}]},\"finish_reason\":\"tool_calls\"}]}", "[DONE]");
                var calls = new ToolCallAccumulator(10);
                events.forEach(calls::observe);
                assertThat(calls.hasToolCalls()).isFalse();
                assertThat(calls.finishReason()).isEqualTo(FinishReason.ERROR);
            }
        }
    }

    @Test
    void malformedChoicesCannotBeHiddenByLaterSuccessfulFinish() {
        for (var adapter : List.of(new OpenAiAdapter(new ObjectMapper()), new LocalAdapter(new ObjectMapper()))) {
            var events = read(adapter, "{\"choices\":\"corrupted\"}",
                    "{\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}", "[DONE]");
            assertThat(events).containsExactly(new StreamEvent.FinishEvent(FinishReason.ERROR, "Stream interrupted"));
        }
        assertThat(read(new AnthropicAdapter(new ObjectMapper()), "{\"type\":\"error\"}",
                "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"}}",
                "{\"type\":\"message_stop\"}"))
                .containsExactly(new StreamEvent.FinishEvent(FinishReason.ERROR, "Stream interrupted"));
    }

    @Test
    void unknownProviderReasonsAreErrors() {
        for (var adapter : adapters()) {
            String frame = switch (adapter.providerType()) {
                case ANTHROPIC -> "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"unexpected\"}}";
                case GOOGLE -> "{\"candidates\":[{\"finishReason\":\"unexpected\"}]}";
                default -> "{\"choices\":[{\"delta\":{},\"finish_reason\":\"unexpected\"}]}";
            };
            String marker = adapter.providerType() == ProviderType.ANTHROPIC
                    ? "{\"type\":\"message_stop\"}" : "[DONE]";
            var events = adapter.providerType() == ProviderType.GOOGLE
                    ? read(adapter, frame) : read(adapter, frame, marker);
            assertThat(events).containsExactly(new StreamEvent.FinishEvent(FinishReason.ERROR, null));
        }
    }

    @Test
    void anthropicUsageSnapshotsDoNotDoubleCountOutput() {
        var events = read(new AnthropicAdapter(new ObjectMapper()),
                "{\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":12,\"output_tokens\":1}}}",
                "{\"type\":\"message_delta\",\"usage\":{\"output_tokens\":3}}",
                "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"},\"usage\":{\"output_tokens\":5}}",
                "{\"type\":\"message_stop\"}");
        assertThat(events).containsExactly(new StreamEvent.UsageReport(12, 5, null, null, null),
                new StreamEvent.FinishEvent(FinishReason.STOP, null));
    }

    @Test
    void duplicateFinishAndContentAfterFinishAreInvalid() {
        var stop = new StreamEvent.FinishEvent(FinishReason.STOP, null);
        for (StreamEvent extra : List.of(stop, new StreamEvent.ContentDelta("late"))) {
            var events = LlmAdapter.normalizeTurn(reactor.core.publisher.Flux.just(
                    new StreamEvent.ContentDelta("visible"), stop, extra)).collectList().block();
            assertThat(events).hasSize(2);
            assertThat(events.getFirst()).isEqualTo(new StreamEvent.ContentDelta("visible"));
            assertThat(events.getLast()).isInstanceOfSatisfying(StreamEvent.FinishEvent.class,
                    finish -> assertThat(finish.reason()).isEqualTo(FinishReason.ERROR));
        }
    }

    @Test
    void unknownFinishCannotAuthorizeGoogleFunctionCalls() {
        var events = read(new GoogleAdapter(new ObjectMapper()),
                "{\"candidates\":[{\"content\":{\"parts\":[{\"functionCall\":{\"name\":\"lookup\",\"args\":{}}}]},\"finishReason\":\"UNKNOWN\"}]}");
        var calls = new ToolCallAccumulator(10);
        events.forEach(calls::observe);
        assertThat(calls.hasToolCalls()).isFalse();
        assertThat(calls.finishReason()).isEqualTo(FinishReason.ERROR);
    }

    @Test
    void cumulativeUsageAndTrailingUsageAreEmittedOnceBeforeFinish() {
        var events = read(new OpenAiAdapter(new ObjectMapper()),
                "{\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":2}}",
                "{\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}",
                "{\"choices\":[],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5,\"prompt_tokens_details\":{\"cached_tokens\":4}}}",
                "[DONE]");
        assertThat(events).containsExactly(new StreamEvent.UsageReport(10, 5, null, 4, null),
                new StreamEvent.FinishEvent(FinishReason.STOP, null));
    }

    @Test
    void missingTransportMarkerAndConflictingFinishInvalidateToolTurn() {
        String call = "{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call\",\"function\":{\"name\":\"lookup\",\"arguments\":\"{}\"}}]},\"finish_reason\":\"tool_calls\"}]}";
        for (String[] frames : List.of(new String[]{call}, new String[]{call,
                "{\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}", "[DONE]"},
                new String[]{call, "{broken", "[DONE]"})) {
            var calls = new ToolCallAccumulator(10);
            var events = read(new OpenAiAdapter(new ObjectMapper()), frames);
            events.forEach(calls::observe);
            assertThat(calls.hasToolCalls()).isFalse();
            assertThat(calls.finishReason()).isEqualTo(FinishReason.ERROR);
        }
    }

    @Test
    void optionalUsageAddsAcrossTurnsAndPreservesUnknownFields() {
        var response = new ResponseAccumulator();
        response.observe(new StreamEvent.UsageReport(10, 5, 2, 3, null));
        response.observe(new StreamEvent.FinishEvent(FinishReason.TOOL_CALL, null));
        response.observe(new StreamEvent.UsageReport(20, 7, 4, 5, null));
        response.observe(new StreamEvent.FinishEvent(FinishReason.STOP, null));
        assertThat(response.getUsageReport()).isEqualTo(new StreamEvent.UsageReport(30, 12, 6, 8, null));
    }

    @Test
    void missingCallsAndReplayPreserveKnownLowerBounds() {
        var accumulator = new ResponseAccumulator();
        var first = new StreamEvent.UsageReport(5000, 300, null, 10, null, 0);
        var second = new StreamEvent.UsageReport(null, 800, 90, null, 0, 1);
        var last = new StreamEvent.UsageReport(8000, 1000, 0, 100, 0, 2);
        for (var report : List.of(first, second, second, first, last)) accumulator.observe(report);
        assertThat(accumulator.getUsageReport()).isEqualTo(new StreamEvent.UsageReport(13000, 2100, 90, 110, 0));
        assertThat(accumulator.complete(ResponseAccumulator.Counter.INPUT)).isFalse();
        assertThat(accumulator.complete(ResponseAccumulator.Counter.CACHE_READ)).isFalse();
        assertThat(accumulator.complete(ResponseAccumulator.Counter.OUTPUT)).isTrue();
        assertThat(accumulator.getOutputTokens()).isEqualTo(2100);
        accumulator.observe(new StreamEvent.UsageReport(null, null, null, null, null, 3));
        assertThat(accumulator.getOutputTokens()).isNull();
        assertThat(accumulator.getUsageReport().outputTokens()).isEqualTo(2100);
    }

    @Test
    void partialProviderFramesRemainPartialOnTheWire() throws Exception {
        var json = new ObjectMapper();
        for (var adapter : adapters()) {
            var events = switch (adapter.providerType()) {
                case ANTHROPIC -> read(adapter,
                        "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"},\"usage\":{\"output_tokens\":7}}",
                        "{\"type\":\"message_stop\"}");
                case GOOGLE -> read(adapter,
                        "{\"candidates\":[{\"finishReason\":\"STOP\"}],\"usageMetadata\":{\"candidatesTokenCount\":5,\"thoughtsTokenCount\":2}}");
                default -> read(adapter, "{\"usage\":{\"completion_tokens\":7}}",
                        "{\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}",
                        "{\"usage\":{\"completion_tokens\":7}}", "[DONE]");
            };
            var turn = LlmAdapter.normalizeCall(reactor.core.publisher.Flux.fromIterable(events), 1)
                    .collectList().block();
            assertThat(turn).hasSize(2);
            var wire = json.readTree(new SseEventSerializer(json).serialize(turn.getFirst(), "id", "model", 0));
            assertThat(wire.get("usage_call").asInt()).isOne();
            assertThat(wire.get("usage").has("prompt_tokens")).isFalse();
            assertThat(wire.get("usage").get("completion_tokens").asInt()).isEqualTo(7);
            assertThat(turn.getLast()).isEqualTo(new StreamEvent.FinishEvent(FinishReason.STOP, null));
        }
    }

    private List<LlmAdapter> adapters() {
        var json = new ObjectMapper();
        return List.of(new OpenAiAdapter(json), new LocalAdapter(json),
                new AnthropicAdapter(json), new GoogleAdapter(json));
    }

    @Test
    void emptyAndMalformedStreamsCannotCompleteSuccessfully() {
        for (var adapter : adapters()) {
            for (String wire : List.of("", "data: {broken\n\n", "data: {\"error\":{\"message\":\"secret\"}}\n\n")) {
                var events = adapter.translateStream(null, new ByteArrayInputStream(
                        wire.getBytes(StandardCharsets.UTF_8))).collectList().block();
                assertThat(events).last().isInstanceOfSatisfying(StreamEvent.FinishEvent.class,
                        finish -> {
                            assertThat(finish.reason()).isEqualTo(FinishReason.ERROR);
                            assertThat(finish.errorDetail()).doesNotContain("secret");
                        });
            }
        }
    }

    @Test
    void cacheAndThoughtCountsAreIncludedOnceAcrossPartialSnapshots() {
        var claude = read(new AnthropicAdapter(new ObjectMapper()),
                "{\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":10,\"cache_read_input_tokens\":25}}}",
                "{\"type\":\"message_delta\",\"usage\":{\"cache_read_input_tokens\":25,\"cache_creation_input_tokens\":5}}",
                "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"},\"usage\":{\"output_tokens\":4}}",
                "{\"type\":\"message_stop\"}");
        assertThat(claude).containsExactly(new StreamEvent.UsageReport(40, 4, null, 25, 5),
                new StreamEvent.FinishEvent(FinishReason.STOP, null));
        var google = read(new GoogleAdapter(new ObjectMapper()),
                "{\"usageMetadata\":{\"promptTokenCount\":20,\"cachedContentTokenCount\":10,\"thoughtsTokenCount\":6}}",
                "{\"candidates\":[{\"finishReason\":\"STOP\"}],\"usageMetadata\":{\"candidatesTokenCount\":3}}",
                "{\"usageMetadata\":{\"thoughtsTokenCount\":6,\"candidatesTokenCount\":3}}");
        assertThat(google).containsExactly(new StreamEvent.UsageReport(20, 9, 6, 10, null),
                new StreamEvent.FinishEvent(FinishReason.STOP, null));
    }

    @Test
    void omittedCountsStayUnknownAndExplicitZeroIsPreserved() {
        var events = read(new OpenAiAdapter(new ObjectMapper()),
                "{\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}",
                "{\"choices\":[],\"usage\":{\"completion_tokens\":0}}", "[DONE]");
        assertThat(events).containsExactly(new StreamEvent.UsageReport(null, 0, null, null, null),
                new StreamEvent.FinishEvent(FinishReason.STOP, null));
    }
}
