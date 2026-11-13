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
import ai.evacortex.nyravio.corpus.ChunkingConfigResolver.ResolvedChunkingConfig;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
class ChunkingConfigResolverTest {

    private static final String TENANT_ID = "tenant-1";

    @Mock private AdminConfigRepository adminConfigRepository;

    private ChunkingConfigResolver resolver;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = JsonMapper.builder().build();
        IngestionProperties defaults = new IngestionProperties(
                5000, 10000, 12000, 15000, 10, 30, 3, 3, 2000,
                1500, 200, "sentences", 60, "auto", false, 10);
        resolver = new ChunkingConfigResolver(adminConfigRepository, objectMapper, defaults);
    }

    @Test
    void noTenantConfig_returnsDefaults() {
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT_ID, ChunkingConfigResolver.CONFIG_KEY))
                .thenReturn(Optional.empty());

        ResolvedChunkingConfig config = resolver.resolve(TENANT_ID);

        assertThat(config.strategy()).isEqualTo(ChunkingStrategy.SENTENCES);
        assertThat(config.chunkSize()).isEqualTo(1500);
        assertThat(config.chunkOverlap()).isEqualTo(200);
    }

    @Test
    void tenantConfig_overridesStrategy() {
        AdminConfigEntry entry = new AdminConfigEntry(TENANT_ID,
                ChunkingConfigResolver.CONFIG_KEY);
        entry.setConfigValue("{\"strategy\": \"fixed_window\", \"chunkSize\": 1000}");
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT_ID, ChunkingConfigResolver.CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        ResolvedChunkingConfig config = resolver.resolve(TENANT_ID);

        assertThat(config.strategy()).isEqualTo(ChunkingStrategy.FIXED_WINDOW);
        assertThat(config.chunkSize()).isEqualTo(1000);
        assertThat(config.chunkOverlap()).isEqualTo(200); // not overridden
    }

    @Test
    void tenantConfig_overridesOverlap() {
        AdminConfigEntry entry = new AdminConfigEntry(TENANT_ID,
                ChunkingConfigResolver.CONFIG_KEY);
        entry.setConfigValue("{\"chunkOverlap\": 50}");
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT_ID, ChunkingConfigResolver.CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        ResolvedChunkingConfig config = resolver.resolve(TENANT_ID);

        assertThat(config.strategy()).isEqualTo(ChunkingStrategy.SENTENCES);
        assertThat(config.chunkSize()).isEqualTo(1500);
        assertThat(config.chunkOverlap()).isEqualTo(50);
    }

    @Test
    void invalidJson_fallsBackToDefaults() {
        AdminConfigEntry entry = new AdminConfigEntry(TENANT_ID,
                ChunkingConfigResolver.CONFIG_KEY);
        entry.setConfigValue("not valid json {{{");
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT_ID, ChunkingConfigResolver.CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        ResolvedChunkingConfig config = resolver.resolve(TENANT_ID);

        assertThat(config.strategy()).isEqualTo(ChunkingStrategy.SENTENCES);
        assertThat(config.chunkSize()).isEqualTo(1500);
    }

    @Test
    void unknownStrategy_fallsBackToSentences() {
        AdminConfigEntry entry = new AdminConfigEntry(TENANT_ID,
                ChunkingConfigResolver.CONFIG_KEY);
        entry.setConfigValue("{\"strategy\": \"unknown_strategy\"}");
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT_ID, ChunkingConfigResolver.CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        ResolvedChunkingConfig config = resolver.resolve(TENANT_ID);

        assertThat(config.strategy()).isEqualTo(ChunkingStrategy.SENTENCES);
    }

    @Test
    void negativeChunkSize_usesDefault() {
        AdminConfigEntry entry = new AdminConfigEntry(TENANT_ID,
                ChunkingConfigResolver.CONFIG_KEY);
        entry.setConfigValue("{\"chunkSize\": -100}");
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT_ID, ChunkingConfigResolver.CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        ResolvedChunkingConfig config = resolver.resolve(TENANT_ID);

        assertThat(config.chunkSize()).isEqualTo(1500);
    }

    @Test
    void parseStrategy_handlesVariousFormats() {
        assertThat(ChunkingConfigResolver.parseStrategy("sentences"))
                .isEqualTo(ChunkingStrategy.SENTENCES);
        assertThat(ChunkingConfigResolver.parseStrategy("SENTENCES"))
                .isEqualTo(ChunkingStrategy.SENTENCES);
        assertThat(ChunkingConfigResolver.parseStrategy("paragraphs"))
                .isEqualTo(ChunkingStrategy.PARAGRAPHS);
        assertThat(ChunkingConfigResolver.parseStrategy("fixed-window"))
                .isEqualTo(ChunkingStrategy.FIXED_WINDOW);
        assertThat(ChunkingConfigResolver.parseStrategy("fixed_window"))
                .isEqualTo(ChunkingStrategy.FIXED_WINDOW);
        assertThat(ChunkingConfigResolver.parseStrategy("FIXED WINDOW"))
                .isEqualTo(ChunkingStrategy.FIXED_WINDOW);
        assertThat(ChunkingConfigResolver.parseStrategy(null))
                .isEqualTo(ChunkingStrategy.SENTENCES);
        assertThat(ChunkingConfigResolver.parseStrategy(""))
                .isEqualTo(ChunkingStrategy.SENTENCES);
    }

    @Test
    void overlapEqualToChunkSize_isClamped() {
        AdminConfigEntry entry = new AdminConfigEntry(TENANT_ID, ChunkingConfigResolver.CONFIG_KEY);
        entry.setConfigValue("{\"chunkSize\": 500, \"chunkOverlap\": 500}");
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT_ID, ChunkingConfigResolver.CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        ResolvedChunkingConfig config = resolver.resolve(TENANT_ID);
        assertThat(config.chunkOverlap()).isEqualTo(499);
        assertThat(config.chunkSize()).isEqualTo(500);
    }

    @Test
    void overlapGreaterThanChunkSize_isClamped() {
        AdminConfigEntry entry = new AdminConfigEntry(TENANT_ID, ChunkingConfigResolver.CONFIG_KEY);
        entry.setConfigValue("{\"chunkSize\": 500, \"chunkOverlap\": 1000}");
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT_ID, ChunkingConfigResolver.CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        ResolvedChunkingConfig config = resolver.resolve(TENANT_ID);
        assertThat(config.chunkOverlap()).isEqualTo(499);
    }

    @Test
    void chunkerFor_returnsCorrectInstance() {
        assertThat(ChunkingConfigResolver.chunkerFor(ChunkingStrategy.SENTENCES))
                .isSameAs(SentenceChunker.INSTANCE);
        assertThat(ChunkingConfigResolver.chunkerFor(ChunkingStrategy.PARAGRAPHS))
                .isSameAs(ParagraphChunker.INSTANCE);
        assertThat(ChunkingConfigResolver.chunkerFor(ChunkingStrategy.FIXED_WINDOW))
                .isSameAs(FixedWindowChunker.INSTANCE);
    }
}
