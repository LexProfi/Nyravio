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
package ai.evacortex.nyravio.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.admin.AdminConfigService;
import ai.evacortex.nyravio.admin.ConfigResult;
import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.ThreadRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@ExtendWith(MockitoExtension.class)
class MemoryModuleConfigResolverTest {

    @Mock private AdminConfigService adminConfigService;

    private MemoryModuleConfigResolver resolver;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        resolver = new MemoryModuleConfigResolver(adminConfigService);
    }

    @ParameterizedTest
    @CsvSource({"missing,true", "true,true", "false,false"})
    void validInjectionFlagControlsOnlyAutomaticRecall(String flag, boolean recall) {
        var node = objectMapper.createObjectNode();
        if (!flag.equals("missing")) node.put("autoInjectionEnabled", Boolean.parseBoolean(flag));
        when(adminConfigService.readSafe(MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(new ConfigResult.Loaded<>(node));
        var threads = org.mockito.Mockito.mock(ThreadRepository.class);
        var chat = org.mockito.Mockito.mock(ChatThread.class);
        when(chat.isMemoryExtractionEnabled()).thenReturn(true);
        when(threads.findByIdAndTenantId("chat", "tenant")).thenReturn(Optional.of(chat));
        var policy = new MemoryOperationPolicy(resolver, threads);

        assertThat(policy.checkAutoRecall("tenant", "chat").allowed()).isEqualTo(recall);
        assertThat(policy.checkToolRecall("tenant", "chat").allowed()).isTrue();
        assertThat(policy.checkAutoExtraction("tenant", "chat").allowed()).isTrue();
        assertThat(policy.checkManualCreate("tenant").allowed()).isTrue();
        assertThat(policy.checkImport("tenant").allowed()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"false\"", "0", "null", "{}", "[]"})
    void invalidInjectionFlagAloneSuspendsMemory(String value) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("memoryModuleEnabled", true);
        node.put("toolExposureEnabled", true);
        node.put("perConversationMemoryExtractionDefault", true);
        node.set("autoInjectionEnabled", objectMapper.readTree(value));
        when(adminConfigService.readSafe(MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(new ConfigResult.Loaded<>(node));

        assertThat(resolver.resolve().configState()).isEqualTo(MemoryModuleConfig.ConfigState.SUSPENDED);
    }

    @Test
    void resolveReturnsDefaultsWhenAbsent() {
        when(adminConfigService.readSafe(
                MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(new ConfigResult.Absent<>());

        MemoryModuleConfig config = resolver.resolve();

        assertThat(config.enabled()).isTrue();
        assertThat(config.autoInjectionEnabled()).isTrue();
        assertThat(config.toolExposureEnabled()).isTrue();
        assertThat(config.maxFactsPerUser()).isEqualTo(500);
        assertThat(config.topK()).isEqualTo(10);
        assertThat(config.minRelevanceScore()).isEqualTo(0.0);
        assertThat(config.perConversationDefault()).isTrue();
        assertThat(config.memoryToolInstruction()).isNotBlank();
        assertThat(config.userProfileOpeningLine())
                .isEqualTo("Known facts about the current user:");
        assertThat(config.userProfileTrailingLine()).isEmpty();
    }

    @Test
    void resolveExplicitlyDisabledShortCircuits() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("memoryModuleEnabled", false);
        node.put("maxFactsPerUser", 200);
        node.put("topKRetrieval", 5);

        when(adminConfigService.readSafe(
                MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(new ConfigResult.Loaded<>(node));

        MemoryModuleConfig config = resolver.resolve();

        assertThat(config.enabled()).isFalse();
        assertThat(config.configState())
                .isEqualTo(MemoryModuleConfig.ConfigState.EXPLICITLY_DISABLED);
    }

    @Test
    void resolveOverridesFromActiveConfig() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("autoInjectionEnabled", false);
        node.put("toolExposureEnabled", false);
        node.put("maxFactsPerUser", 200);
        node.put("topKRetrieval", 5);
        node.put("minRelevanceScore", 0.3);
        node.put("perConversationMemoryExtractionDefault", false);
        node.put("memoryToolInstruction", "Custom instruction");
        node.put("userProfileOpeningLine", "User profile:");
        node.put("userProfileTrailingLine", "End.");

        when(adminConfigService.readSafe(
                MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(new ConfigResult.Loaded<>(node));

        MemoryModuleConfig config = resolver.resolve();

        assertThat(config.enabled()).isTrue();
        assertThat(config.autoInjectionEnabled()).isFalse();
        assertThat(config.toolExposureEnabled()).isFalse();
        assertThat(config.maxFactsPerUser()).isEqualTo(200);
        assertThat(config.topK()).isEqualTo(5);
        assertThat(config.minRelevanceScore()).isEqualTo(0.3);
        assertThat(config.perConversationDefault()).isFalse();
        assertThat(config.memoryToolInstruction())
                .isEqualTo("Custom instruction");
        assertThat(config.userProfileOpeningLine())
                .isEqualTo("User profile:");
        assertThat(config.userProfileTrailingLine())
                .isEqualTo("End.");
    }

    @Test
    void resolvePartialOverrideKeepsDefaults() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("topKRetrieval", 3);

        when(adminConfigService.readSafe(
                MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(new ConfigResult.Loaded<>(node));

        MemoryModuleConfig config = resolver.resolve();

        assertThat(config.enabled()).isTrue();
        assertThat(config.topK()).isEqualTo(3);
        assertThat(config.maxFactsPerUser()).isEqualTo(500);
    }

    @Test
    void resolveFailsClosedOnUnavailable() {
        when(adminConfigService.readSafe(
                MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(new ConfigResult.Unavailable<>(
                        "configuration store unavailable"));

        MemoryModuleConfig config = resolver.resolve();

        assertThat(config).isEqualTo(MemoryModuleConfigResolver.SUSPENDED);
        assertThat(config.enabled()).isFalse();
        assertThat(config.toolExposureEnabled()).isFalse();
        assertThat(config.maxFactsPerUser()).isZero();
    }

    @Test
    void resolveFailsClosedOnMalformedConfig() {
        when(adminConfigService.readSafe(
                MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(new ConfigResult.Unavailable<>(
                        "malformed stored configuration"));

        MemoryModuleConfig config = resolver.resolve();

        assertThat(config).isEqualTo(MemoryModuleConfigResolver.SUSPENDED);
    }

    @Test
    void resolveFailsClosedOnNegativeMaxFactsPerUser() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("maxFactsPerUser", -1);

        when(adminConfigService.readSafe(
                MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(new ConfigResult.Loaded<>(node));

        MemoryModuleConfig config = resolver.resolve();

        assertThat(config.maxFactsPerUser()).isZero();
    }

    @Test
    void resolveFailsClosedOnZeroMaxFactsPerUser() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("maxFactsPerUser", 0);

        when(adminConfigService.readSafe(
                MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(new ConfigResult.Loaded<>(node));

        MemoryModuleConfig config = resolver.resolve();

        assertThat(config.maxFactsPerUser()).isZero();
    }

    @Test
    void malformedBooleanSafetyFieldFailsClosed() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("memoryModuleEnabled", "yes");
        node.put("toolExposureEnabled", 1);
        node.put("autoInjectionEnabled", "yes");

        when(adminConfigService.readSafe(
                MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(new ConfigResult.Loaded<>(node));

        MemoryModuleConfig config = resolver.resolve();

        // All controlling booleans: present but non-boolean → false
        assertThat(config.enabled()).isFalse();
        assertThat(config.toolExposureEnabled()).isFalse();
        assertThat(config.autoInjectionEnabled()).isFalse();
    }

    @Test
    void malformedIntSafetyFieldSuspendsModule() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("maxFactsPerUser", "unlimited");

        when(adminConfigService.readSafe(
                MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(new ConfigResult.Loaded<>(node));

        MemoryModuleConfig config = resolver.resolve();

        // Safety-critical int: mistyped → SUSPENDED
        assertThat(config.configState())
                .isEqualTo(MemoryModuleConfig.ConfigState.SUSPENDED);
        assertThat(config.maxFactsPerUser()).isZero();
        assertThat(config.enabled()).isFalse();
    }

    @Test
    void malformedPerConversationDefaultFailsClosed() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("perConversationMemoryExtractionDefault", "yes");

        when(adminConfigService.readSafe(
                MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(new ConfigResult.Loaded<>(node));

        MemoryModuleConfig config = resolver.resolve();

        assertThat(config.perConversationDefault()).isFalse();
    }

    @Test
    void resolveFailsClosedOnArrayConfig() {
        when(adminConfigService.readSafe(
                MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(new ConfigResult.Loaded<>(
                        objectMapper.createArrayNode().add("bad")));

        MemoryModuleConfig config = resolver.resolve();

        assertThat(config).isEqualTo(MemoryModuleConfigResolver.SUSPENDED);
    }

    @Test
    void resolveFailsClosedOnTransactionException() {
        when(adminConfigService.readSafe(
                MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenThrow(new RuntimeException("transaction failed"));

        MemoryModuleConfig config = resolver.resolve();

        assertThat(config).isEqualTo(MemoryModuleConfigResolver.SUSPENDED);
    }
}
