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

import java.time.Instant;

public record FeedbackResponse(
        String id,
        FeedbackRating rating,
        String comment,
        String userId,
        Instant createdAt,
        Instant updatedAt
) {
    public static FeedbackResponse from(MessageFeedback feedback) {
        return new FeedbackResponse(
                feedback.getId(),
                feedback.getRating(),
                feedback.getComment(),
                feedback.getUserId(),
                feedback.getCreatedAt(),
                feedback.getUpdatedAt());
    }
}
