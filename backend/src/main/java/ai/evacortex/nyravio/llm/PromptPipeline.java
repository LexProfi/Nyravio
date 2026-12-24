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
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

@Service
public class PromptPipeline {

    public static final class BudgetExceeded extends IllegalArgumentException {
        public BudgetExceeded(String message) { super(message); }
    }

    private static final Logger log =
            LoggerFactory.getLogger(PromptPipeline.class);

    private final List<PipelineStage> stages;

    public PromptPipeline(List<PipelineStage> stages) {
        if (stages == null || stages.isEmpty()) {
            this.stages = List.of();
        } else {
            List<PipelineStage> sorted = new ArrayList<>(stages);
            sorted.sort(Comparator.comparingInt(PipelineStage::priority));
            this.stages = List.copyOf(sorted);
        }
        log.info("PromptPipeline initialized with {} stage(s)",
                this.stages.size());
    }

    public ChatCompletionRequest applyPreDispatch(
            ChatCompletionRequest request, ProviderRoute route) {
        ChatCompletionRequest current = request;
        for (PipelineStage stage : stages) {
            StageCategory cat = stage.category();
            try {
                ChatCompletionRequest result =
                        stage.preDispatch(current, route);
                checkInterrupted();
                if (result == null) {
                    if (cat.isFailClosed()) {
                        throw new IllegalStateException("Required pipeline stage returned null: "
                                + stage.getClass().getSimpleName());
                    }
                    log.warn("Pipeline stage {} (priority {}, {}) returned "
                                    + "null, skipping",
                            stage.getClass().getSimpleName(),
                            stage.priority(), cat);
                    continue;
                }
                current = result;
            } catch (Exception e) {
                preserveCancellation(e);
                if (e instanceof BudgetExceeded exceeded) throw exceeded;
                if (cat.isFailClosed()) {
                    if (e instanceof IllegalStateException state) {
                        throw state;
                    }
                    throw new IllegalStateException("Required pipeline stage failed: "
                            + stage.getClass().getSimpleName(), e);
                }
                log.warn("Pipeline stage {} (priority {}, {}) threw, "
                                + "skipping",
                        stage.getClass().getSimpleName(),
                        stage.priority(), cat, e);
            }
        }
        return current;
    }

    public ChatCompletionRequest validateFinalRequest(
            ChatCompletionRequest request, ProviderRoute route) {
        ChatCompletionRequest current = request;
        for (PipelineStage stage : stages) {
            StageCategory cat = stage.category();
            try {
                ChatCompletionRequest next =
                        stage.beforeModelDispatch(current, route);
                checkInterrupted();
                if (next == null) {
                    if (cat.isFailClosed()) {
                        throw new IllegalStateException(
                                "Required validation returned null: "
                                        + stage.getClass().getSimpleName());
                    }
                    log.warn("Validation stage {} (priority {}, {}) "
                                    + "returned null, skipping",
                            stage.getClass().getSimpleName(),
                            stage.priority(), cat);
                    continue;
                }
                current = next;
            } catch (Exception e) {
                preserveCancellation(e);
                if (e instanceof BudgetExceeded exceeded) throw exceeded;
                if (cat.isFailClosed()) {
                    if (e instanceof IllegalStateException state) {
                        throw state;
                    }
                    throw new IllegalStateException(
                            "Required validation stage failed: "
                                    + stage.getClass().getSimpleName(), e);
                }
                log.warn("Validation stage {} (priority {}, {}) "
                                + "threw, skipping",
                        stage.getClass().getSimpleName(),
                        stage.priority(), cat, e);
            }
        }
        return current;
    }

    public Flux<StreamEvent> wrapStream(Flux<StreamEvent> stream) {
        if (stages.isEmpty()) {
            return stream;
        }
        AtomicBoolean aborted = new AtomicBoolean(false);
        // Abort signal cancels the upstream subscription (closes provider
        // HTTP connection) when a safety/required stage triggers termination.
        Sinks.Empty<Void> abortSignal = Sinks.empty();

        return stream
                .takeUntilOther(abortSignal.asMono())
                .concatMap(event -> {
            if (aborted.get()) {
                return Flux.empty();
            }
            StreamEvent current = event;
            for (PipelineStage stage : stages) {
                StageCategory cat = stage.category();
                try {
                    Optional<StreamEvent> result =
                            stage.perChunk(current);
                    if (result.isEmpty()) {
                        if (cat == StageCategory.SAFETY) {
                            // A SAFETY stage blocking content means the
                            // stream must not continue — already-sent SSE
                            // fragments cannot be recalled.
                            log.warn("Safety stage {} blocked content, "
                                            + "aborting stream",
                                    stage.getClass().getSimpleName());
                            aborted.set(true);
                            abortSignal.tryEmitEmpty();
                            return Flux.just(new StreamEvent.FinishEvent(
                                    FinishReason.ERROR,
                                    "Content blocked by safety policy"));
                        }
                        return Flux.empty();
                    }
                    current = result.get();
                } catch (Exception e) {
                    preserveCancellation(e);
                    if (cat.isFailClosed()) {
                        log.error("{} pipeline stage {} perChunk "
                                        + "failed, aborting stream",
                                cat, stage.getClass().getSimpleName(), e);
                        aborted.set(true);
                        abortSignal.tryEmitEmpty();
                        return Flux.just(new StreamEvent.FinishEvent(
                                FinishReason.ERROR,
                                "Required pipeline stage failed"));
                    }
                    log.warn("Pipeline stage {} ({}) perChunk threw, "
                                    + "passing through",
                            stage.getClass().getSimpleName(), cat, e);
                }
            }
            return Flux.just(current);
        });
    }

    public static void preserveCancellation(Exception failure) {
        if (failure instanceof java.util.concurrent.CancellationException cancellation) {
            throw cancellation;
        }
        if (failure instanceof InterruptedException) {
            Thread.currentThread().interrupt();
        }
        checkInterrupted();
    }

    /**
     * Synchronous context providers and embedding adapters may wrap the caller's
     * cancellation. A local deadline can cancel an inner operation independently.
     * @return true for a local deadline, after checking for caller cancellation
     */
    public static boolean preserveContextCancellation(Exception failure) {
        checkInterrupted();
        var seen = new java.util.IdentityHashMap<Throwable, Boolean>();
        for (Throwable cause = failure; cause instanceof Exception nested
                && seen.put(cause, Boolean.TRUE) == null; cause = cause.getCause()) {
            if (cause instanceof java.util.concurrent.TimeoutException
                    || cause instanceof java.net.SocketTimeoutException
                    || cause instanceof java.net.http.HttpTimeoutException) {
                return true;
            }
            preserveCancellation(nested);
        }
        return false;
    }

    public static void checkInterrupted() {
        if (Thread.currentThread().isInterrupted()) {
            throw new java.util.concurrent.CancellationException("Pipeline execution interrupted");
        }
    }
}
