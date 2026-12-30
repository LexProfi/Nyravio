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
package ai.evacortex.nyravio.llm;

public record ToolApprovalInfo(
        String approvalId,
        String conversationId,
        String tenantId,
        String userId,
        String qualifiedToolName,
        String toolDescription,
        String arguments,
        String serverDisplayName,
        boolean personal,
        String connectionFingerprint, java.time.Instant expiresAt, String trustCeiling) {

    public ToolApprovalInfo(String approvalId, String conversationId,
                            String tenantId, String userId,
                            String qualifiedToolName, String toolDescription,
                            String arguments, String serverDisplayName,
                            boolean personal) {
        this(approvalId, conversationId, tenantId, userId,
                qualifiedToolName, toolDescription, arguments,
                serverDisplayName, personal, null, null, "ASK");
    }
}
