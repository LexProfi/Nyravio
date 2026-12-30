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
package ai.evacortex.nyravio.admin;

import java.time.Instant;
import tools.jackson.databind.JsonNode;

/**
 * Read-only projection of an {@link AdminConfigEntry} returned from the
 * admin configuration REST API. The raw JSON value is parsed before
 * serialisation so clients receive a structured object rather than an
 * escaped string.
 */
public record AdminConfigResponse(
        String configKey,
        JsonNode value,
        String description,
        String updatedBy,
        Instant updatedAt,
        String version
) {

    @com.fasterxml.jackson.annotation.JsonProperty("moduleState")
    public String moduleState() {
        return "personal-memory".equals(configKey) && value != null
                ? ai.evacortex.nyravio.memory.MemoryModuleConfigResolver.parseConfig(value).configState().name() : null;
    }

    public static AdminConfigResponse from(AdminConfigEntry entry, JsonNode parsedValue) {
        return new AdminConfigResponse(
                entry.getConfigKey(),
                parsedValue,
                entry.getDescription(),
                entry.getUpdatedBy(),
                entry.getUpdatedAt(),
                entry.getRevision() == null ? "absent" : entry.getRevision()
        );
    }
}
