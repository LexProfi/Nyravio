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
package ai.evacortex.nyravio.observability;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "nyravio.circuit-breaker")
public record CircuitBreakerProperties(
        int failureThreshold,
        long windowSeconds,
        long cooldownSeconds,
        long halfOpenProbeIntervalSeconds) {

    static final int DEFAULT_FAILURE_THRESHOLD = 5;
    static final long DEFAULT_WINDOW_SECONDS = 60;
    static final long DEFAULT_COOLDOWN_SECONDS = 30;
    static final long DEFAULT_HALF_OPEN_PROBE_SECONDS = 10;

    public CircuitBreakerProperties {
        if (failureThreshold <= 0) {
            failureThreshold = DEFAULT_FAILURE_THRESHOLD;
        }
        if (windowSeconds <= 0) {
            windowSeconds = DEFAULT_WINDOW_SECONDS;
        }
        if (cooldownSeconds <= 0) {
            cooldownSeconds = DEFAULT_COOLDOWN_SECONDS;
        }
        if (halfOpenProbeIntervalSeconds <= 0) {
            halfOpenProbeIntervalSeconds = DEFAULT_HALF_OPEN_PROBE_SECONDS;
        }
        if (cooldownSeconds > windowSeconds) {
            throw new IllegalArgumentException(
                    "nyravio.circuit-breaker.cooldown-seconds ("
                            + cooldownSeconds
                            + ") must not exceed window-seconds ("
                            + windowSeconds + ")");
        }
    }
}
