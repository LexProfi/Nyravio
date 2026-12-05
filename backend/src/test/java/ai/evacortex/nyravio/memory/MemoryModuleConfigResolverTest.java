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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.admin.AdminConfigEntry;
import ai.evacortex.nyravio.admin.AdminConfigRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class MemoryModuleConfigResolverTest {

    private static final String TENANT = "t1";

    private AdminConfigRepository adminConfigRepository;
    private MemoryModuleConfigResolver resolver;

    @BeforeEach
    void setUp() {
        adminConfigRepository = mock(AdminConfigRepository.class);
        resolver = new MemoryModuleConfigResolver(
                adminConfigRepository, new ObjectMapper());
    }

    @Test
    void resolveReturnsDefaultsWhenNoAdminConfig() {
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.empty());

        MemoryModuleConfig config = resolver.resolve(TENANT);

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
    void resolveReturnsSafetyClosedForNullTenant() {
        MemoryModuleConfig config = resolver.resolve(null);

        assertThat(config.enabled()).isFalse();
        assertThat(config.autoInjectionEnabled()).isFalse();
        assertThat(config.toolExposureEnabled()).isFalse();
        assertThat(config.maxFactsPerUser()).isEqualTo(0);
    }

    @Test
    void resolveOverridesFromAdminConfig() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("""
                {
                    "memoryModuleEnabled": false,
                    "autoInjectionEnabled": false,
                    "toolExposureEnabled": false,
                    "maxFactsPerUser": 200,
                    "topKRetrieval": 5,
                    "minRelevanceScore": 0.3,
                    "perConversationMemoryExtractionDefault": false,
                    "memoryToolInstruction": "Custom instruction",
                    "userProfileOpeningLine": "User profile:",
                    "userProfileTrailingLine": "End."
                }
                """);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config.enabled()).isFalse();
        assertThat(config.autoInjectionEnabled()).isFalse();
        assertThat(config.toolExposureEnabled()).isFalse();
        assertThat(config.maxFactsPerUser()).isEqualTo(200);
        assertThat(config.topK()).isEqualTo(5);
        assertThat(config.minRelevanceScore()).isEqualTo(0.3);
        assertThat(config.perConversationDefault()).isFalse();
        assertThat(config.memoryToolInstruction()).isEqualTo("Custom instruction");
        assertThat(config.userProfileOpeningLine()).isEqualTo("User profile:");
        assertThat(config.userProfileTrailingLine()).isEqualTo("End.");
    }

    @Test
    void resolvePartialOverrideKeepsDefaults() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("""
                {"topKRetrieval": 3}
                """);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config.enabled()).isTrue();
        assertThat(config.topK()).isEqualTo(3);
        assertThat(config.maxFactsPerUser()).isEqualTo(500);
    }

    @Test
    void resolve_malformedJson_returnsSafetyClosed() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("not json at all");
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config.enabled()).isFalse();
        assertThat(config.autoInjectionEnabled()).isFalse();
        assertThat(config.toolExposureEnabled()).isFalse();
        assertThat(config.maxFactsPerUser()).isEqualTo(0);
        assertThat(config.topK()).isEqualTo(10);
    }

    @Test
    void resolveWhitespaceConfigValue_returnsSafetyClosed() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("  ");
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config).isEqualTo(MemoryModuleConfigResolver.SAFETY_CLOSED);
    }

    @Test
    void resolveReturnsSafetyClosedForNegativeMaxFactsPerUser() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("""
                {"maxFactsPerUser": -1}
                """);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config.enabled()).isFalse();
        assertThat(config.maxFactsPerUser()).isEqualTo(0);
    }

    @Test
    void resolveReturnsSafetyClosedForOverflowMaxFactsPerUser() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("""
                {"maxFactsPerUser": 9999999999999}
                """);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config.enabled()).isFalse();
        assertThat(config.maxFactsPerUser()).isEqualTo(0);
    }

    @Test
    void resolveRelevanceScoreOutOfRange_returnsSafetyClosed() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("""
                {"minRelevanceScore": 1.5}
                """);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config).isEqualTo(MemoryModuleConfigResolver.SAFETY_CLOSED);
    }

    @Test
    void resolveNegativeTopK_returnsSafetyClosed() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("""
                {"topKRetrieval": -5}
                """);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config).isEqualTo(MemoryModuleConfigResolver.SAFETY_CLOSED);
    }

    @Test
    void resolve_repositoryException_returnsSafetyClosed() {
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenThrow(new RuntimeException("DB down"));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config.enabled()).isFalse();
        assertThat(config.autoInjectionEnabled()).isFalse();
        assertThat(config.toolExposureEnabled()).isFalse();
        assertThat(config.maxFactsPerUser()).isEqualTo(0);
        assertThat(config.topK()).isEqualTo(10);
    }

    @Test
    void resolve_noConfigEntry_returnsDefaults_notSafetyClosed() {
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.empty());

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config.enabled()).isTrue();
        assertThat(config.autoInjectionEnabled()).isTrue();
        assertThat(config.toolExposureEnabled()).isTrue();
        assertThat(config.maxFactsPerUser()).isEqualTo(500);
    }

    @Test
    void resolve_blankConfigValue_returnsSafetyClosed() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("");
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config).isEqualTo(MemoryModuleConfigResolver.SAFETY_CLOSED);
    }

    @Test
    void resolve_jsonArrayRoot_returnsSafetyClosed() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("[1, 2, 3]");
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config.enabled()).isFalse();
        assertThat(config.toolExposureEnabled()).isFalse();
        assertThat(config.maxFactsPerUser()).isEqualTo(0);
    }

    @Test
    void resolve_stringEnabledField_returnsSafetyClosed() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("""
                {"memoryModuleEnabled": "false"}
                """);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config.enabled()).isFalse();
        assertThat(config.autoInjectionEnabled()).isFalse();
        assertThat(config.toolExposureEnabled()).isFalse();
        assertThat(config.maxFactsPerUser()).isEqualTo(0);
    }

    @Test
    void resolve_stringToolExposureField_returnsSafetyClosed() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("""
                {"toolExposureEnabled": "true"}
                """);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config.enabled()).isFalse();
        assertThat(config.maxFactsPerUser()).isEqualTo(0);
    }

    @Test
    void resolve_stringAutoInjectionField_returnsSafetyClosed() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("""
                {"autoInjectionEnabled": "false"}
                """);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config.enabled()).isFalse();
        assertThat(config.autoInjectionEnabled()).isFalse();
        assertThat(config.maxFactsPerUser()).isEqualTo(0);
    }

    @Test
    void resolve_stringMaxFactsField_returnsSafetyClosed() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("""
                {"maxFactsPerUser": "500"}
                """);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config.enabled()).isFalse();
        assertThat(config.maxFactsPerUser()).isEqualTo(0);
    }

    @Test
    void resolve_nullSafetyField_returnsSafetyClosed() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("""
                {"memoryModuleEnabled": null, "topKRetrieval": 5}
                """);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config).isEqualTo(MemoryModuleConfigResolver.SAFETY_CLOSED);
    }

    @Test
    void safetyClosedConfig_hasCorrectValues() {
        MemoryModuleConfig sc = MemoryModuleConfigResolver.SAFETY_CLOSED;

        assertThat(sc.enabled()).isFalse();
        assertThat(sc.autoInjectionEnabled()).isFalse();
        assertThat(sc.toolExposureEnabled()).isFalse();
        assertThat(sc.maxFactsPerUser()).isEqualTo(0);
        assertThat(sc.topK()).isEqualTo(MemoryModuleConfigResolver.DEFAULT_TOP_K);
        assertThat(sc.minRelevanceScore())
                .isEqualTo(MemoryModuleConfigResolver.DEFAULT_MIN_RELEVANCE_SCORE);
    }

    @Test
    void resolveMalformedNumericSettings_returnsSafetyClosed() {
        for (String value : java.util.List.of(
                "{\"maxFactsPerUser\": 1.5}",
                "{\"maxFactsPerUser\": -0.5}",
                "{\"maxFactsPerUser\": 18446744073709551616}",
                "{\"maxFactsPerUser\": null}",
                "{\"topKRetrieval\": 3.2}",
                "{\"minRelevanceScore\": null}",
                "{\"perConversationMemoryExtractionDefault\": null}")) {
            AdminConfigEntry entry = mock(AdminConfigEntry.class);
            when(entry.getConfigValue()).thenReturn(value);
            when(adminConfigRepository.findByTenantIdAndConfigKey(
                    TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                    .thenReturn(Optional.of(entry));

            assertThat(resolver.resolve(TENANT))
                    .as("Malformed configuration: %s", value)
                    .isEqualTo(MemoryModuleConfigResolver.SAFETY_CLOSED);
        }
    }

}
