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

public sealed interface ToolCallResult {

    String toolCallId();

    String toolName();

    record Success(String toolCallId, String toolName,
                   String content,
                   RichToolOutput richContent,
                   ai.evacortex.nyravio.corpus.DocumentEvidence evidence,
                   String serverTag)
            implements ToolCallResult {
        String publicContent() {
            return WorkspaceHistory.LOOKUPS.contains(toolName) ? "Lookup completed." : content;
        }

        public Success(String toolCallId, String toolName, String content,
                       RichToolOutput richContent, ai.evacortex.nyravio.corpus.DocumentEvidence evidence) {
            this(toolCallId, toolName, content, richContent, evidence, null);
        }

        public Success(String toolCallId, String toolName, String content,
                       RichToolOutput richContent) {
            this(toolCallId, toolName, content, richContent, null);
        }

        public Success(String toolCallId, String toolName, String content) {
            this(toolCallId, toolName, content, null);
        }
    }

    record Failure(String toolCallId, String toolName,
                   String errorMessage, boolean documentEvidenceBudgetExceeded) implements ToolCallResult {
        public Failure(String toolCallId, String toolName, String errorMessage) {
            this(toolCallId, toolName, errorMessage, false);
        }

        public boolean outcomeUnknown() {
            return errorMessage != null && errorMessage.startsWith("UNKNOWN:");
        }
    }

    /** The tool call was denied by policy, approval, cancellation or expiration. */
    record Denied(String toolCallId, String toolName,
                  String reason, boolean cancelSequence) implements ToolCallResult {
        public Denied(String id, String name, String reason) {
            this(id, name, reason, false);
        }
    }

    record SideEffectAck(String toolCallId, String toolName,
                         String content)
            implements ToolCallResult {
        public SideEffectAck(String toolCallId, String toolName) {
            this(toolCallId, toolName, null);
        }
    }

    record ApprovalPending(
            String toolCallId, String toolName,
            String approvalId,
            ToolApprovalInfo request,
            java.util.concurrent.CompletableFuture<ToolCallResult> resolvedFuture)
            implements ToolCallResult {}
}
