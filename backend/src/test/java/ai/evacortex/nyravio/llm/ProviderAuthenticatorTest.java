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

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpRequest;
import org.junit.jupiter.api.Test;

class ProviderAuthenticatorTest {

    private final ProviderAuthenticator authenticator = new ProviderAuthenticator();

    @Test
    void googleApiKeyHeaderIsSpecificToTheNativeEndpoint() {
        for (String host : java.util.List.of("generativelanguage.googleapis.com", "gateway.test")) {
            var builder = baseBuilder();
            var connection = new ProviderConnection(ProviderType.GOOGLE, 0, "https://" + host,
                    "test-value", AuthStrategy.CUSTOM_HEADER, true, null, null, null, null);
            authenticator.apply(builder, connection, null, null);
            var headers = builder.build().headers();
            assertThat(headers.firstValue(host.equals("gateway.test") ? "X-Api-Key" : "x-goog-api-key"))
                    .hasValue("test-value");
            assertThat(headers.map()).hasSize(1);
        }
    }

    @Test
    void bearerTokenSetsAuthorizationHeader() {
        HttpRequest.Builder builder = baseBuilder();
        ProviderConnection connection = connection(
                AuthStrategy.BEARER_TOKEN, "sk-test-key");

        authenticator.apply(builder, connection, "tenant-1", "corr-123");

        HttpRequest request = builder.build();
        assertThat(request.headers().firstValue("Authorization"))
                .hasValue("Bearer sk-test-key");
    }

    @Test
    void customHeaderSetsXApiKeyHeader() {
        HttpRequest.Builder builder = baseBuilder();
        ProviderConnection connection = connection(
                AuthStrategy.CUSTOM_HEADER, "sk-ant-key");

        authenticator.apply(builder, connection, "tenant-1", "corr-123");

        HttpRequest request = builder.build();
        assertThat(request.headers().firstValue("X-Api-Key"))
                .hasValue("sk-ant-key");
        assertThat(request.headers().firstValue("Authorization")).isEmpty();
    }

    @Test
    void cloudKeyVersionedSetsAuthorizationHeader() {
        HttpRequest.Builder builder = baseBuilder();
        ProviderConnection connection = connection(
                AuthStrategy.CLOUD_KEY_VERSIONED, "key-123");

        authenticator.apply(builder, connection, "tenant-1", null);

        HttpRequest request = builder.build();
        assertThat(request.headers().firstValue("Authorization"))
                .hasValue("Bearer key-123");
    }

    @Test
    void noneAuthSetsNoAuthHeader() {
        HttpRequest.Builder builder = baseBuilder();
        ProviderConnection connection = connection(
                AuthStrategy.NONE, null);

        authenticator.apply(builder, connection, "tenant-1", "corr-123");

        HttpRequest request = builder.build();
        assertThat(request.headers().firstValue("Authorization")).isEmpty();
        assertThat(request.headers().firstValue("X-Api-Key")).isEmpty();
    }

    @Test
    void tenantAndCorrelationHeadersInjected() {
        HttpRequest.Builder builder = baseBuilder();
        ProviderConnection connection = connection(
                AuthStrategy.BEARER_TOKEN, "key");

        authenticator.apply(builder, connection, "my-tenant", "corr-abc");

        HttpRequest request = builder.build();
        assertThat(request.headers().firstValue("X-Tenant-Id"))
                .hasValue("my-tenant");
        assertThat(request.headers().firstValue("X-Correlation-Id"))
                .hasValue("corr-abc");
    }

    @Test
    void nullTenantAndCorrelationNotSet() {
        HttpRequest.Builder builder = baseBuilder();
        ProviderConnection connection = connection(
                AuthStrategy.NONE, null);

        authenticator.apply(builder, connection, null, null);

        HttpRequest request = builder.build();
        assertThat(request.headers().firstValue("X-Tenant-Id")).isEmpty();
        assertThat(request.headers().firstValue("X-Correlation-Id")).isEmpty();
    }

    private static HttpRequest.Builder baseBuilder() {
        return HttpRequest.newBuilder()
                .uri(URI.create("https://api.example.com/v1/chat/completions"))
                .POST(HttpRequest.BodyPublishers.ofString("{}"));
    }

    private static ProviderConnection connection(AuthStrategy strategy,
                                                  String credential) {
        return new ProviderConnection(
                ProviderType.OPENAI_COMPATIBLE, 0,
                "https://api.example.com", credential,
                strategy, true,
                null, null, null, null);
    }

    @Test
    void rejectsUnboundOrRedirectedManagedCredentialsBeforeReadingSecrets() {
        var resolver = org.mockito.Mockito.mock(ai.evacortex.nyravio.secret.SecretResolutionService.class);
        var endpoint = "https://gateway.test/v1";
        var binding = new ProviderSecrets.Binding("tenant", 7, ProviderType.OPENAI_COMPATIBLE, endpoint,
                AuthStrategy.BEARER_TOKEN, "env:PROVIDER");
        var auth = new ProviderAuthenticator(new ProviderSecrets(java.util.List.of(binding)), resolver);
        var connection = new ProviderConnection(binding.providerType(), 7, endpoint, null,
                binding.authStrategy(), true, null, null, null, null, true);
        ai.evacortex.nyravio.tenant.TenantContext.set("tenant");
        try {
            var request = HttpRequest.newBuilder(URI.create(endpoint));
            var redirected = HttpRequest.newBuilder(URI.create("https://other.test/v1"));
            for (Runnable attempt : java.util.List.<Runnable>of(
                    () -> auth.apply(redirected, connection, "tenant", null),
                    () -> auth.apply(request, connection, "other", null),
                    () -> auth.apply(request, connection.withCredential("ambiguous"), "tenant", null),
                    () -> new ProviderAuthenticator().apply(request, connection, "tenant", null))) {
                org.assertj.core.api.Assertions.assertThatThrownBy(attempt::run)
                        .hasMessage("Managed provider credential unavailable").hasNoCause();
            }
            org.mockito.Mockito.verifyNoInteractions(resolver);
        } finally {
            ai.evacortex.nyravio.tenant.TenantContext.clear();
        }
    }
}
