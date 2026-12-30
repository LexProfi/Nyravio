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
package ai.evacortex.nyravio.chat;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "nyravio.chat")
public record ChatProperties(
        int maxReactionsPerMessage,
        int maxFeedbackCommentLength,
        int maxEditContentLength,
        int maxBatchSize,
        @org.springframework.boot.context.properties.bind.DefaultValue("true") boolean shareEnabled,
        int sharedRateLimitMaxRequests,
        int sharedRateLimitWindowSeconds,
        int maxExportMessages
) {

    static final int DEFAULT_MAX_REACTIONS = 20;
    static final int DEFAULT_MAX_FEEDBACK_COMMENT = 2000;
    static final int DEFAULT_MAX_EDIT_CONTENT = 100_000;
    static final int DEFAULT_MAX_BATCH_SIZE = 50;

    public ChatProperties {
        if (maxReactionsPerMessage <= 0) {
            maxReactionsPerMessage = DEFAULT_MAX_REACTIONS;
        }
        if (maxFeedbackCommentLength <= 0) {
            maxFeedbackCommentLength = DEFAULT_MAX_FEEDBACK_COMMENT;
        }
        if (maxEditContentLength <= 0) {
            maxEditContentLength = DEFAULT_MAX_EDIT_CONTENT;
        }
        if (maxBatchSize <= 0) {
            maxBatchSize = DEFAULT_MAX_BATCH_SIZE;
        }
        if (sharedRateLimitMaxRequests <= 0) {
            sharedRateLimitMaxRequests = 60;
        }
        if (sharedRateLimitWindowSeconds <= 0) {
            sharedRateLimitWindowSeconds = 60;
        }
        if (maxExportMessages <= 0) {
            maxExportMessages = 10_000;
        }
    }
}
