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

public record ReactionResponse(
        String id,
        String emoji,
        String userId,
        Instant createdAt
) {
    public static ReactionResponse from(MessageReaction reaction) {
        return new ReactionResponse(
                reaction.getId(),
                reaction.getEmoji(),
                reaction.getUserId(),
                reaction.getCreatedAt());
    }
}
