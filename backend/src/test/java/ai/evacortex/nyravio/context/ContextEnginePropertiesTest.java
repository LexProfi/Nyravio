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
package ai.evacortex.nyravio.context;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ContextEnginePropertiesTest {

    @Test
    void customValuesPreserved() {
        var props = new ContextEngineProperties(
                true, 64000, 2048, 10, 3,
                0.60, 0.80, 0.90,
                0.4, 0.4, 0.3, 1500, false, 3500,
                100, 1800);

        assertThat(props.enabled()).isTrue();
        assertThat(props.totalContextBudget()).isEqualTo(64000);
        assertThat(props.reservedOutputBudget()).isEqualTo(2048);
        assertThat(props.recentHistoryTurnLimit()).isEqualTo(10);
        assertThat(props.referencedTurnsLimit()).isEqualTo(3);
        assertThat(props.softCompressionThreshold()).isEqualTo(0.60);
        assertThat(props.hardCompressionThreshold()).isEqualTo(0.80);
        assertThat(props.emergencyThreshold()).isEqualTo(0.90);
        assertThat(props.minimumChatSnippetScore()).isEqualTo(0.4);
        assertThat(props.minimumKnowledgeScore()).isEqualTo(0.4);
        assertThat(props.minimumDurableMemoryScore()).isEqualTo(0.3);
        assertThat(props.defaultImageTokenEstimate()).isEqualTo(1500);
        assertThat(props.cacheAwareOrderingEnabled()).isFalse();
        assertThat(props.toolDescriptionBudget()).isEqualTo(3500);
        assertThat(props.telemetryMaxRecords()).isEqualTo(100);
        assertThat(props.telemetryMaxAgeSeconds()).isEqualTo(1800);
    }

    @Test
    void zeroValuesGetDefaults() {
        var props = new ContextEngineProperties(
                false, 0, 0, 0, 0,
                0.0, 0.0, 0.0,
                -1.0, -1.0, -1.0, 0, true, 0,
                0, 0);

        assertThat(props.totalContextBudget())
                .isEqualTo(ContextEngineProperties.DEFAULT_TOTAL_CONTEXT_BUDGET);
        assertThat(props.reservedOutputBudget())
                .isEqualTo(ContextEngineProperties.DEFAULT_RESERVED_OUTPUT_BUDGET);
        assertThat(props.recentHistoryTurnLimit())
                .isEqualTo(ContextEngineProperties.DEFAULT_RECENT_HISTORY_TURN_LIMIT);
        assertThat(props.referencedTurnsLimit())
                .isEqualTo(ContextEngineProperties.DEFAULT_REFERENCED_TURNS_LIMIT);
        assertThat(props.softCompressionThreshold())
                .isEqualTo(ContextEngineProperties.DEFAULT_SOFT_THRESHOLD);
        assertThat(props.hardCompressionThreshold())
                .isEqualTo(ContextEngineProperties.DEFAULT_HARD_THRESHOLD);
        assertThat(props.emergencyThreshold())
                .isEqualTo(ContextEngineProperties.DEFAULT_EMERGENCY_THRESHOLD);
        assertThat(props.minimumChatSnippetScore())
                .isEqualTo(ContextEngineProperties.DEFAULT_MIN_CHAT_SNIPPET_SCORE);
        assertThat(props.minimumKnowledgeScore())
                .isEqualTo(ContextEngineProperties.DEFAULT_MIN_KNOWLEDGE_SCORE);
        assertThat(props.minimumDurableMemoryScore())
                .isEqualTo(ContextEngineProperties.DEFAULT_MIN_DURABLE_MEMORY_SCORE);
        assertThat(props.defaultImageTokenEstimate())
                .isEqualTo(ContextEngineProperties.DEFAULT_IMAGE_TOKEN_ESTIMATE);
        assertThat(props.telemetryMaxRecords())
                .isEqualTo(ContextEngineProperties.DEFAULT_TELEMETRY_MAX_RECORDS);
        assertThat(props.telemetryMaxAgeSeconds())
                .isEqualTo(ContextEngineProperties.DEFAULT_TELEMETRY_MAX_AGE_SECONDS);
    }

    @Test
    void negativeValuesGetDefaults() {
        var props = new ContextEngineProperties(
                false, -1, -1, -1, -1,
                -0.5, -0.5, -0.5,
                -0.5, -0.5, -0.5, -1, true, -1,
                -1, -1);

        assertThat(props.totalContextBudget())
                .isEqualTo(ContextEngineProperties.DEFAULT_TOTAL_CONTEXT_BUDGET);
        assertThat(props.reservedOutputBudget())
                .isEqualTo(ContextEngineProperties.DEFAULT_RESERVED_OUTPUT_BUDGET);
        assertThat(props.softCompressionThreshold())
                .isEqualTo(ContextEngineProperties.DEFAULT_SOFT_THRESHOLD);
    }

    @Test
    void thresholdAboveOneGetDefaults() {
        var props = new ContextEngineProperties(
                false, 128000, 4096, 20, 5,
                1.0, 1.5, 2.0,
                1.5, 1.5, 1.5, 2000, true, 2000,
                200, 3600);

        assertThat(props.softCompressionThreshold())
                .isEqualTo(ContextEngineProperties.DEFAULT_SOFT_THRESHOLD);
        assertThat(props.hardCompressionThreshold())
                .isEqualTo(ContextEngineProperties.DEFAULT_HARD_THRESHOLD);
        assertThat(props.emergencyThreshold())
                .isEqualTo(ContextEngineProperties.DEFAULT_EMERGENCY_THRESHOLD);
    }

    @Test
    void defaultConstants() {
        assertThat(ContextEngineProperties.DEFAULT_TOTAL_CONTEXT_BUDGET)
                .isEqualTo(128_000);
        assertThat(ContextEngineProperties.DEFAULT_RESERVED_OUTPUT_BUDGET)
                .isEqualTo(4096);
        assertThat(ContextEngineProperties.DEFAULT_RECENT_HISTORY_TURN_LIMIT)
                .isEqualTo(20);
        assertThat(ContextEngineProperties.DEFAULT_REFERENCED_TURNS_LIMIT)
                .isEqualTo(5);
        assertThat(ContextEngineProperties.DEFAULT_SOFT_THRESHOLD)
                .isEqualTo(0.70);
        assertThat(ContextEngineProperties.DEFAULT_HARD_THRESHOLD)
                .isEqualTo(0.85);
        assertThat(ContextEngineProperties.DEFAULT_EMERGENCY_THRESHOLD)
                .isEqualTo(0.95);
        assertThat(ContextEngineProperties.DEFAULT_IMAGE_TOKEN_ESTIMATE)
                .isEqualTo(2000);
        assertThat(ContextEngineProperties.DEFAULT_TELEMETRY_MAX_RECORDS)
                .isEqualTo(200);
        assertThat(ContextEngineProperties.DEFAULT_TELEMETRY_MAX_AGE_SECONDS)
                .isEqualTo(3600);
    }

    @Test
    void partialDefaults() {
        var props = new ContextEngineProperties(
                true, 0, 2048, 0, 3,
                0.0, 0.80, 0.0,
                0.0, 0.0, 0.0, 0, true, 0,
                0, 1800);

        assertThat(props.totalContextBudget())
                .isEqualTo(ContextEngineProperties.DEFAULT_TOTAL_CONTEXT_BUDGET);
        assertThat(props.reservedOutputBudget()).isEqualTo(2048);
        assertThat(props.recentHistoryTurnLimit())
                .isEqualTo(ContextEngineProperties.DEFAULT_RECENT_HISTORY_TURN_LIMIT);
        assertThat(props.referencedTurnsLimit()).isEqualTo(3);
        assertThat(props.hardCompressionThreshold()).isEqualTo(0.80);
        assertThat(props.telemetryMaxAgeSeconds()).isEqualTo(1800);
    }

    @Test
    void enabledDefaultsFalse() {
        var props = new ContextEngineProperties(
                false, 0, 0, 0, 0,
                0.0, 0.0, 0.0,
                0.0, 0.0, 0.0, 0, true, 0,
                0, 0);
        assertThat(props.enabled()).isFalse();
    }

    @Test
    void invertedThresholdsGetDefaults() {
        var props = new ContextEngineProperties(
                true, 128000, 4096, 20, 5,
                0.90, 0.70, 0.95,
                0.3, 0.3, 0.2, 2000, true, 2000,
                200, 3600);

        assertThat(props.softCompressionThreshold())
                .isEqualTo(ContextEngineProperties.DEFAULT_SOFT_THRESHOLD);
        assertThat(props.hardCompressionThreshold())
                .isEqualTo(ContextEngineProperties.DEFAULT_HARD_THRESHOLD);
        assertThat(props.emergencyThreshold())
                .isEqualTo(ContextEngineProperties.DEFAULT_EMERGENCY_THRESHOLD);
    }

    @Test
    void equalThresholdsGetDefaults() {
        var props = new ContextEngineProperties(
                true, 128000, 4096, 20, 5,
                0.80, 0.80, 0.95,
                0.3, 0.3, 0.2, 2000, true, 2000,
                200, 3600);

        assertThat(props.softCompressionThreshold())
                .isEqualTo(ContextEngineProperties.DEFAULT_SOFT_THRESHOLD);
        assertThat(props.hardCompressionThreshold())
                .isEqualTo(ContextEngineProperties.DEFAULT_HARD_THRESHOLD);
        assertThat(props.emergencyThreshold())
                .isEqualTo(ContextEngineProperties.DEFAULT_EMERGENCY_THRESHOLD);
    }

    @Test
    void zeroScoresGetDefaults() {
        var props = new ContextEngineProperties(
                false, 128000, 4096, 20, 5,
                0.70, 0.85, 0.95,
                0.0, 0.0, 0.0, 2000, true, 2000,
                200, 3600);

        assertThat(props.minimumChatSnippetScore())
                .isEqualTo(ContextEngineProperties.DEFAULT_MIN_CHAT_SNIPPET_SCORE);
        assertThat(props.minimumKnowledgeScore())
                .isEqualTo(ContextEngineProperties.DEFAULT_MIN_KNOWLEDGE_SCORE);
        assertThat(props.minimumDurableMemoryScore())
                .isEqualTo(ContextEngineProperties.DEFAULT_MIN_DURABLE_MEMORY_SCORE);
    }

    @Test
    void toolDescriptionBudgetCustomValuePreserved() {
        var props = new ContextEngineProperties(
                true, 128000, 4096, 20, 5,
                0.70, 0.85, 0.95,
                0.3, 0.3, 0.2, 2000, true, 5000,
                200, 3600);

        assertThat(props.toolDescriptionBudget()).isEqualTo(5000);
    }

    @Test
    void toolDescriptionBudgetZeroGetsDefault() {
        var props = new ContextEngineProperties(
                true, 128000, 4096, 20, 5,
                0.70, 0.85, 0.95,
                0.3, 0.3, 0.2, 2000, true, 0,
                200, 3600);

        assertThat(props.toolDescriptionBudget())
                .isEqualTo(ContextEngineProperties
                        .DEFAULT_TOOL_DESCRIPTION_BUDGET);
    }

    @Test
    void toolDescriptionBudgetNegativeGetsDefault() {
        var props = new ContextEngineProperties(
                true, 128000, 4096, 20, 5,
                0.70, 0.85, 0.95,
                0.3, 0.3, 0.2, 2000, true, -1,
                200, 3600);

        assertThat(props.toolDescriptionBudget())
                .isEqualTo(ContextEngineProperties
                        .DEFAULT_TOOL_DESCRIPTION_BUDGET);
    }

    @Test
    void toolDescriptionBudgetDefaultConstant() {
        assertThat(ContextEngineProperties
                .DEFAULT_TOOL_DESCRIPTION_BUDGET).isEqualTo(2000);
    }
}
