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
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.admin.AdminConfigEntry;
import ai.evacortex.nyravio.admin.AdminConfigRepository;
import ai.evacortex.nyravio.startup.ExternalServiceUrlProperties;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class EmbeddingAdapterResolverTest {

    private static final String TENANT_ID = "test-tenant";

    @Mock private AdminConfigRepository adminConfigRepository;

    private EmbeddingAdapterResolver resolver;

    @BeforeEach
    void setUp() {
        ExternalServiceUrlProperties serviceUrls =
                new ExternalServiceUrlProperties(null, null, null,
                        "http://embedding:8080", null);
        EmbeddingProperties props = new EmbeddingProperties(
                1536, "text-embedding-3-small", 60, 2, 100, 300);
        resolver = new EmbeddingAdapterResolver(
                adminConfigRepository, serviceUrls, props, new ObjectMapper());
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
                new ExternalServiceUrlProperties(null, null, null, null, null);
        EmbeddingProperties props = new EmbeddingProperties(
                1536, "text-embedding-3-small", 60, 2, 100, 300);
        EmbeddingAdapterResolver noUrlResolver = new EmbeddingAdapterResolver(
                adminConfigRepository, noUrls, props, new ObjectMapper());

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
                new ExternalServiceUrlProperties(null, null, null, null, null);
        EmbeddingProperties props = new EmbeddingProperties(
                1536, "text-embedding-3-small", 60, 2, 100, 300);
        EmbeddingAdapterResolver noUrlResolver = new EmbeddingAdapterResolver(
                adminConfigRepository, noUrls, props, new ObjectMapper());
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
    void invalidJsonConfig_fallsBackToSystemUrl() {
        AdminConfigEntry entry = new AdminConfigEntry(TENANT_ID,
                EmbeddingAdapterResolver.CONFIG_KEY);
        entry.setConfigValue("{invalid json");
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT_ID, EmbeddingAdapterResolver.CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        Optional<EmbeddingAdapter> adapter = resolver.resolve(TENANT_ID);
        assertThat(adapter).isPresent();
    }

    @Test
    void dimensions_returnsConfiguredValue() {
        assertThat(resolver.dimensions()).isEqualTo(1536);
    }

    @Nested
    class IsBlockedUrl {

        @Test
        void blocksLocalhost() {
            assertThat(EmbeddingAdapterResolver.isBlockedUrl("http://localhost:8080/embed")).isTrue();
        }

        @Test
        void blocksIpv6Loopback() {
            assertThat(EmbeddingAdapterResolver.isBlockedUrl("http://[::1]:8080/embed")).isTrue();
        }

        @Test
        void blocksLoopback127() {
            assertThat(EmbeddingAdapterResolver.isBlockedUrl("http://127.0.0.1:8080/embed")).isTrue();
        }

        @Test
        void blocksAllZeros() {
            assertThat(EmbeddingAdapterResolver.isBlockedUrl("http://0.0.0.0:8080/embed")).isTrue();
        }

        @Test
        void blocks10Network() {
            assertThat(EmbeddingAdapterResolver.isBlockedUrl("http://10.0.0.5:8080/embed")).isTrue();
        }

        @Test
        void blocks172PrivateRange() {
            assertThat(EmbeddingAdapterResolver.isBlockedUrl("http://172.16.0.1:8080/embed")).isTrue();
            assertThat(EmbeddingAdapterResolver.isBlockedUrl("http://172.31.255.255/embed")).isTrue();
        }

        @Test
        void allows172OutsidePrivateRange() {
            assertThat(EmbeddingAdapterResolver.isBlockedUrl("http://172.15.0.1/embed")).isFalse();
            assertThat(EmbeddingAdapterResolver.isBlockedUrl("http://172.32.0.1/embed")).isFalse();
        }

        @Test
        void blocks192_168() {
            assertThat(EmbeddingAdapterResolver.isBlockedUrl("http://192.168.1.1/embed")).isTrue();
        }

        @Test
        void blocksAwsMetadata() {
            assertThat(EmbeddingAdapterResolver.isBlockedUrl("http://169.254.169.254/latest/meta-data")).isTrue();
        }

        @Test
        void blocksGoogleMetadata() {
            assertThat(EmbeddingAdapterResolver.isBlockedUrl("http://metadata.google.internal/computeMetadata")).isTrue();
        }

        @Test
        void blocksLinkLocal() {
            assertThat(EmbeddingAdapterResolver.isBlockedUrl("http://169.254.1.1/something")).isTrue();
        }

        @Test
        void blocksFileScheme() {
            assertThat(EmbeddingAdapterResolver.isBlockedUrl("file:///etc/passwd")).isTrue();
        }

        @Test
        void blocksMalformedUri() {
            assertThat(EmbeddingAdapterResolver.isBlockedUrl("not a url at all")).isTrue();
        }

        @Test
        void allowsExternalUrl() {
            assertThat(EmbeddingAdapterResolver.isBlockedUrl("https://api.openai.com/v1/embeddings")).isFalse();
        }
    }
}
