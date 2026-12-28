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

import java.util.List;

public record AssemblyTelemetryRecord(
        String correlationId,
        String conversationId,
        String normalizedModelId,
        int totalPromptTokens,
        int reservedOutputTokens,
        int totalAvailableBudget,
        double utilizationRatio,
        PressureMode pressureMode,
        long assemblyDurationMillis,
        long timestampEpochMillis,
        List<ClassDecision> classDecisions,
        String registrationId,
        @com.fasterxml.jackson.annotation.JsonIgnore String tenantId
) {
    public AssemblyTelemetryRecord(
        String correlationId,
        String conversationId,
        String normalizedModelId,
        int totalPromptTokens,
        int reservedOutputTokens,
        int totalAvailableBudget,
        double utilizationRatio,
        PressureMode pressureMode,
        long assemblyDurationMillis,
        long timestampEpochMillis,
        List<ClassDecision> classDecisions) {
        this(correlationId, conversationId, normalizedModelId, totalPromptTokens, reservedOutputTokens,
                totalAvailableBudget, utilizationRatio, pressureMode, assemblyDurationMillis,
                timestampEpochMillis, classDecisions, null, ai.evacortex.nyravio.tenant.TenantContext.get());
    }
}
