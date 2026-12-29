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

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "nyravio.context-engine")
public record ContextEngineProperties(
        boolean enabled,
        int totalContextBudget,
        int reservedOutputBudget,
        int recentHistoryTurnLimit,
        int referencedTurnsLimit,
        double softCompressionThreshold,
        double hardCompressionThreshold,
        double emergencyThreshold,
        double minimumChatSnippetScore,
        double minimumKnowledgeScore,
        double minimumDurableMemoryScore,
        int defaultImageTokenEstimate,
        boolean cacheAwareOrderingEnabled,
        int toolDescriptionBudget,
        int telemetryMaxRecords,
        long telemetryMaxAgeSeconds,
        int defaultGenerationBudget
) implements ai.evacortex.nyravio.model.ModelCapacity {

    @Override
    public int effectiveWindow(int registeredWindow) {
        return registeredWindow > 0 ? Math.min(registeredWindow, totalContextBudget) : totalContextBudget;
    }

    @Override
    public int automaticReserve(int window, Integer outputCeiling) {
        int budget = automaticOutput(window);
        return Math.max(reserveFloor(), outputCeiling == null ? budget : Math.min(budget, outputCeiling));
    }

    @Override
    public int generationTarget() {
        return defaultGenerationBudget;
    }

    @Override
    public int automaticMaximum(int registeredWindow, Integer outputCeiling) {
        int window = effectiveWindow(registeredWindow);
        int base = automaticOutput(window);
        // Leave unknown capacities and explicitly configured deployments on their existing policy.
        if (outputCeiling == null) return base;
        if (registeredWindow > 0 && generationTarget() == 0 && reserveFloor() == 0) {
            base = Math.min(MAX_AUTOMATIC_CHAT_OUTPUT, Math.max(1, window / 4));
        }
        return Math.min(base, outputCeiling);
    }

    private static final int MAX_AUTOMATIC_CHAT_OUTPUT = 8192;
    static final int DEFAULT_TOTAL_CONTEXT_BUDGET = 128_000;
    static final int DEFAULT_RESERVED_OUTPUT_BUDGET = 4096;
    static final int DEFAULT_RECENT_HISTORY_TURN_LIMIT = 20;
    static final int DEFAULT_REFERENCED_TURNS_LIMIT = 5;
    static final double DEFAULT_SOFT_THRESHOLD = 0.70;
    static final double DEFAULT_HARD_THRESHOLD = 0.85;
    static final double DEFAULT_EMERGENCY_THRESHOLD = 0.95;
    static final double DEFAULT_MIN_CHAT_SNIPPET_SCORE = 0.3;
    static final double DEFAULT_MIN_KNOWLEDGE_SCORE = 0.3;
    static final double DEFAULT_MIN_DURABLE_MEMORY_SCORE = 0.2;
    static final int DEFAULT_IMAGE_TOKEN_ESTIMATE = 2000;
    static final int DEFAULT_TOOL_DESCRIPTION_BUDGET = 2000;
    static final int DEFAULT_TELEMETRY_MAX_RECORDS = 200;
    static final long DEFAULT_TELEMETRY_MAX_AGE_SECONDS = 3600;

    public int reservedOutputBudget() {
        return reservedOutputBudget > 0 ? reservedOutputBudget : DEFAULT_RESERVED_OUTPUT_BUDGET;
    }

    int reserveFloor() {
        return Math.max(0, reservedOutputBudget);
    }

    int automaticOutput(int window) {
        // Keep at least half the window for input on mixed-size deployments.
        if (defaultGenerationBudget > 0) return Math.min(defaultGenerationBudget, Math.max(1, window / 2));
        // Preserve existing installations' automatic sizing until explicitly configured.
        return Math.min(Math.min(DEFAULT_RESERVED_OUTPUT_BUDGET, reservedOutputBudget()), Math.max(1, window / 4));
    }

    public ContextEngineProperties(boolean enabled, int totalContextBudget, int reservedOutputBudget,
            int recentHistoryTurnLimit, int referencedTurnsLimit, double softCompressionThreshold,
            double hardCompressionThreshold, double emergencyThreshold, double minimumChatSnippetScore,
            double minimumKnowledgeScore, double minimumDurableMemoryScore, int defaultImageTokenEstimate,
            boolean cacheAwareOrderingEnabled, int toolDescriptionBudget, int telemetryMaxRecords,
            long telemetryMaxAgeSeconds) {
        this(enabled, totalContextBudget, reservedOutputBudget, recentHistoryTurnLimit,
                referencedTurnsLimit, softCompressionThreshold, hardCompressionThreshold,
                emergencyThreshold, minimumChatSnippetScore, minimumKnowledgeScore,
                minimumDurableMemoryScore, defaultImageTokenEstimate, cacheAwareOrderingEnabled,
                toolDescriptionBudget, telemetryMaxRecords, telemetryMaxAgeSeconds, 0);
    }

    @org.springframework.boot.context.properties.bind.ConstructorBinding
    public ContextEngineProperties {
        if (defaultGenerationBudget < 0) throw new IllegalArgumentException("Negative generation budget");
        if (totalContextBudget <= 0) {
            totalContextBudget = DEFAULT_TOTAL_CONTEXT_BUDGET;
        }
        if (recentHistoryTurnLimit <= 0) {
            recentHistoryTurnLimit = DEFAULT_RECENT_HISTORY_TURN_LIMIT;
        }
        if (referencedTurnsLimit <= 0) {
            referencedTurnsLimit = DEFAULT_REFERENCED_TURNS_LIMIT;
        }
        if (softCompressionThreshold <= 0.0
                || softCompressionThreshold >= 1.0) {
            softCompressionThreshold = DEFAULT_SOFT_THRESHOLD;
        }
        if (hardCompressionThreshold <= 0.0
                || hardCompressionThreshold >= 1.0) {
            hardCompressionThreshold = DEFAULT_HARD_THRESHOLD;
        }
        if (emergencyThreshold <= 0.0
                || emergencyThreshold >= 1.0) {
            emergencyThreshold = DEFAULT_EMERGENCY_THRESHOLD;
        }
        if (softCompressionThreshold >= hardCompressionThreshold
                || hardCompressionThreshold >= emergencyThreshold) {
            softCompressionThreshold = DEFAULT_SOFT_THRESHOLD;
            hardCompressionThreshold = DEFAULT_HARD_THRESHOLD;
            emergencyThreshold = DEFAULT_EMERGENCY_THRESHOLD;
        }
        if (minimumChatSnippetScore <= 0.0
                || minimumChatSnippetScore > 1.0) {
            minimumChatSnippetScore = DEFAULT_MIN_CHAT_SNIPPET_SCORE;
        }
        if (minimumKnowledgeScore <= 0.0
                || minimumKnowledgeScore > 1.0) {
            minimumKnowledgeScore = DEFAULT_MIN_KNOWLEDGE_SCORE;
        }
        if (minimumDurableMemoryScore <= 0.0
                || minimumDurableMemoryScore > 1.0) {
            minimumDurableMemoryScore = DEFAULT_MIN_DURABLE_MEMORY_SCORE;
        }
        if (defaultImageTokenEstimate <= 0) {
            defaultImageTokenEstimate = DEFAULT_IMAGE_TOKEN_ESTIMATE;
        }
        if (toolDescriptionBudget <= 0) {
            toolDescriptionBudget = DEFAULT_TOOL_DESCRIPTION_BUDGET;
        }
        if (telemetryMaxRecords <= 0) {
            telemetryMaxRecords = DEFAULT_TELEMETRY_MAX_RECORDS;
        }
        if (telemetryMaxAgeSeconds <= 0) {
            telemetryMaxAgeSeconds = DEFAULT_TELEMETRY_MAX_AGE_SECONDS;
        }
    }
}
