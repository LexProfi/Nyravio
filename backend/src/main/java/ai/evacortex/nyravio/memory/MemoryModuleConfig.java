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

/**
 * Resolved configuration for the personal memory module.
 *
 * <p>{@link ConfigState} distinguishes three operational states:
 * <ul>
 *   <li>{@code ACTIVE} — module is on, all operations follow per-field flags</li>
 *   <li>{@code EXPLICITLY_DISABLED} — operator disabled the module; all operations denied</li>
 *   <li>{@code SUSPENDED} — safety-critical config unreadable or malformed;
 *       automatic operations denied, but users retain access to manage existing data
 *       (edit, forget, list, view, export)</li>
 * </ul>
 */
public record MemoryModuleConfig(
        ConfigState configState,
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
) {

    public enum ConfigState {
        ACTIVE,
        EXPLICITLY_DISABLED,
        SUSPENDED
    }

    /**
     * Backward-compatible convenience method. Returns true only when the module
     * is fully active (not disabled, not suspended).
     */
    public boolean enabled() {
        return configState == ConfigState.ACTIVE;
    }
}
