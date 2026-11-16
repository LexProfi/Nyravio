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

/**
 * Classifies pipeline stages by their failure semantics.
 *
 * <p>The category determines how the pipeline reacts when a stage throws,
 * returns null, or returns {@code Optional.empty()} during streaming.
 *
 * <ul>
 *   <li>{@link #OPTIONAL} — failure is logged and the pipeline continues.</li>
 *   <li>{@link #REQUIRED} — failure stops the pipeline with an error.</li>
 *   <li>{@link #SAFETY} — like REQUIRED, and additionally: an empty
 *       {@code perChunk} result aborts the stream (the stage determined
 *       that the content must not be forwarded to the client). Future
 *       safety stages may buffer content before forwarding.</li>
 *   <li>{@link #TRANSFORM} — pure data transformation; failure is logged
 *       and the pipeline continues (same as OPTIONAL for error handling,
 *       but semantically distinct for auditing).</li>
 * </ul>
 */
public enum StageCategory {

    /** Failure is logged and processing continues. */
    OPTIONAL,

    /** Failure stops the pipeline with an error. */
    REQUIRED,

    /**
     * Security or compliance enforcement stage.
     *
     * <p>Failure stops the pipeline. An empty {@code perChunk} result
     * aborts the stream — the stage has determined that the content
     * must not reach the client. Already-sent SSE fragments cannot
     * be recalled; callers needing full-content analysis should
     * buffer before forwarding.
     */
    SAFETY,

    /** Pure data transformation. Failure is logged and continues. */
    TRANSFORM;

    /** Returns true if this category requires fail-closed behavior. */
    public boolean isFailClosed() {
        return this == REQUIRED || this == SAFETY;
    }
}
