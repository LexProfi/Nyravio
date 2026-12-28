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

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;

/**
 * Inbound payload for creating or updating a provider connection.
 *
 * <p>On update:
 * <ul>
 *   <li>{@code credential}: {@code null} = keep existing,
 *       {@code ""} = clear, non-empty string = new value</li>
 *   <li>{@code customHeaders}: {@code null} = keep existing,
 *       non-null (including empty map) = full replacement</li>
 * </ul>
 */
public record ProviderConnectionRequest(
        @NotNull ProviderType providerType,
        @NotBlank String baseUrl,
        String credential,
        @NotNull AuthStrategy authStrategy,
        boolean enabled,
        List<String> allowedModels,
        List<String> tags,
        Map<String, String> customHeaders,
        @jakarta.validation.Valid ConnectionTimeouts timeouts,
        Boolean managedCredential,
        @jakarta.validation.constraints.Size(max = 100) String connectionName
) {
    public ProviderConnectionRequest(ProviderType providerType, String baseUrl,
            String credential, AuthStrategy authStrategy, boolean enabled, List<String> allowedModels,
            List<String> tags, Map<String, String> customHeaders, ConnectionTimeouts timeouts, Boolean managedCredential) {
        this(providerType, baseUrl, credential, authStrategy, enabled, allowedModels,
                tags, customHeaders, timeouts, managedCredential, null);
    }

    public ProviderConnectionRequest(ProviderType providerType, String baseUrl,
            String credential, AuthStrategy authStrategy, boolean enabled, List<String> allowedModels,
            List<String> tags, Map<String, String> customHeaders, ConnectionTimeouts timeouts) {
        this(providerType, baseUrl, credential, authStrategy, enabled, allowedModels,
                tags, customHeaders, timeouts, null);
    }
    @AssertTrue(message = "MCP OAuth is only supported for personal MCP tool connections")
    public boolean isSupportedProviderAuthStrategy() {
        return authStrategy != AuthStrategy.MCP_OAUTH;
    }
}
