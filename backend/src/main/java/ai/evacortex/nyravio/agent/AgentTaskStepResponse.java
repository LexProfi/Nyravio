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
package ai.evacortex.nyravio.agent;

import java.time.Instant;

public record AgentTaskStepResponse(
        String id,
        String taskId,
        int stepNumber,
        String stepType,
        String status,
        String toolName,
        String argumentsSummary,
        String resultSummary,
        String content,
        String errorDetail,
        Long durationMs,
        Integer inputTokens,
        Integer outputTokens,
        Instant startedAt,
        Instant completedAt,
        Instant createdAt
) {
    public static AgentTaskStepResponse from(AgentTaskStep step) {
        return new AgentTaskStepResponse(
                step.getId(),
                step.getTaskId(),
                step.getStepNumber(),
                step.getStepType().name(),
                step.getStatus().name(),
                step.getToolName(),
                step.getArgumentsSummary(),
                step.getResultSummary(),
                step.getContent(),
                step.getErrorDetail(),
                step.getDurationMs(),
                step.getInputTokens(),
                step.getOutputTokens(),
                step.getStartedAt(),
                step.getCompletedAt(),
                step.getCreatedAt());
    }
}
