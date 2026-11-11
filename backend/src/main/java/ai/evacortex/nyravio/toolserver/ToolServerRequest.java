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
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

public record ToolServerRequest(
        @NotBlank @Size(max = 100) String displayName,
        @NotNull ToolServerProtocol protocol,
        @NotBlank @Size(max = 2048) String endpoint,
        AuthStrategy authStrategy,
        @Size(max = 4096) String authCredential,
        @Size(max = 255) String authHeaderName,
        boolean enabled,
        @Size(max = 500) String description,
        WriteActionDefault writeActionDefault,
        List<String> accessGroups
) {

    public ToolServerRequest {
        if (authStrategy == null) {
            authStrategy = AuthStrategy.NONE;
        }
        if (writeActionDefault == null) {
            writeActionDefault = WriteActionDefault.REQUIRE_CONFIRMATION;
        }
        if (accessGroups == null) {
            accessGroups = List.of();
        }
    }
}
