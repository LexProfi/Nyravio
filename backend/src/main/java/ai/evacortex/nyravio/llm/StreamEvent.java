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

import java.util.List;

public sealed interface StreamEvent {

    record ProvenanceEvent(ResponseProvenance.Snapshot snapshot) implements StreamEvent {}

    record ContentDelta(String text) implements StreamEvent {}

    /** Resets the idle watchdog without exposing private protocol data. */
    enum ProviderProgress implements StreamEvent { INSTANCE }

    record ThinkingDelta(String text) implements StreamEvent {}

    record StatusEvent(String operationId, String label, String detail,
                       StatusPhase phase) implements StreamEvent {}

    record ToolCallDelta(int index, String toolCallId, String name,
                         String argumentFragment) implements StreamEvent {}

    record ToolResultEvent(String toolCallId, String content, boolean failed)
            implements StreamEvent {
        public ToolResultEvent(String toolCallId, String content) {
            this(toolCallId, content, false);
        }

        public String finishReason() {
            return failed ? "error" : null;
        }
    }

    record CitationEvent(String sourceType, String label, String locator,
                         String excerpt) implements StreamEvent {}

    record ArtifactEvent(String artifactId, String type, String title,
                         String language, String content,
                         String versionId) implements StreamEvent {}

    record CodeResultEvent(String stdout, String stderr, int exitStatus,
                           List<String> outputFiles) implements StreamEvent {}

    /** Lower bound for an open invocation, superseded by its final report. */
    record UsageProgress(UsageReport report, boolean newDimension) implements StreamEvent {}

    record UsageReport(Integer inputTokens, Integer outputTokens,
                       Integer reasoningTokens, Integer cacheReadTokens,
                       Integer cacheWriteTokens, Integer callIndex) implements StreamEvent {
        public UsageReport(Integer inputTokens, Integer outputTokens, Integer reasoningTokens,
                           Integer cacheReadTokens, Integer cacheWriteTokens) {
            this(inputTokens, outputTokens, reasoningTokens, cacheReadTokens, cacheWriteTokens, null);
        }

        UsageReport forCall(int index) {
            return new UsageReport(inputTokens, outputTokens, reasoningTokens, cacheReadTokens,
                    cacheWriteTokens, index);
        }
    }

    enum Failure {
        INVALID_INPUT, INVALID_HISTORY, HISTORY_CHANGED, INVALID_TOOL_SEQUENCE,
        CONTEXT_LIMIT, PROVIDER_UNAVAILABLE, STREAM_INTERRUPTED, INCOMPLETE_ARTIFACT, INTERNAL
    }

    record FinishEvent(FinishReason reason, String errorDetail, Failure failure) implements StreamEvent {
        public FinishEvent(FinishReason reason, String errorDetail) {
            this(reason, errorDetail, null);
        }

        public static FinishEvent failed(Failure failure) {
            return new FinishEvent(FinishReason.ERROR, null, failure);
        }
    }

    record ApprovalRequired(String approvalId, String toolName,
                            String toolDescription, String arguments,
                            String serverName, boolean isPersonal, String toolCallId,
                            java.time.Instant expiresAt, String trustCeiling)
            implements StreamEvent {
        public ApprovalRequired(String id, String name, String description, String arguments,
                                String server, boolean personal, String callId) {
            this(id, name, description, arguments, server, personal, callId, null, "ASK");
        }
        public ApprovalRequired(String approvalId, String toolName, String toolDescription,
                                String arguments, String serverName, boolean isPersonal) {
            this(approvalId, toolName, toolDescription, arguments, serverName, isPersonal, null);
        }
    }

    record TaskStarted(String taskId, String state, String mode)
            implements StreamEvent {}

    record TaskStep(String taskId, int step, String type, String status,
                    String label, Long durationMs)
            implements StreamEvent {}

    record TaskStateChange(String taskId, String state, String reason,
                           Integer totalSteps, Long totalDurationMs)
            implements StreamEvent {}

    record IterationComplete(int iteration) implements StreamEvent {}

    /** Emitted by AgentTaskOrchestrator after flushing intermediate messages,
     *  carrying the last persisted message ID so the final assistant message
     *  can chain to it without a racy DB query. */
    record AgentParentResolved(String lastParentId) implements StreamEvent {}

    record MemoryEvent(MemoryEventType type, int count,
                       String summary) implements StreamEvent {
        public enum MemoryEventType { RECALLED, STORED }
    }

    record ValidatedToolsEvent(java.util.Set<String> toolNames)
            implements StreamEvent {}

    /** Carries the validated request state from pipeline revalidation
     *  back to the orchestrator so follow-up requests use post-validation
     *  messages (with stripped/rebuilt memory blocks) and auxiliary fields. */
    record ValidatedAuxEvent(java.util.Map<String, String> auxiliaryFields,
                             java.util.List<MessageEntry> messages,
                             ChatCompletionRequest request) implements StreamEvent {
        public ValidatedAuxEvent(ChatCompletionRequest request) {
            this(request.auxiliaryFields(), request.messages(), request);
        }

        public ValidatedAuxEvent(java.util.Map<String, String> auxiliaryFields,
                                 java.util.List<MessageEntry> messages) {
            this(auxiliaryFields, messages, null);
        }
    }
}
