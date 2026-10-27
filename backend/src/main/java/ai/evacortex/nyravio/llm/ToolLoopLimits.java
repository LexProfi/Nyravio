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
 * Explicit per-invocation limits for the tool loop. When provided
 * to {@link ToolLoopOrchestrator#execute}, these override the
 * global {@link ToolExecutionProperties} defaults.
 *
 * @param maxIterations       maximum number of tool-loop iterations
 * @param maxCallsPerResponse maximum tool calls accepted per model response
 * @param perCallTimeoutSeconds timeout for each individual tool dispatch
 * @param wallClockTimeoutSeconds overall wall-clock budget for the loop
 */
public record ToolLoopLimits(
        int maxIterations,
        int maxCallsPerResponse,
        long perCallTimeoutSeconds,
        long wallClockTimeoutSeconds
) {
    public ToolLoopLimits {
        if (maxIterations <= 0) {
            throw new IllegalArgumentException(
                    "maxIterations must be positive");
        }
        if (maxCallsPerResponse <= 0) {
            throw new IllegalArgumentException(
                    "maxCallsPerResponse must be positive");
        }
        if (perCallTimeoutSeconds <= 0) {
            throw new IllegalArgumentException(
                    "perCallTimeoutSeconds must be positive");
        }
        if (wallClockTimeoutSeconds <= 0) {
            throw new IllegalArgumentException(
                    "wallClockTimeoutSeconds must be positive");
        }
    }
}
