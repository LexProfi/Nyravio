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

import java.util.Optional;

public interface PipelineStage {

    int priority();

    ChatCompletionRequest preDispatch(ChatCompletionRequest request,
                                      ProviderRoute route);

    /**
     * Stage classification that determines failure semantics.
     *
     * <p>Override this to declare the stage's error-handling contract:
     * <ul>
     *   <li>{@link StageCategory#OPTIONAL} — default; failure is logged, pipeline continues.</li>
     *   <li>{@link StageCategory#REQUIRED} — failure stops the pipeline.</li>
     *   <li>{@link StageCategory#SAFETY} — failure stops the pipeline; an empty
     *       {@code perChunk} result aborts the stream entirely.</li>
     *   <li>{@link StageCategory#TRANSFORM} — pure transformation; failure continues.</li>
     * </ul>
     */
    default StageCategory category() {
        // Backward-compatible: stages that override required() still work.
        return required() ? StageCategory.REQUIRED : StageCategory.OPTIONAL;
    }

    /** @deprecated Use {@link #category()} instead. Retained for backward compatibility. */
    @Deprecated(forRemoval = true)
    default boolean required() { return false; }

    /** Final validation before each provider dispatch, including tool continuations. */
    default ChatCompletionRequest beforeModelDispatch(ChatCompletionRequest request,
                                                     ProviderRoute route) { return request; }

    default Optional<StreamEvent> perChunk(StreamEvent event) {
        return Optional.of(event);
    }
}
