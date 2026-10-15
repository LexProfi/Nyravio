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

@ConfigurationProperties(prefix = "nyravio.sse")
public record SseProperties(
        int keepAliveIntervalSeconds,
        int streamTimeoutMinutes) {

    static final int DEFAULT_KEEP_ALIVE_INTERVAL_SECONDS = 15;
    static final int DEFAULT_STREAM_TIMEOUT_MINUTES = 10;

    public SseProperties {
        if (keepAliveIntervalSeconds <= 0) {
            keepAliveIntervalSeconds = DEFAULT_KEEP_ALIVE_INTERVAL_SECONDS;
        }
        if (streamTimeoutMinutes <= 0) {
            streamTimeoutMinutes = DEFAULT_STREAM_TIMEOUT_MINUTES;
        }
    }
}
