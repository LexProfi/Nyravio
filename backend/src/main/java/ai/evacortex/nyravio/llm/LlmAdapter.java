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

import java.io.InputStream;
import java.util.Map;
import reactor.core.publisher.Flux;

public interface LlmAdapter {

    ProviderType providerType();

    String translateRequest(ChatCompletionRequest request, ProviderRoute route);

    String resolveEndpoint(ProviderRoute route, ChatCompletionRequest request);

    Flux<StreamEvent> translateStream(ProviderRoute route,
                                      InputStream responseStream);

    static int toolIndex(tools.jackson.databind.JsonNode frame) {
        var index = frame.get("index");
        if (index == null || !index.isIntegralNumber() || !index.canConvertToInt() || index.asInt() < 0) {
            throw new IllegalArgumentException("Invalid tool-call index");
        }
        return index.asInt();
    }

    static String toolString(tools.jackson.databind.JsonNode frame, String field) {
        var value = frame.get(field);
        if (value == null) return null;
        if (!value.isString()) throw new IllegalArgumentException("Invalid tool-call field");
        return value.asString();
    }

    /** Normalize one provider turn, retaining usage after the provider's finish frame. */
    static Flux<StreamEvent> normalizeTurn(Flux<StreamEvent> source) {
        return normalizeTurn(source, java.util.function.UnaryOperator.identity());
    }

    /** Convert provider-specific counters once, after merging partial cumulative frames. */
    static Flux<StreamEvent> normalizeTurn(Flux<StreamEvent> source,
            java.util.function.UnaryOperator<StreamEvent.UsageReport> totals) {
        return normalizeTurn(source, totals, null);
    }

    /** Only the outer provider call has an index. Missing measurements still close that call. */
    static Flux<StreamEvent> normalizeCall(Flux<StreamEvent> source, int index) {
        return normalizeTurn(source.contextWrite(context -> {
            if (!context.hasKey(StreamEvent.UsageProgress.class)) return context;
            ResponseAccumulator live = context.getOrDefault(ResponseAccumulator.class, null);
            if (live != null) live.beginCall(index);
            return context.put(StreamEvent.UsageProgress.class, index);
        }),
                java.util.function.UnaryOperator.identity(), index);
    }

    private static Flux<StreamEvent> normalizeTurn(Flux<StreamEvent> source,
            java.util.function.UnaryOperator<StreamEvent.UsageReport> totals, Integer index) {
        return Flux.deferContextual(context -> {
            Integer active = context.getOrDefault(StreamEvent.UsageProgress.class, -1);
            class Turn {
                StreamEvent.FinishEvent finish;
                StreamEvent.UsageReport usage;
                boolean invalid;
                boolean forwardedProgress;
                long lastEmission;

                Integer maximum(Integer previous, Integer next) {
                    if (previous == null) return next;
                    if (next == null) return previous;
                    return Math.max(previous, next);
                }

                void usage(StreamEvent.UsageReport next) {
                    if (next.inputTokens() != null && next.inputTokens() < 0
                            || next.outputTokens() != null && next.outputTokens() < 0
                            || next.reasoningTokens() != null && next.reasoningTokens() < 0
                            || next.cacheReadTokens() != null && next.cacheReadTokens() < 0
                            || next.cacheWriteTokens() != null && next.cacheWriteTokens() < 0) {
                        invalid = true;
                        return;
                    }
                    usage = usage == null ? next : new StreamEvent.UsageReport(
                            maximum(usage.inputTokens(), next.inputTokens()),
                            maximum(usage.outputTokens(), next.outputTokens()),
                            maximum(usage.reasoningTokens(), next.reasoningTokens()),
                            maximum(usage.cacheReadTokens(), next.cacheReadTokens()),
                            maximum(usage.cacheWriteTokens(), next.cacheWriteTokens()));
                }
            }
            Turn turn = new Turn();
            Flux<StreamEvent> content = source.<StreamEvent>handle((event, sink) -> {
                if (event instanceof StreamEvent.UsageReport usage) {
                    var prior = turn.usage;
                    turn.usage(usage);
                    if (index == null && active >= 0 && !turn.forwardedProgress && !turn.invalid
                            && !turn.usage.equals(prior)) {
                        var report = totals.apply(turn.usage).forCall(active);
                        ResponseAccumulator live = context.getOrDefault(ResponseAccumulator.class, null);
                        if (live != null) live.measure(report);
                        // Keep every measurement locally, but throttle cumulative updates to the UI.
                        boolean gained = gainsMeasurement(prior, turn.usage);
                        long now = System.nanoTime();
                        if (turn.finish == null && (gained || now - turn.lastEmission >= 1_000_000_000L)) {
                            turn.lastEmission = now;
                            sink.next(new StreamEvent.UsageProgress(report, gained));
                        }
                    }
                } else if (event instanceof StreamEvent.UsageProgress) {
                    turn.forwardedProgress = true;
                    sink.next(event);
                } else if (event instanceof StreamEvent.FinishEvent finish) {
                    if (turn.finish != null || finish.reason() == null) turn.invalid = true;
                    turn.finish = finish;
                } else if (turn.finish != null) {
                    turn.invalid = true;
                } else {
                    sink.next(event);
                }
            });
            return content.concatWith(Flux.defer(() -> {
                StreamEvent.FinishEvent terminal = turn.invalid || turn.finish == null
                        ? new StreamEvent.FinishEvent(FinishReason.ERROR, "Invalid or incomplete provider response")
                        : turn.finish;
                var usage = turn.usage == null ? null : totals.apply(turn.usage);
                if (index == null) return usage == null ? Flux.just(terminal) : Flux.just(usage, terminal);
                return Flux.just(usage == null
                        ? new StreamEvent.UsageReport(null, null, null, null, null, index)
                        : usage.forCall(index), terminal);
            }));
        });
    }

    private static boolean gainsMeasurement(StreamEvent.UsageReport prior, StreamEvent.UsageReport next) {
        return next.inputTokens() != null && (prior == null || prior.inputTokens() == null)
                || next.outputTokens() != null && (prior == null || prior.outputTokens() == null)
                || next.reasoningTokens() != null && (prior == null || prior.reasoningTokens() == null)
                || next.cacheReadTokens() != null && (prior == null || prior.cacheReadTokens() == null)
                || next.cacheWriteTokens() != null && (prior == null || prior.cacheWriteTokens() == null);
    }

    default Map<String, String> defaultHeaders() {
        return Map.of();
    }
}
