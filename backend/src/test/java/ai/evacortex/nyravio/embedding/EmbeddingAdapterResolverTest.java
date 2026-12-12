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
package ai.evacortex.nyravio.embedding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.admin.AdminConfigEntry;
import ai.evacortex.nyravio.admin.AdminConfigRepository;
import ai.evacortex.nyravio.net.OutboundEndpointValidator;
import ai.evacortex.nyravio.net.SsrfSafeTransport;
import ai.evacortex.nyravio.startup.ExternalServiceUrlProperties;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class EmbeddingAdapterResolverTest {

    private static final String TENANT_ID = "test-tenant";

    @Mock private AdminConfigRepository adminConfigRepository;
    @Mock private SsrfSafeTransport transport;

    @Mock private OutboundEndpointValidator endpointValidator;
    @Mock private java.util.concurrent.ScheduledExecutorService deadlineScheduler;

    private EmbeddingAdapterResolver resolver;

    @BeforeEach
    void setUp() {
        lenient().when(endpointValidator.validate(anyString(), anyBoolean()))
                .thenAnswer(invocation -> java.net.URI.create(invocation.getArgument(0)));
        ExternalServiceUrlProperties serviceUrls =
                new ExternalServiceUrlProperties(null, null, null,
                        "http://embedding:8080", null, true);
        EmbeddingProperties props = new EmbeddingProperties(
                1536, "text-embedding-3-small", 60, 2, 100, 300);
        resolver = new EmbeddingAdapterResolver(
                adminConfigRepository, serviceUrls, props, new ObjectMapper(),
                endpointValidator, transport, deadlineScheduler);
    }

    @Test
    void resolves_systemWideUrl_whenNoTenantOverride() {
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT_ID, EmbeddingAdapterResolver.CONFIG_KEY))
                .thenReturn(Optional.empty());

        Optional<EmbeddingAdapter> adapter = resolver.resolve(TENANT_ID);
        assertThat(adapter).isPresent();
    }

    @Test
    void resolves_perTenantUrl_whenOverrideExists() {
        AdminConfigEntry entry = new AdminConfigEntry(TENANT_ID,
                EmbeddingAdapterResolver.CONFIG_KEY);
        entry.setConfigValue("{\"url\": \"http://custom-embedding:8080\"}");
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT_ID, EmbeddingAdapterResolver.CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        Optional<EmbeddingAdapter> adapter = resolver.resolve(TENANT_ID);
        assertThat(adapter).isPresent();
    }

    @Test
    void returnsEmpty_whenNoUrlConfigured() {
        ExternalServiceUrlProperties noUrls =
                new ExternalServiceUrlProperties(null, null, null, null, null, false);
        EmbeddingProperties props = new EmbeddingProperties(
                1536, "text-embedding-3-small", 60, 2, 100, 300);
        EmbeddingAdapterResolver noUrlResolver = new EmbeddingAdapterResolver(
                adminConfigRepository, noUrls, props, new ObjectMapper(),
                endpointValidator, transport, deadlineScheduler);

        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT_ID, EmbeddingAdapterResolver.CONFIG_KEY))
                .thenReturn(Optional.empty());

        Optional<EmbeddingAdapter> adapter = noUrlResolver.resolve(TENANT_ID);
        assertThat(adapter).isEmpty();
    }

    @Test
    void isConfigured_trueWhenSystemUrlSet() {
        assertThat(resolver.isConfigured()).isTrue();
    }

    @Test
    void isConfigured_falseWhenSystemUrlMissing() {
        ExternalServiceUrlProperties noUrls =
                new ExternalServiceUrlProperties(null, null, null, null, null, false);
        EmbeddingProperties props = new EmbeddingProperties(
                1536, "text-embedding-3-small", 60, 2, 100, 300);
        EmbeddingAdapterResolver noUrlResolver = new EmbeddingAdapterResolver(
                adminConfigRepository, noUrls, props, new ObjectMapper(),
                endpointValidator, transport, deadlineScheduler);
        assertThat(noUrlResolver.isConfigured()).isFalse();
    }

    @Test
    void cachesAdapterPerUrl() {
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT_ID, EmbeddingAdapterResolver.CONFIG_KEY))
                .thenReturn(Optional.empty());

        Optional<EmbeddingAdapter> first = resolver.resolve(TENANT_ID);
        Optional<EmbeddingAdapter> second = resolver.resolve(TENANT_ID);
        assertThat(first).isPresent();
        assertThat(second).isPresent();
        assertThat(first.get()).isSameAs(second.get());
    }

    @Test
    void perTenantOverride_plainUrl() {
        AdminConfigEntry entry = new AdminConfigEntry(TENANT_ID,
                EmbeddingAdapterResolver.CONFIG_KEY);
        entry.setConfigValue("http://plain-url:8080");
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT_ID, EmbeddingAdapterResolver.CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        Optional<EmbeddingAdapter> adapter = resolver.resolve(TENANT_ID);
        assertThat(adapter).isPresent();
    }

    @Test
    void invalidJsonConfigDoesNotSilentlySelectAnotherEncoder() {
        AdminConfigEntry entry = new AdminConfigEntry(TENANT_ID,
                EmbeddingAdapterResolver.CONFIG_KEY);
        entry.setConfigValue("{invalid json");
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT_ID, EmbeddingAdapterResolver.CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> resolver.resolve(TENANT_ID))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void tenantRevisionAndDimensionsDefineSpaceWhileEndpointOnlyChangesReuseIdentity() {
        var entry = new AdminConfigEntry(TENANT_ID, EmbeddingAdapterResolver.CONFIG_KEY);
        when(adminConfigRepository.findByTenantIdAndConfigKey(TENANT_ID, EmbeddingAdapterResolver.CONFIG_KEY))
                .thenReturn(Optional.of(entry));
        entry.setConfigValue("""
                {"url":"https://encoder.example.test","model":"custom","dimensions":1536,"spaceRevision":"rev-1"}
                """);
        var first = resolver.resolve(TENANT_ID).orElseThrow();
        assertThat(first.compatibilityKey()).isNotBlank();
        assertThat(resolver.resolve(TENANT_ID).orElseThrow()).isSameAs(first);

        entry.setConfigValue("""
                {"url":"https://replacement.example.test","model":"custom","dimensions":1536,"spaceRevision":"rev-1"}
                """);
        var moved = resolver.resolve(TENANT_ID).orElseThrow();
        assertThat(moved).isNotSameAs(first);
        assertThat(moved.compatibilityKey()).isEqualTo(first.compatibilityKey());

        entry.setConfigValue("""
                {"url":"https://replacement.example.test","model":"custom","dimensions":1536,"spaceRevision":"rev-2"}
                """);
        var upgraded = resolver.resolve(TENANT_ID).orElseThrow();
        assertThat(upgraded).isNotSameAs(moved);
        assertThat(upgraded.compatibilityKey()).isNotEqualTo(moved.compatibilityKey());

        entry.setConfigValue("""
                {"url":"https://replacement.example.test","model":"custom","dimensions":128,"spaceRevision":"rev-2"}
                """);
        var reshaped = resolver.resolve(TENANT_ID).orElseThrow();
        assertThat(reshaped.dimensions()).isEqualTo(128);
        assertThat(reshaped.compatibilityKey()).isNotEqualTo(upgraded.compatibilityKey());

        entry.setConfigValue("https://replacement.example.test");
        assertThat(resolver.resolve(TENANT_ID).orElseThrow().compatibilityKey()).isNull();
    }

    @Test
    void dimensions_returnsConfiguredValue() {
        assertThat(resolver.dimensions()).isEqualTo(1536);
    }

}
