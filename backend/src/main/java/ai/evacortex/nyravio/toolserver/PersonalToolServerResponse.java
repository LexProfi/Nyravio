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
package ai.evacortex.nyravio.toolserver;

import ai.evacortex.nyravio.llm.AuthStrategy;
import java.time.Instant;

public record PersonalToolServerResponse(
        String id,
        String displayName,
        ToolServerProtocol protocol,
        String endpoint,
        AuthStrategy authStrategy,
        String authCredentialRedacted,
        String authHeaderName,
        boolean enabled,
        String description,
        Instant createdAt,
        Instant updatedAt
) {

    public static PersonalToolServerResponse from(
            PersonalToolServer server) {
        return new PersonalToolServerResponse(
                server.getId(),
                server.getDisplayName(),
                server.getProtocol(),
                server.getEndpoint(),
                server.getAuthStrategy(),
                redactCredential(server.getAuthCredential()),
                server.getAuthHeaderName(),
                server.isEnabled(),
                server.getDescription(),
                server.getCreatedAt(),
                server.getUpdatedAt());
    }

    private static String redactCredential(String credential) {
        if (credential == null || credential.isEmpty()) {
            return null;
        }
        if (credential.length() <= 4) {
            return "***";
        }
        return "***" + credential.substring(
                credential.length() - 4);
    }
}
