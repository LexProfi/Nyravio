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
import java.util.List;

public record ToolServerResponse(
        String id,
        String displayName,
        ToolServerProtocol protocol,
        String endpoint,
        AuthStrategy authStrategy,
        String authCredentialRedacted,
        String authHeaderName,
        boolean enabled,
        String description,
        WriteActionDefault writeActionDefault,
        List<String> accessGroups,
        Instant createdAt,
        Instant updatedAt,
        String lastModifiedBy,
        HealthStatus healthStatus,
        Instant lastHealthCheck
) {

    public static ToolServerResponse from(ToolServerConnection conn) {
        ToolServerAuth auth = conn.auth();
        AuthStrategy strategy = auth != null ? auth.strategy() : AuthStrategy.NONE;
        String redacted = redactCredential(auth != null ? auth.credential() : null);
        String headerName = auth != null ? auth.headerName() : null;

        return new ToolServerResponse(
                conn.id(),
                conn.displayName(),
                conn.protocol(),
                conn.endpoint(),
                strategy,
                redacted,
                headerName,
                conn.enabled(),
                conn.description(),
                conn.writeActionDefault(),
                conn.accessGroups(),
                conn.createdAt(),
                conn.updatedAt(),
                conn.lastModifiedBy(),
                conn.healthStatus(),
                conn.lastHealthCheck());
    }

    private static String redactCredential(String credential) {
        if (credential == null || credential.isEmpty()) {
            return null;
        }
        // Never reveal token suffixes, even to an administrator: four
        // characters may be sufficient to identify or correlate a token.
        return "***";
    }
}
