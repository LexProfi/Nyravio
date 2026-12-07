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
        assertThat(config.minRelevanceScore()).isEqualTo(0.2);
        assertThat(config.fringeRelevanceMultiplier()).isEqualTo(1.5);
        assertThat(config.dedupSimilarityThreshold()).isEqualTo(0.92);
        assertThat(config.replayRetentionWindowSeconds()).isEqualTo(120);
        assertThat(config.tombstoneRetentionPeriodSeconds()).isEqualTo(300);
        assertThat(config.identityValidityPeriodSeconds()).isEqualTo(300);
        assertThat(config.syncExportThreshold()).isEqualTo(500);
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
                    "memoryModuleEnabled": true,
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

        assertThat(config.enabled()).isTrue();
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
    void resolveExplicitDisable_shortCircuitsToDefaults() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("""
                {
                    "memoryModuleEnabled": false,
                    "maxFactsPerUser": 200,
                    "topKRetrieval": 5
                }
                """);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        // Explicit disable short-circuits: safety params locked down, rest default
        assertThat(config.enabled()).isFalse();
        assertThat(config.autoInjectionEnabled()).isFalse();
        assertThat(config.toolExposureEnabled()).isFalse();
        assertThat(config.maxFactsPerUser()).isEqualTo(0);
        assertThat(config.topK()).isEqualTo(MemoryModuleConfigResolver.DEFAULT_TOP_K);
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
    void resolveRelevanceScoreOutOfRange_fallsBackToDefault() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("""
                {"minRelevanceScore": 1.5}
                """);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        // minRelevanceScore is non-safety — out-of-range uses code default
        assertThat(config.enabled()).isTrue();
        assertThat(config.minRelevanceScore())
                .isEqualTo(MemoryModuleConfigResolver.DEFAULT_MIN_RELEVANCE_SCORE);
    }

    @Test
    void resolveNegativeTopK_fallsBackToDefault() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("""
                {"topKRetrieval": -5}
                """);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        // topKRetrieval is non-safety — negative value uses code default
        assertThat(config.enabled()).isTrue();
        assertThat(config.topK())
                .isEqualTo(MemoryModuleConfigResolver.DEFAULT_TOP_K);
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
    void resolve_stringAutoInjectionField_fallsBackToDefault() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("""
                {"autoInjectionEnabled": "false"}
                """);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        // autoInjectionEnabled is non-safety — malformed value uses code default
        assertThat(config.enabled()).isTrue();
        assertThat(config.autoInjectionEnabled())
                .isEqualTo(MemoryModuleConfigResolver.DEFAULT_AUTO_INJECTION_ENABLED);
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
        assertThat(sc.fringeRelevanceMultiplier())
                .isEqualTo(MemoryModuleConfigResolver.DEFAULT_FRINGE_RELEVANCE_MULTIPLIER);
        assertThat(sc.dedupSimilarityThreshold())
                .isEqualTo(MemoryModuleConfigResolver.DEFAULT_DEDUP_SIMILARITY_THRESHOLD);
        assertThat(sc.replayRetentionWindowSeconds())
                .isEqualTo(MemoryModuleConfigResolver.DEFAULT_REPLAY_RETENTION_WINDOW_SECONDS);
        assertThat(sc.syncExportThreshold())
                .isEqualTo(MemoryModuleConfigResolver.DEFAULT_SYNC_EXPORT_THRESHOLD);
    }

    @Test
    void resolveMalformedSafetyFields_returnsSafetyClosed() {
        for (String value : java.util.List.of(
                "{\"maxFactsPerUser\": 1.5}",
                "{\"maxFactsPerUser\": -0.5}",
                "{\"maxFactsPerUser\": 18446744073709551616}",
                "{\"maxFactsPerUser\": null}")) {
            AdminConfigEntry entry = mock(AdminConfigEntry.class);
            when(entry.getConfigValue()).thenReturn(value);
            when(adminConfigRepository.findByTenantIdAndConfigKey(
                    TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                    .thenReturn(Optional.of(entry));

            assertThat(resolver.resolve(TENANT))
                    .as("Safety-critical malformed configuration: %s", value)
                    .isEqualTo(MemoryModuleConfigResolver.SAFETY_CLOSED);
        }
    }

    @Test
    void resolveMalformedNonSafetyFields_fallsBackToDefaults() {
        for (String value : java.util.List.of(
                "{\"topKRetrieval\": 3.2}",
                "{\"minRelevanceScore\": null}",
                "{\"perConversationMemoryExtractionDefault\": null}")) {
            AdminConfigEntry entry = mock(AdminConfigEntry.class);
            when(entry.getConfigValue()).thenReturn(value);
            when(adminConfigRepository.findByTenantIdAndConfigKey(
                    TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                    .thenReturn(Optional.of(entry));

            MemoryModuleConfig config = resolver.resolve(TENANT);
            assertThat(config.enabled())
                    .as("Non-safety malformed field should not suspend: %s", value)
                    .isTrue();
            assertThat(config.topK())
                    .as("topK should be code default for: %s", value)
                    .isEqualTo(MemoryModuleConfigResolver.DEFAULT_TOP_K);
            assertThat(config.minRelevanceScore())
                    .as("minRelevanceScore should be code default for: %s", value)
                    .isEqualTo(MemoryModuleConfigResolver.DEFAULT_MIN_RELEVANCE_SCORE);
            assertThat(config.perConversationDefault())
                    .as("perConversationDefault should be code default for: %s", value)
                    .isEqualTo(MemoryModuleConfigResolver.DEFAULT_PER_CONVERSATION_DEFAULT);
        }
    }

    @Test
    void resolveNewFieldsFromAdminConfig() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("""
                {
                    "fringeRelevanceMultiplier": 2.0,
                    "dedupSimilarityThreshold": 0.85,
                    "replayRetentionWindowSeconds": 180,
                    "tombstoneRetentionPeriodSeconds": 600,
                    "identityValidityPeriodSeconds": 500,
                    "syncExportThreshold": 1000
                }
                """);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config.fringeRelevanceMultiplier()).isEqualTo(2.0);
        assertThat(config.dedupSimilarityThreshold()).isEqualTo(0.85);
        assertThat(config.replayRetentionWindowSeconds()).isEqualTo(180);
        assertThat(config.tombstoneRetentionPeriodSeconds()).isEqualTo(600);
        assertThat(config.identityValidityPeriodSeconds()).isEqualTo(500);
        assertThat(config.syncExportThreshold()).isEqualTo(1000);
    }

    @Test
    void resolveNewFieldsAbsent_usesDefaults() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("{}");
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config.fringeRelevanceMultiplier()).isEqualTo(1.5);
        assertThat(config.dedupSimilarityThreshold()).isEqualTo(0.92);
        assertThat(config.replayRetentionWindowSeconds()).isEqualTo(120);
        assertThat(config.tombstoneRetentionPeriodSeconds()).isEqualTo(300);
        assertThat(config.identityValidityPeriodSeconds()).isEqualTo(300);
        assertThat(config.syncExportThreshold()).isEqualTo(500);
    }

    @Test
    void resolveFringeMultiplierOutOfRange_usesDefault() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("""
                {"fringeRelevanceMultiplier": 10.0}
                """);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config.fringeRelevanceMultiplier()).isEqualTo(1.5);
    }

    @Test
    void resolveReplayWindowBelowMinimum_usesDefault() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("""
                {"replayRetentionWindowSeconds": 10}
                """);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config.replayRetentionWindowSeconds()).isEqualTo(120);
    }

    @Test
    void resolveReplayProtectionInvariantViolated_usesDefaults() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("""
                {
                    "replayRetentionWindowSeconds": 60,
                    "tombstoneRetentionPeriodSeconds": 60,
                    "identityValidityPeriodSeconds": 500
                }
                """);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config.replayRetentionWindowSeconds()).isEqualTo(120);
        assertThat(config.tombstoneRetentionPeriodSeconds()).isEqualTo(300);
        assertThat(config.identityValidityPeriodSeconds()).isEqualTo(300);
    }

    @Test
    void resolveReplayProtectionInvariantSatisfied_usesProvided() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("""
                {
                    "replayRetentionWindowSeconds": 120,
                    "tombstoneRetentionPeriodSeconds": 180,
                    "identityValidityPeriodSeconds": 300
                }
                """);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config.replayRetentionWindowSeconds()).isEqualTo(120);
        assertThat(config.tombstoneRetentionPeriodSeconds()).isEqualTo(180);
        assertThat(config.identityValidityPeriodSeconds()).isEqualTo(300);
    }

    @Test
    void resolveDedupThresholdOutOfRange_usesDefault() {
        for (String value : java.util.List.of(
                "{\"dedupSimilarityThreshold\": -0.1}",
                "{\"dedupSimilarityThreshold\": 1.5}")) {
            AdminConfigEntry entry = mock(AdminConfigEntry.class);
            when(entry.getConfigValue()).thenReturn(value);
            when(adminConfigRepository.findByTenantIdAndConfigKey(
                    TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                    .thenReturn(Optional.of(entry));

            assertThat(resolver.resolve(TENANT).dedupSimilarityThreshold())
                    .as("Out-of-range dedup threshold: %s", value)
                    .isEqualTo(0.92);
        }
    }

    @Test
    void resolveMistypedStringField_fallsBackToDefault() {
        // memoryToolInstruction as a number, userProfileOpeningLine as boolean
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("""
                {"memoryToolInstruction": 42, "userProfileOpeningLine": true}
                """);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config.enabled()).isTrue();
        assertThat(config.memoryToolInstruction())
                .as("Mistyped memoryToolInstruction must fall back to default")
                .isEqualTo(MemoryModuleConfigResolver.DEFAULT_MEMORY_TOOL_INSTRUCTION);
        assertThat(config.userProfileOpeningLine())
                .as("Mistyped userProfileOpeningLine must fall back to default")
                .isEqualTo(MemoryModuleConfigResolver.DEFAULT_USER_PROFILE_OPENING_LINE);
    }

    @Test
    void resolveBlankRequiredStringField_fallsBackToDefault() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("""
                {"memoryToolInstruction": "", "userProfileOpeningLine": "   "}
                """);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config.enabled()).isTrue();
        assertThat(config.memoryToolInstruction())
                .as("Blank memoryToolInstruction must fall back to default")
                .isEqualTo(MemoryModuleConfigResolver.DEFAULT_MEMORY_TOOL_INSTRUCTION);
        assertThat(config.userProfileOpeningLine())
                .as("Blank userProfileOpeningLine must fall back to default")
                .isEqualTo(MemoryModuleConfigResolver.DEFAULT_USER_PROFILE_OPENING_LINE);
    }

    @Test
    void resolveBlankTrailingLine_preservedAsBlank() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("""
                {"userProfileTrailingLine": ""}
                """);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config.userProfileTrailingLine())
                .as("Blank trailing line is normatively valid")
                .isEmpty();
    }

    @Test
    void resolveMistypedTrailingLine_fallsBackToDefault() {
        AdminConfigEntry entry = mock(AdminConfigEntry.class);
        when(entry.getConfigValue()).thenReturn("""
                {"userProfileTrailingLine": 123}
                """);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, MemoryModuleConfigResolver.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        MemoryModuleConfig config = resolver.resolve(TENANT);

        assertThat(config.userProfileTrailingLine())
                .as("Mistyped trailing line must fall back to default")
                .isEqualTo(MemoryModuleConfigResolver.DEFAULT_USER_PROFILE_TRAILING_LINE);
    }

}
