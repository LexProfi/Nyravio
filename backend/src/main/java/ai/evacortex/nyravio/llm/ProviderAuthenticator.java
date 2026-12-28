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

import java.net.http.HttpRequest;
import org.springframework.stereotype.Service;

@Service
public class ProviderAuthenticator {

    private static final String AUTHORIZATION = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final String CUSTOM_API_KEY_HEADER = "X-Api-Key";
    private static final String TENANT_HEADER = "X-Tenant-Id";
    private static final String CORRELATION_HEADER = "X-Correlation-Id";

    private final ProviderSecrets bindings;
    private final ai.evacortex.nyravio.secret.SecretResolutionService secrets;

    public ProviderAuthenticator() {
        this(new ProviderSecrets(java.util.List.of()), null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ProviderAuthenticator(ProviderSecrets bindings, ai.evacortex.nyravio.secret.SecretResolutionService secrets) {
        this.bindings = bindings;
        this.secrets = secrets;
    }

    public void apply(HttpRequest.Builder builder,
                      ProviderConnection connection,
                      String tenantId,
                      String correlationId) {
        if (connection.managedCredential()) {
            try {
                var binding = bindings.require(tenantId, connection);
                var target = builder.copy().build().uri();
                var base = java.net.URI.create(connection.baseUrl());
                if (!target.getScheme().equals(base.getScheme()) || !target.getRawAuthority().equals(base.getRawAuthority())
                        || !target.normalize().equals(target) || !target.getPath().startsWith(base.getPath())) {
                    throw new IllegalArgumentException();
                }
                String credential = secrets.resolve(binding.reference());
                if (credential.chars().anyMatch(c -> c < 33 || c > 126)) throw new IllegalArgumentException();
                applyAuth(builder, connection.withCredential(credential));
            } catch (RuntimeException failure) {
                // Resolution errors can contain operator paths or header values.
                throw new IllegalStateException("Managed provider credential unavailable");
            }
        } else {
            applyAuth(builder, connection);
        }
        if (tenantId != null) {
            builder.header(TENANT_HEADER, tenantId);
        }
        if (correlationId != null) {
            builder.header(CORRELATION_HEADER, correlationId);
        }
    }

    private void applyAuth(HttpRequest.Builder builder,
                           ProviderConnection connection) {
        switch (effectiveStrategy(connection)) {
            case BEARER_TOKEN, CLOUD_KEY_VERSIONED ->
                    builder.header(AUTHORIZATION,
                            BEARER_PREFIX + connection.credential());
            case CUSTOM_HEADER ->
                    builder.header(GoogleAdapter.nativeEndpoint(connection)
                            ? "x-goog-api-key" : CUSTOM_API_KEY_HEADER,
                            connection.credential());
            case MCP_OAUTH -> throw new IllegalArgumentException(
                    "MCP OAuth cannot be used for LLM provider routing");
            case NONE -> { }
        }
    }

    private static AuthStrategy effectiveStrategy(ProviderConnection connection) {
        if (connection.providerType() == ProviderType.ANTHROPIC
                && connection.authStrategy() == AuthStrategy.BEARER_TOKEN) {
            return AuthStrategy.CUSTOM_HEADER;
        }
        return connection.authStrategy();
    }
}
