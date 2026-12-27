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

import ai.evacortex.nyravio.tenant.TenantContext;
import java.net.URI;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Only the deployment operator can bind a server secret to a specific outbound connection. */
@ConfigurationProperties("nyravio.provider-secrets")
public record ProviderSecrets(List<Binding> bindings) {
    public record Binding(String tenantId, Integer connectionIndex, ProviderType providerType,
                          String baseUrl, AuthStrategy authStrategy, String reference) {
        @Override public String toString() {
            return "Provider secret binding [redacted]";
        }
    }

    Binding require(String tenant, ProviderConnection connection) {
        var base = URI.create(connection.baseUrl());
        if (bindings != null && TenantContext.require().equals(tenant)
                && connection.credential() == null
                && (connection.customHeaders() == null || connection.customHeaders().isEmpty())
                && connection.authStrategy() != AuthStrategy.NONE && connection.authStrategy() != AuthStrategy.MCP_OAUTH
                && base.getHost() != null && base.getUserInfo() == null && base.getQuery() == null && base.getFragment() == null
                && ("https".equals(base.getScheme()) || connection.providerType() == ProviderType.LOCAL
                    && "http".equals(base.getScheme()))) {
            var matches = bindings.stream().filter(b -> tenant.equals(b.tenantId())
                    && Integer.valueOf(connection.connectionIndex()).equals(b.connectionIndex())).toList();
            if (matches.size() == 1) {
                var b = matches.getFirst();
                if (connection.baseUrl().equals(b.baseUrl()) && connection.providerType() == b.providerType()
                        && connection.authStrategy() == b.authStrategy() && b.reference() != null
                        && (b.reference().startsWith("file:/") || b.reference().matches("env:[A-Za-z_][A-Za-z0-9_]*"))) {
                    return b;
                }
            }
        }
        throw new IllegalArgumentException("No matching operator credential binding");
    }
}
