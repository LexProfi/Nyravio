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

/**
 * Identity context for tool dispatch. Carries all required identities
 * explicitly so that async dispatch never falls back to thread-local
 * defaults (spec §3.5: refuse if any required identity is missing).
 */
public record ToolDispatchContext(
        String tenantId,
        String userId,
        String projectId,
        String correlationId,
        String conversationId
) {
    public ToolDispatchContext {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException(
                    "Tenant identity is required for tool dispatch");
        }
    }
}
