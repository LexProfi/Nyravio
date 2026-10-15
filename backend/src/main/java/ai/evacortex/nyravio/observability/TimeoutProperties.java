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

@ConfigurationProperties(prefix = "nyravio.timeouts")
public record TimeoutProperties(
        long interactiveSeconds,
        long backgroundSeconds,
        long streamingSeconds) {

    static final long DEFAULT_INTERACTIVE_SECONDS = 10;
    static final long DEFAULT_BACKGROUND_SECONDS = 60;
    static final long DEFAULT_STREAMING_SECONDS = 120;

    public TimeoutProperties {
        if (interactiveSeconds <= 0) {
            interactiveSeconds = DEFAULT_INTERACTIVE_SECONDS;
        }
        if (backgroundSeconds <= 0) {
            backgroundSeconds = DEFAULT_BACKGROUND_SECONDS;
        }
        if (streamingSeconds <= 0) {
            streamingSeconds = DEFAULT_STREAMING_SECONDS;
        }
    }
}
