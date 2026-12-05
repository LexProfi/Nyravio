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

public record MemoryModuleConfig(
        boolean enabled,
        boolean autoInjectionEnabled,
        boolean toolExposureEnabled,
        int maxFactsPerUser,
        int topK,
        double minRelevanceScore,
        double fringeRelevanceMultiplier,
        double dedupSimilarityThreshold,
        long replayRetentionWindowSeconds,
        long tombstoneRetentionPeriodSeconds,
        long identityValidityPeriodSeconds,
        int syncExportThreshold,
        boolean perConversationDefault,
        String memoryToolInstruction,
        String userProfileOpeningLine,
        String userProfileTrailingLine
) {}
