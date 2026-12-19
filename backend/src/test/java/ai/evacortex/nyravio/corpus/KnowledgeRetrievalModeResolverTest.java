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
package ai.evacortex.nyravio.corpus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.admin.AdminConfigEntry;
import ai.evacortex.nyravio.admin.AdminConfigRepository;
import ai.evacortex.nyravio.model.ModelRepository;
import ai.evacortex.nyravio.model.RegisteredModel;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class KnowledgeRetrievalModeResolverTest {

    private static final String TENANT = "tenant-1";
    private static final String MODEL = "gpt-4";

    @Mock private AdminConfigRepository adminConfigRepository;
    @Mock private ModelRepository modelRepository;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private KnowledgeRetrievalModeResolver resolver;

    @BeforeEach
    void setUp() {
        KnowledgeRetrievalProperties props = new KnowledgeRetrievalProperties(
                KnowledgeRetrievalMode.AUTOMATIC, 5, 0.3, 3, 3, null, 0);
        resolver = new KnowledgeRetrievalModeResolver(
                props, adminConfigRepository, modelRepository, objectMapper);
    }

    @Test
    void perModelExplicitModeWins() {
        RegisteredModel model = createModelWithCapabilities(
                "{\"knowledgeRetrievalMode\":\"BOTH\"}");
        when(modelRepository
                .findByIdAndTenantId("resolved", TENANT))
                .thenReturn(Optional.of(model));

        assertThat(resolver.resolve(TENANT, MODEL, "resolved"))
                .isEqualTo(KnowledgeRetrievalMode.BOTH);
    }

    @Test
    void perModelDisableWins() {
        RegisteredModel model = createModelWithCapabilities(
                "{\"retrievalDisabled\":true}");
        when(modelRepository
                .findByIdAndTenantId("resolved", TENANT))
                .thenReturn(Optional.of(model));

        assertThat(resolver.resolve(TENANT, MODEL, "resolved"))
                .isEqualTo(KnowledgeRetrievalMode.OFF);
    }

    @Test
    void perModelExplicitModeTakesPrecedenceOverDisable() {
        RegisteredModel model = createModelWithCapabilities(
                "{\"retrievalDisabled\":true,\"knowledgeRetrievalMode\":\"TOOL\"}");
        when(modelRepository
                .findByIdAndTenantId("resolved", TENANT))
                .thenReturn(Optional.of(model));

        assertThat(resolver.resolve(TENANT, MODEL, "resolved"))
                .isEqualTo(KnowledgeRetrievalMode.TOOL);
    }

    @Test
    void perTenantConfigUsedWhenNoModelOverride() {
        setupTenantMode("BOTH");

        assertThat(resolver.resolve(TENANT, MODEL))
                .isEqualTo(KnowledgeRetrievalMode.BOTH);
    }

    @Test
    void tenantConfigJsonFormat() {
        AdminConfigEntry entry = new AdminConfigEntry(TENANT,
                KnowledgeRetrievalModeResolver.ADMIN_CONFIG_KEY);
        entry.setConfigValue("{\"mode\":\"tool\"}");
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, KnowledgeRetrievalModeResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        assertThat(resolver.resolve(TENANT, MODEL))
                .isEqualTo(KnowledgeRetrievalMode.TOOL);
    }

    @Test
    void defaultWhenNoOverride() {
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, KnowledgeRetrievalModeResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.empty());

        assertThat(resolver.resolve(TENANT, MODEL))
                .isEqualTo(KnowledgeRetrievalMode.AUTOMATIC);
    }

    @Test
    void invalidModeIgnored_fallsToDefault() {
        AdminConfigEntry entry = new AdminConfigEntry(TENANT,
                KnowledgeRetrievalModeResolver.ADMIN_CONFIG_KEY);
        entry.setConfigValue("NONEXISTENT_MODE");
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, KnowledgeRetrievalModeResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        assertThat(resolver.resolve(TENANT, MODEL))
                .isNull();
    }

    @Test
    void nullTenantId_returnsDefault() {
        assertThat(resolver.resolve(null, MODEL))
                .isNull();
    }

    @Test
    void nullModelIdentifier_skipsModelCheck() {
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, KnowledgeRetrievalModeResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.empty());

        assertThat(resolver.resolve(TENANT, null))
                .isEqualTo(KnowledgeRetrievalMode.AUTOMATIC);
    }

    @Test
    void caseInsensitiveModeMatching() {
        setupTenantMode("both");

        assertThat(resolver.resolve(TENANT, MODEL))
                .isEqualTo(KnowledgeRetrievalMode.BOTH);
    }

    @Test
    void perModelEmptyCapabilities_fallsThrough() {
        RegisteredModel model = createModelWithCapabilities(null);
        when(modelRepository
                .findByIdAndTenantId("resolved", TENANT))
                .thenReturn(Optional.of(model));
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, KnowledgeRetrievalModeResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.empty());

        assertThat(resolver.resolve(TENANT, MODEL, "resolved"))
                .isEqualTo(KnowledgeRetrievalMode.AUTOMATIC);
    }

    @Test
    void perModelCapabilitiesFromManagementUiUseTenantRetrievalMode() {
        RegisteredModel model = createModelWithCapabilities(
                "TEXT_INPUT,TEXT_OUTPUT,STREAMING,FUNCTION_CALLING");
        when(modelRepository.findByIdAndTenantId("resolved", TENANT))
                .thenReturn(Optional.of(model));
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, KnowledgeRetrievalModeResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.empty());

        assertThat(resolver.resolve(TENANT, MODEL, "resolved"))
                .isEqualTo(KnowledgeRetrievalMode.AUTOMATIC);
    }

    @Test
    void perModelInvalidJson_fallsThrough() {
        RegisteredModel model = createModelWithCapabilities("not-json");
        when(modelRepository
                .findByIdAndTenantId("resolved", TENANT))
                .thenReturn(Optional.of(model));

        assertThat(resolver.resolve(TENANT, MODEL, "resolved"))
                .isNull();
    }

    @Test
    void modelRepositoryException_fallsThrough() {
        when(modelRepository
                .findByIdAndTenantId("resolved", TENANT))
                .thenThrow(new RuntimeException("db error"));

        assertThat(resolver.resolve(TENANT, MODEL, "resolved"))
                .isNull();
    }

    @Test
    void tenantConfigException_fallsToDefault() {
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, KnowledgeRetrievalModeResolver.ADMIN_CONFIG_KEY))
                .thenThrow(new RuntimeException("db error"));

        assertThat(resolver.resolve(TENANT, MODEL))
                .isNull();
    }

    @Test
    void perModelTool_overridesTenantBoth() {
        RegisteredModel model = createModelWithCapabilities(
                "{\"knowledgeRetrievalMode\":\"TOOL\"}");
        when(modelRepository
                .findByIdAndTenantId("resolved", TENANT))
                .thenReturn(Optional.of(model));

        assertThat(resolver.resolve(TENANT, MODEL, "resolved"))
                .isEqualTo(KnowledgeRetrievalMode.TOOL);
    }

    @Test
    void missingResolvedIdentityFailsClosedWhenTenantUsesRegisteredModels() {
        when(modelRepository.existsByTenantIdAndDeletedFalse(TENANT)).thenReturn(true);
        assertThat(resolver.resolve(TENANT, MODEL, null)).isNull();
        org.mockito.Mockito.verifyNoInteractions(adminConfigRepository);
    }

    @Test
    void includesToolMode_toolAndBothReturnTrue() {
        assertThat(KnowledgeRetrievalMode.TOOL.includesToolMode()).isTrue();
        assertThat(KnowledgeRetrievalMode.BOTH.includesToolMode()).isTrue();
    }

    @Test
    void includesToolMode_automaticAndOffReturnFalse() {
        assertThat(KnowledgeRetrievalMode.AUTOMATIC.includesToolMode()).isFalse();
        assertThat(KnowledgeRetrievalMode.OFF.includesToolMode()).isFalse();
    }

    private RegisteredModel createModelWithCapabilities(String capabilitiesJson) {
        RegisteredModel model = new RegisteredModel(
                TENANT, "owner", "GPT-4", MODEL);
        model.setCapabilities(capabilitiesJson);
        return model;
    }

    private void setupTenantMode(String mode) {
        AdminConfigEntry entry = new AdminConfigEntry(TENANT,
                KnowledgeRetrievalModeResolver.ADMIN_CONFIG_KEY);
        entry.setConfigValue(mode);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, KnowledgeRetrievalModeResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));
    }
}
