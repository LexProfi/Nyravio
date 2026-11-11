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

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

@ConfigurationProperties(prefix = "nyravio.tool-execution")
public record ToolExecutionProperties(
        int maxCallsPerResponse,
        int maxIterations,
        long perCallTimeoutSeconds,
        long wallClockTimeoutSeconds,
        int maxConcurrentCalls,
        long maxTotalResultBytes,
        long maxCostUnits
) {
    public ToolExecutionProperties(int maxCallsPerResponse, int maxIterations,
                                   long perCallTimeoutSeconds, long wallClockTimeoutSeconds) {
        this(maxCallsPerResponse, maxIterations, perCallTimeoutSeconds,
                wallClockTimeoutSeconds, 8, 4L * 1024 * 1024, 64);
    }

    static final int DEFAULT_MAX_CALLS = 64;
    static final int DEFAULT_MAX_ITERATIONS = 10;
    static final long DEFAULT_PER_CALL_TIMEOUT = 30;
    static final long DEFAULT_WALL_CLOCK_TIMEOUT = 120;

    @ConstructorBinding
    public ToolExecutionProperties {
        if (maxCallsPerResponse <= 0) {
            maxCallsPerResponse = DEFAULT_MAX_CALLS;
        }
        if (maxIterations <= 0) {
            maxIterations = DEFAULT_MAX_ITERATIONS;
        }
        if (perCallTimeoutSeconds <= 0) {
            perCallTimeoutSeconds = DEFAULT_PER_CALL_TIMEOUT;
        }
        if (wallClockTimeoutSeconds <= 0) {
            wallClockTimeoutSeconds = DEFAULT_WALL_CLOCK_TIMEOUT;
        }
        if (maxConcurrentCalls <= 0) {
            maxConcurrentCalls = 8;
        }
        if (maxTotalResultBytes <= 0) {
            maxTotalResultBytes = 4L * 1024 * 1024;
        }
        if (maxCostUnits <= 0) {
            maxCostUnits = 64;
        }
    }
}
