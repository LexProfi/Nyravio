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

/**
 * Outbound projection of a {@link ProviderConnection} with the credential
 * redacted to the last 4 characters (or fully masked for short credentials).
 */
public record ProviderConnectionResponse(
        ProviderType providerType,
        int connectionIndex,
        String baseUrl,
        String credentialHint,
        AuthStrategy authStrategy,
        boolean enabled,
        List<String> allowedModels,
        List<String> tags,
        Map<String, String> customHeaders,
        ConnectionTimeouts timeouts,
        boolean managedCredential,
        String connectionName
) {

    @com.fasterxml.jackson.annotation.JsonProperty("protocolOptions")
    public List<ProtocolOption> protocolOptions() {
        return ProtocolOption.OPTIONS;
    }

    public static ProviderConnectionResponse from(ProviderConnection conn) {
        return new ProviderConnectionResponse(
                conn.providerType(),
                conn.connectionIndex(),
                conn.baseUrl(),
                conn.managedCredential() ? null : redactCredential(conn.credential()),
                conn.authStrategy(),
                conn.enabled(),
                conn.allowedModels(),
                conn.tags(),
                redactHeaders(conn.customHeaders()),
                conn.timeouts(), conn.managedCredential(), conn.connectionName()
        );
    }

    private static Map<String, String> redactHeaders(Map<String, String> headers) {
        if (headers == null || headers.isEmpty()) {
            return headers;
        }
        // LinkedHashMap.put() accepts null values, unlike Collectors.toMap()
        // which delegates to HashMap.merge() and throws NPE on null.
        Map<String, String> result = new java.util.LinkedHashMap<>();
        headers.forEach((key, value) -> result.put(key, redactCredential(value)));
        return result;
    }

    private static String redactCredential(String credential) {
        if (credential == null || credential.isBlank()) {
            return null;
        }
        if (credential.length() <= 4) {
            return "****";
        }
        return "****" + credential.substring(credential.length() - 4);
    }
}
