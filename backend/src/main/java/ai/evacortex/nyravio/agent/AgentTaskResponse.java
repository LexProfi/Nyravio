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

public record AgentTaskResponse(
        String id,
        String tenantId,
        String ownerId,
        String threadId,
        String parentMessageId,
        String modelId,
        String state,
        String executionMode,
        int iterationCount,
        int totalToolCalls,
        long totalInputTokens,
        long totalOutputTokens,
        AgentTask.UsageCoverage inputUsage,
        AgentTask.UsageCoverage outputUsage,
        int maxIterations,
        long maxWallClockSeconds,
        int maxToolCalls,
        String cancellationReason,
        String errorDetail,
        Instant startedAt,
        Instant completedAt,
        Instant createdAt,
        Instant updatedAt
) {
    public static AgentTaskResponse from(AgentTask task) {
        return new AgentTaskResponse(
                task.getId(),
                task.getTenantId(),
                task.getOwnerId(),
                task.getThreadId(),
                task.getParentMessageId(),
                task.getModelId(),
                task.getState().name(),
                task.getExecutionMode().name(),
                task.getIterationCount(),
                task.getTotalToolCalls(),
                task.getTotalInputTokens(),
                task.getTotalOutputTokens(),
                task.inputUsage(),
                task.outputUsage(),
                task.getMaxIterations(),
                task.getMaxWallClockSeconds(),
                task.getMaxToolCalls(),
                task.getCancellationReason(),
                task.getErrorDetail(),
                task.getStartedAt(),
                task.getCompletedAt(),
                task.getCreatedAt(),
                task.getUpdatedAt());
    }
}
