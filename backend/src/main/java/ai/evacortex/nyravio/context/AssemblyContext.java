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

public record AssemblyContext(
        String tenantId,
        String userId,
        String projectId,
        String correlationId,
        String modelIdentifier,
        int contextWindow,
        int reservedOutputTokens,
        String chatId,
        String currentQuery,
        String resolvedModelId,
        String retrievalMode,
        String memoryQuery,
        String memoryTopic
) {
    public AssemblyContext(String tenantId, String userId, String projectId,
                           String correlationId, String modelIdentifier, int contextWindow,
                           int reservedOutputTokens, String chatId, String currentQuery, String resolvedModelId,
                           String retrievalMode) {
        this(tenantId, userId, projectId, correlationId, modelIdentifier, contextWindow,
                reservedOutputTokens, chatId, currentQuery, resolvedModelId, retrievalMode, currentQuery, "");
    }


    public AssemblyContext(String tenantId, String userId, String projectId,
                           String correlationId, String modelIdentifier, int contextWindow,
                           int reservedOutputTokens, String chatId, String currentQuery, String resolvedModelId) {
        this(tenantId, userId, projectId, correlationId, modelIdentifier, contextWindow,
                reservedOutputTokens, chatId, currentQuery, resolvedModelId, null);
    }

    /**
     * Backward-compatible constructor without currentQuery/resolvedModelId.
     */
    public AssemblyContext(
            String tenantId, String userId, String projectId,
            String correlationId, String modelIdentifier,
            int contextWindow, int reservedOutputTokens, String chatId) {
        this(tenantId, userId, projectId, correlationId,
                modelIdentifier, contextWindow, reservedOutputTokens,
                chatId, null, null);
    }

    /**
     * Backward-compatible constructor without resolvedModelId.
     */
    public AssemblyContext(
            String tenantId, String userId, String projectId,
            String correlationId, String modelIdentifier,
            int contextWindow, int reservedOutputTokens,
            String chatId, String currentQuery) {
        this(tenantId, userId, projectId, correlationId,
                modelIdentifier, contextWindow, reservedOutputTokens,
                chatId, currentQuery, null);
    }
}
