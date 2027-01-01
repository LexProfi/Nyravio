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

import java.util.List;
import java.util.Map;

public record ProviderConnection(
        ProviderType providerType,
        int connectionIndex,
        String baseUrl,
        String credential,
        AuthStrategy authStrategy,
        boolean enabled,
        List<String> allowedModels,
        List<String> tags,
        Map<String, String> customHeaders,
        ConnectionTimeouts timeouts,
        Boolean managedCredential,
        @jakarta.validation.constraints.Size(max = 100) String connectionName
) {
    public ProviderConnection {
        // Catalogues written before managed bindings contain only encrypted literals.
        managedCredential = Boolean.TRUE.equals(managedCredential);
    }

    public ProviderConnection(ProviderType providerType, int connectionIndex, String baseUrl,
            String credential, AuthStrategy authStrategy, boolean enabled, List<String> allowedModels,
            List<String> tags, Map<String, String> customHeaders, ConnectionTimeouts timeouts, Boolean managedCredential) {
        this(providerType, connectionIndex, baseUrl, credential, authStrategy, enabled, allowedModels,
                tags, customHeaders, timeouts, managedCredential, null);
    }

    public ProviderConnection(ProviderType providerType, int connectionIndex, String baseUrl,
            String credential, AuthStrategy authStrategy, boolean enabled, List<String> allowedModels,
            List<String> tags, Map<String, String> customHeaders, ConnectionTimeouts timeouts) {
        this(providerType, connectionIndex, baseUrl, credential, authStrategy, enabled, allowedModels,
                tags, customHeaders, timeouts, false);
    }

    boolean hasHost(String host) {
        return baseUrl != null && host.equalsIgnoreCase(java.net.URI.create(baseUrl).getHost());
    }

    public String endpoint(String path) {
        String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        for (String version : List.of("/v1", "/v1beta")) {
            if (base.endsWith(version) && path.startsWith(version + "/")) return base + path.substring(version.length());
        }
        return base + path;
    }

    public boolean allowsModel(String model) {
        if (allowedModels == null || allowedModels.isEmpty()) {
            return true;
        }
        if (model == null || model.isBlank()) {
            return true;
        }
        return allowedModels.contains(model);
    }

    /**
     * Returns a copy with a different credential value.
     */
    public ProviderConnection withCredential(String newCredential) {
        return new ProviderConnection(
                providerType, connectionIndex, baseUrl, newCredential,
                authStrategy, enabled, allowedModels, tags,
                customHeaders, timeouts, managedCredential, connectionName);
    }

    /**
     * Returns a copy with different custom header values.
     */
    public ProviderConnection withCustomHeaders(Map<String, String> newCustomHeaders) {
        return new ProviderConnection(
                providerType, connectionIndex, baseUrl, credential,
                authStrategy, enabled, allowedModels, tags,
                newCustomHeaders, timeouts, managedCredential, connectionName);
    }

    @Override
    public String toString() {
        return "ProviderConnection[providerType=" + providerType
                + ", connectionIndex=" + connectionIndex
                + ", baseUrl=" + baseUrl
                + ", credential=***"
                + ", authStrategy=" + authStrategy
                + ", enabled=" + enabled
                + "]";
    }
}
