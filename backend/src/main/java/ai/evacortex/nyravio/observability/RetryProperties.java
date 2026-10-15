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

@ConfigurationProperties(prefix = "nyravio.retry")
public record RetryProperties(
        int maxAttempts,
        long initialBackoffMillis,
        double jitterFraction) {

    static final int DEFAULT_MAX_ATTEMPTS = 2;
    static final long DEFAULT_INITIAL_BACKOFF_MILLIS = 500;
    static final double DEFAULT_JITTER_FRACTION = 0.25;

    public RetryProperties {
        if (maxAttempts <= 0) {
            maxAttempts = DEFAULT_MAX_ATTEMPTS;
        }
        if (initialBackoffMillis <= 0) {
            initialBackoffMillis = DEFAULT_INITIAL_BACKOFF_MILLIS;
        }
        if (jitterFraction < 0.0 || jitterFraction > 1.0) {
            jitterFraction = DEFAULT_JITTER_FRACTION;
        }
    }
}
