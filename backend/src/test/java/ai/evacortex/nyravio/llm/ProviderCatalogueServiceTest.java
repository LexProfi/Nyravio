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

import ai.evacortex.nyravio.admin.AdminConfigRepository;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class ProviderCatalogueServiceTest {

    @Autowired
    private ProviderCatalogueService catalogueService;

    @Autowired
    private AdminConfigRepository adminConfigRepository;

    @Autowired
    private ai.evacortex.nyravio.admin.AdminConfigService config;

    @Autowired
    private ai.evacortex.nyravio.admin.AdminConfigEncryption encryption;

    @Test
    void encryptedLegacyCredentialsAreNeverInterpretedAsOperatorReferences() {
        String literal = "file:/" + java.util.UUID.randomUUID();
        String encrypted = encryption.encrypt(literal);
        assertThat(encryption.isEncrypted(encrypted)).isTrue();
        var json = new tools.jackson.databind.ObjectMapper().createArrayNode();
        json.addObject().put("providerType", "LOCAL").put("connectionIndex", 0)
                .put("enabled", true).put("baseUrl", "http://localhost")
                .put("authStrategy", "BEARER_TOKEN").put("credential", encrypted);
        config.write("llm.provider.catalogue", json, "admin");

        var loaded = catalogueService.getCatalogue().getFirst();
        assertThat(loaded.managedCredential()).isFalse();
        assertThat(literal.equals(loaded.credential())).isTrue();
    }

    @BeforeEach
    void setUp() {
        TenantContext.set("test-tenant");
    }

    @AfterEach
    void tearDown() {
        catalogueService.clearCache();
        adminConfigRepository.deleteAll();
        TenantContext.clear();
    }

    @Test
    void emptyCatalogueReturnsEmptyList() {
        List<ProviderConnection> result = catalogueService.getCatalogue();
        assertThat(result).isEmpty();
    }

    @Test
    void saveAndReadCatalogueRoundTrip() {
        List<ProviderConnection> connections = List.of(
                new ProviderConnection(
                        ProviderType.OPENAI_COMPATIBLE, 0,
                        "https://api.openai.com", "sk-test-key",
                        AuthStrategy.BEARER_TOKEN, true,
                        List.of("gpt-4o", "gpt-4o-mini"),
                        List.of("primary"),
                        Map.of("X-Custom", "value"),
                        new ConnectionTimeouts(5L, 30L, 120L)),
                new ProviderConnection(
                        ProviderType.ANTHROPIC, 1,
                        "https://api.anthropic.com", "sk-ant-test",
                        AuthStrategy.CUSTOM_HEADER, true,
                        List.of("claude-sonnet-4-6"),
                        null, null, null));

        catalogueService.saveCatalogue(connections, "admin");

        List<ProviderConnection> loaded = catalogueService.getCatalogue();
        assertThat(loaded).hasSize(2);

        ProviderConnection openai = loaded.get(0);
        assertThat(openai.providerType()).isEqualTo(ProviderType.OPENAI_COMPATIBLE);
        assertThat(openai.connectionIndex()).isEqualTo(0);
        assertThat(openai.baseUrl()).isEqualTo("https://api.openai.com");
        assertThat(openai.authStrategy()).isEqualTo(AuthStrategy.BEARER_TOKEN);
        assertThat(openai.credential()).isEqualTo("sk-test-key");
        assertThat(openai.enabled()).isTrue();
        assertThat(openai.allowedModels()).containsExactly("gpt-4o", "gpt-4o-mini");
        assertThat(openai.tags()).containsExactly("primary");
        assertThat(openai.customHeaders()).containsEntry("X-Custom", "value");
        assertThat(openai.timeouts().connectSeconds()).isEqualTo(5L);

        ProviderConnection anthropic = loaded.get(1);
        assertThat(anthropic.providerType()).isEqualTo(ProviderType.ANTHROPIC);
        assertThat(anthropic.connectionIndex()).isEqualTo(1);
    }

    @Test
    void overwriteReplacesCatalogueWholesale() {
        catalogueService.saveCatalogue(List.of(
                new ProviderConnection(
                        ProviderType.OPENAI_COMPATIBLE, 0,
                        "https://api.openai.com", "key1",
                        AuthStrategy.BEARER_TOKEN, true,
                        null, null, null, null)), "admin");

        assertThat(catalogueService.getCatalogue()).hasSize(1);

        catalogueService.saveCatalogue(List.of(
                new ProviderConnection(
                        ProviderType.LOCAL, 0,
                        "http://localhost:8080", null,
                        AuthStrategy.NONE, true,
                        null, null, null, null),
                new ProviderConnection(
                        ProviderType.GOOGLE, 1,
                        "https://generativelanguage.googleapis.com", "key2",
                        AuthStrategy.CLOUD_KEY_VERSIONED, true,
                        null, null, null, null)), "admin");

        List<ProviderConnection> updated = catalogueService.getCatalogue();
        assertThat(updated).hasSize(2);
        assertThat(updated.get(0).providerType()).isEqualTo(ProviderType.LOCAL);
        assertThat(updated.get(1).providerType()).isEqualTo(ProviderType.GOOGLE);
    }

    @Test
    void tenantIsolation() {
        catalogueService.saveCatalogue(List.of(
                new ProviderConnection(
                        ProviderType.OPENAI_COMPATIBLE, 0,
                        "https://api.openai.com", "key-t1",
                        AuthStrategy.BEARER_TOKEN, true,
                        null, null, null, null)), "admin");

        TenantContext.set("other-tenant");
        assertThat(catalogueService.getCatalogue()).isEmpty();

        TenantContext.set("test-tenant");
        assertThat(catalogueService.getCatalogue()).hasSize(1);
    }

    @Test
    void findConnectionByIndexAndType() {
        catalogueService.saveCatalogue(List.of(
                new ProviderConnection(
                        ProviderType.OPENAI_COMPATIBLE, 0,
                        "https://api.openai.com", "key",
                        AuthStrategy.BEARER_TOKEN, true,
                        null, null, null, null),
                new ProviderConnection(
                        ProviderType.ANTHROPIC, 1,
                        "https://api.anthropic.com", "key2",
                        AuthStrategy.CUSTOM_HEADER, true,
                        null, null, null, null)), "admin");

        Optional<ProviderConnection> found = catalogueService.findConnection(
                1, ProviderType.ANTHROPIC);
        assertThat(found).isPresent();
        assertThat(found.get().baseUrl()).isEqualTo("https://api.anthropic.com");

        Optional<ProviderConnection> notFound = catalogueService.findConnection(
                5, ProviderType.GOOGLE);
        assertThat(notFound).isEmpty();
    }
}
