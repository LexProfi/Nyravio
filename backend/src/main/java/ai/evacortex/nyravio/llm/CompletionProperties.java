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

@ConfigurationProperties(prefix = "nyravio.completion")
public record CompletionProperties(
        int defaultConnectTimeoutSeconds,
        int defaultReadTimeoutSeconds,
        long maxStreamingResponseBytes,
        int maxHistoryMessages,
        int maxBranchLoad,
        int maxGenerationSeconds
) {
    public CompletionProperties(int connect, int read, long bytes, int history, int branch) {
        this(connect, read, bytes, history, branch, 0);
    }

    @ConstructorBinding
    public CompletionProperties {
        if (maxGenerationSeconds <= 0) maxGenerationSeconds = 540;
        if (defaultConnectTimeoutSeconds <= 0) defaultConnectTimeoutSeconds = 5;
        if (defaultReadTimeoutSeconds <= 0) defaultReadTimeoutSeconds = 120;
        if (maxStreamingResponseBytes <= 0) maxStreamingResponseBytes = 50_000_000L;
        if (maxHistoryMessages <= 0) maxHistoryMessages = 1000;
        if (maxBranchLoad <= 0) maxBranchLoad = 5000;
    }
}
