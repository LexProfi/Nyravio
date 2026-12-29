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

public record ProviderRoute(
        ProviderConnection connection,
        String tenantId,
        String correlationId,
        @com.fasterxml.jackson.annotation.JsonIgnore ProviderContinuation continuation
) {
    /** Signed native turns bind subsequent calls to the original system and tool definitions. */
    public boolean requiresStablePrefix() {
        return connection != null && connection.providerType() == ProviderType.ANTHROPIC;
    }

    /** Reserve only native content missing from the regular tool history estimate. */
    public int continuationTokens(java.util.function.ToIntFunction<CharSequence> estimate) {
        return continuation == null ? 0 : continuation.extraTokens(estimate);
    }

    public ProviderRoute(ProviderConnection connection, String tenantId, String correlationId) {
        this(connection, tenantId, correlationId, null);
    }
}
