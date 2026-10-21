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

public record MessageVersionResponse(
        String id,
        String content,
        int versionNumber,
        Instant editedAt
) {
    public static MessageVersionResponse from(MessageVersion version) {
        return new MessageVersionResponse(
                version.getId(),
                version.getContent(),
                version.getVersionNumber(),
                version.getEditedAt());
    }
}
