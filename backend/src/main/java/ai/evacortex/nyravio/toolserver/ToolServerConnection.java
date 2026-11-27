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

import java.time.Instant;
import java.util.List;

public record ToolServerConnection(
        String id,
        String displayName,
        ToolServerProtocol protocol,
        String endpoint,
        ToolServerAuth auth,
        boolean enabled,
        String description,
        WriteActionDefault writeActionDefault,
        List<String> accessGroups,
        Instant createdAt,
        Instant updatedAt,
        String lastModifiedBy,
        HealthStatus healthStatus,
        Instant lastHealthCheck,
        int credentialVersion
) {

    public ToolServerConnection(
            String id, String displayName, ToolServerProtocol protocol,
            String endpoint, ToolServerAuth auth, boolean enabled,
            String description, WriteActionDefault writeActionDefault,
            List<String> accessGroups, Instant createdAt, Instant updatedAt,
            String lastModifiedBy, HealthStatus healthStatus,
            Instant lastHealthCheck) {
        this(id, displayName, protocol, endpoint, auth, enabled,
                description, writeActionDefault, accessGroups,
                createdAt, updatedAt, lastModifiedBy,
                healthStatus, lastHealthCheck, 0);
    }

    public ToolServerConnection {
        if (writeActionDefault == null) {
            writeActionDefault = WriteActionDefault.REQUIRE_CONFIRMATION;
        }
        if (accessGroups == null) {
            accessGroups = List.of();
        }
        if (healthStatus == null) {
            healthStatus = HealthStatus.UNKNOWN;
        }
    }

    @Override
    public String toString() {
        return "ToolServerConnection[id=" + id
                + ", displayName=" + displayName
                + ", protocol=" + protocol
                + ", endpoint=" + endpoint
                + ", enabled=" + enabled
                + ", healthStatus=" + healthStatus + "]";
    }
}
