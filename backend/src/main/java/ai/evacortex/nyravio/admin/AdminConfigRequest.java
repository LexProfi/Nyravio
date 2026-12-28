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

import jakarta.validation.constraints.NotNull;
import tools.jackson.databind.JsonNode;

/**
 * Inbound payload for writing a configuration entry. The {@code value}
 * is deep-merged with the existing entry (if any) — fields not present
 * in the incoming object are preserved.
 */
public record AdminConfigRequest(
        @NotNull JsonNode value,
        String description,
        String expectedVersion
) {}
