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
package ai.evacortex.nyravio.llm;

import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.model.ModelCapability;
import java.util.Set;

public record RequestMetadata(
        String userId,
        String projectId,
        String correlationId,
        Role role,
        @com.fasterxml.jackson.annotation.JsonIgnore Set<ModelCapability> capabilities,
        @com.fasterxml.jackson.annotation.JsonIgnore ResponseProvenance provenance
) {
    public RequestMetadata(String userId, String projectId, String correlationId, Role role,
                           Set<ModelCapability> capabilities) {
        this(userId, projectId, correlationId, role, capabilities, null);
    }

    public RequestMetadata {
        capabilities = Set.copyOf(capabilities);
    }

    public RequestMetadata(String userId, String projectId, String correlationId, Role role) {
        this(userId, projectId, correlationId, role, Set.of());
    }

    public RequestMetadata withCapabilities(Set<ModelCapability> registered) {
        return new RequestMetadata(userId, projectId, correlationId, role, registered, provenance);
    }

    public RequestMetadata(String userId, String projectId, String correlationId) {
        this(userId, projectId, correlationId, Role.USER);
    }
}
