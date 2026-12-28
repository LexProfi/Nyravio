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

import ai.evacortex.nyravio.chat.MessageRole;
import ai.evacortex.nyravio.chat.MessageService;
import ai.evacortex.nyravio.llm.AccumulatedToolCall;
import ai.evacortex.nyravio.llm.StatusPhase;
import ai.evacortex.nyravio.llm.StreamEvent;
import ai.evacortex.nyravio.llm.ToolCallAccumulator;
import ai.evacortex.nyravio.llm.ToolLoopOrchestrator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class AgentTaskMessageProducer {

    private static final Logger log =
            LoggerFactory.getLogger(AgentTaskMessageProducer.class);
    private static final String TOOL_EXECUTION_COMPLETED =
            "Tool execution completed";

    private final MessageService messageService;
    private final String threadId;
    private final String tenantId;
    private final String ownerId;
    private final String taskId;
    private final String modelId;
    private final int maxToolCallsPerIteration;

    private final ReentrantLock lock = new ReentrantLock();
    private final AtomicBoolean persistenceFailure = new AtomicBoolean(false);
    private ToolCallAccumulator currentAccumulator;
    private final List<StreamEvent.ToolResultEvent> pendingResults =
            new ArrayList<>();
    private final StringBuilder iterationContent = new StringBuilder();
    private final AtomicInteger messageSequence = new AtomicInteger(0);
    private boolean hasToolCallsThisIteration;
    private String lastParentId;
    private java.util.function.BiConsumer<String, Runnable> persistenceBoundary = (parent, persist) -> persist.run();

    void setPersistenceBoundary(java.util.function.BiConsumer<String, Runnable> boundary) {
        this.persistenceBoundary = boundary;
    }

    AgentTaskMessageProducer(MessageService messageService,
                             String threadId, String tenantId,
                             String ownerId, String taskId,
                             String modelId,
                             int maxToolCallsPerIteration) {
        this.messageService = messageService;
        this.threadId = threadId;
        this.tenantId = tenantId;
        this.ownerId = ownerId;
        this.taskId = taskId;
        this.modelId = modelId;
        this.maxToolCallsPerIteration = maxToolCallsPerIteration;
        this.currentAccumulator =
                new ToolCallAccumulator(maxToolCallsPerIteration);
    }

    void setInitialParentId(String parentId) {
        this.lastParentId = parentId;
    }

    /** Returns the ID of the most recently persisted message in this task's chain. */
    String getLastParentId() {
        lock.lock();
        try {
            return lastParentId;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Returns {@code true} if any mandatory persistence operation (tool-call
     * or tool-result message) failed during this task's execution. The flag
     * is monotonic: once set it is never cleared.
     */
    boolean hasPersistenceFailure() {
        return persistenceFailure.get();
    }

    void observe(StreamEvent event) {
        lock.lock();
        try {
            switch (event) {
                case StreamEvent.ToolCallDelta delta -> {
                    hasToolCallsThisIteration = true;
                    currentAccumulator.observe(event);
                }
                case StreamEvent.ToolResultEvent result ->
                        pendingResults.add(result);
                case StreamEvent.ContentDelta delta -> {
                    if (!hasToolCallsThisIteration
                            && delta.text() != null) {
                        iterationContent.append(delta.text());
                    }
                }
                case StreamEvent.StatusEvent status -> {
                    if (status.phase() == StatusPhase.COMPLETED
                            && status.detail() != null
                            && status.detail().contains(
                                    TOOL_EXECUTION_COMPLETED)) {
                        flushIteration();
                    }
                }
                default -> {}
            }
        } finally {
            lock.unlock();
        }
    }

    void flushRemaining() {
        lock.lock();
        try {
            List<AccumulatedToolCall> calls =
                    currentAccumulator.getAccumulatedCalls();
            if (!calls.isEmpty()) {
                flushIteration();
            }
        } finally {
            lock.unlock();
        }
    }

    void persistCancellationMessage(int stepsCompleted, String reason) {
        lock.lock();
        try {
            String content = "Task cancelled by user after "
                    + stepsCompleted + " steps";
            if (reason != null && !reason.isBlank()
                    && !"User cancelled".equalsIgnoreCase(reason)) {
                content += ": " + reason;
            }
            persistSystemMessage(content);
        } finally {
            lock.unlock();
        }
    }

    void persistFailureMessage(int stepsCompleted, String errorDetail) {
        lock.lock();
        try {
            String detail = errorDetail != null ? errorDetail : "unknown error";
            String content = "Task failed: " + detail
                    + " during step " + stepsCompleted;
            persistSystemMessage(content);
        } finally {
            lock.unlock();
        }
    }

    private void flushIteration() {
        if (persistenceFailure.get()) return;
        String previousParent = lastParentId;
        try {
            persistenceBoundary.accept(previousParent, this::persistIteration);
        } catch (Exception failure) {
            lastParentId = previousParent;
            persistenceFailure.set(true);
            resetIteration();
            log.warn("Agent message persistence failed (taskId={})", taskId);
        }
    }

    private void persistIteration() {
        List<AccumulatedToolCall> calls =
                currentAccumulator.getAccumulatedCalls();
        if (calls.isEmpty()) {
            resetIteration();
            return;
        }

        String toolCallsJson =
                ToolLoopOrchestrator.serializeToolCallsForHistory(calls);

        String content = iterationContent.length() > 0
                ? iterationContent.toString() : null;

        try {
            var toolCallMsg = messageService.createMessage(threadId, tenantId,
                    ownerId, MessageRole.ASSISTANT, content, null,
                    toolCallsJson, null, lastParentId, null, modelId,
                    "tool_call", buildMetadataJson());
            lastParentId = toolCallMsg.getId();
        } catch (Exception e) {
            log.warn("Failed to persist tool-call assistant message "
                    + "(taskId={}): {} — skipping {} tool-result messages to avoid orphans",
                    taskId, e.getMessage(), pendingResults.size());
            persistenceFailure.set(true);
            throw new IllegalStateException("Tool call persistence failed", e);
        }

        for (StreamEvent.ToolResultEvent result : pendingResults) {
            try {
                var toolResultMsg = messageService.createMessage(threadId,
                        tenantId, ownerId, MessageRole.TOOL,
                        result.content(), null, null, result.toolCallId(),
                        lastParentId, null, null, result.finishReason(), buildMetadataJson());
                lastParentId = toolResultMsg.getId();
            } catch (Exception e) {
                log.warn("Failed to persist tool-result message "
                        + "(taskId={}, toolCallId={}): {}",
                        taskId, result.toolCallId(), e.getMessage());
                persistenceFailure.set(true);
                throw new IllegalStateException("Tool result persistence failed", e);
            }
        }

        resetIteration();
    }

    private void resetIteration() {
        currentAccumulator =
                new ToolCallAccumulator(maxToolCallsPerIteration);
        pendingResults.clear();
        iterationContent.setLength(0);
        hasToolCallsThisIteration = false;
    }

    private void persistSystemMessage(String content) {
        try {
            persistenceBoundary.accept(lastParentId, () -> {
            var msg = messageService.createMessage(threadId, tenantId, ownerId,
                    MessageRole.ASSISTANT, content, null,
                    null, null, lastParentId, null, modelId,
                    null, buildMetadataJson());
            lastParentId = msg.getId();
            });
        } catch (java.util.concurrent.CancellationException excluded) {
            // The terminal task/transcript retains diagnostics; never change a restored branch.
            log.debug("Terminal agent message excluded from inactive branch (taskId={})", taskId);
        } catch (Exception e) {
            // Terminal messages (cancellation/failure) are critical audit trail —
            // log at error level so operators notice the gap.
            log.error("Failed to persist terminal agent message "
                    + "(taskId={}, threadId={}): {}", taskId, threadId, e.getMessage(), e);
        }
    }

    private String buildMetadataJson() {
        int seq = messageSequence.getAndIncrement();
        return "{\"taskId\":\""
                + escapeJson(taskId)
                + "\",\"agentMode\":true,\"seq\":" + seq + "}";
    }

    private static String escapeJson(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format(Locale.ROOT,
                                "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
