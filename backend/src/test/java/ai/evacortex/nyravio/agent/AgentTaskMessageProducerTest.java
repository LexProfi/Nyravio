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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.chat.ChatMessage;
import ai.evacortex.nyravio.chat.MessageRole;
import ai.evacortex.nyravio.chat.MessageService;
import ai.evacortex.nyravio.llm.FinishReason;
import ai.evacortex.nyravio.llm.StatusPhase;
import ai.evacortex.nyravio.llm.StreamEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AgentTaskMessageProducerTest {

    private static final String THREAD = "thread-1";
    private static final String TENANT = "tenant-1";
    private static final String OWNER = "user-1";
    private static final String TASK = "task-1";
    private static final String MODEL = "gpt-4o";

    @Mock private MessageService messageService;

    private AgentTaskMessageProducer producer;

    @BeforeEach
    void setUp() {
        producer = new AgentTaskMessageProducer(
                messageService, THREAD, TENANT, OWNER, TASK, MODEL, 64);
        lenient().when(messageService.createMessage(anyString(),
                anyString(), anyString(), any(MessageRole.class),
                any(), any(), any(), any(), any(), any(), any(),
                any(), any()))
                .thenReturn(new ChatMessage(THREAD, TENANT,
                        MessageRole.ASSISTANT, "stub", "text/plain"));
    }

    @Test
    void flushesToolCallAndResultMessagesOnIterationComplete() {
        producer.observe(new StreamEvent.ToolCallDelta(
                0, "tc-1", "search", "{\"q\":\"test\"}"));
        producer.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));
        producer.observe(new StreamEvent.ToolResultEvent(
                "tc-1", "5 results"));
        producer.observe(new StreamEvent.StatusEvent(
                null, "tool_execution",
                "Tool execution completed", StatusPhase.COMPLETED));

        ArgumentCaptor<MessageRole> roleCaptor =
                ArgumentCaptor.forClass(MessageRole.class);
        ArgumentCaptor<String> toolCallsCaptor =
                ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> toolCallIdCaptor =
                ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> contentCaptor =
                ArgumentCaptor.forClass(String.class);

        verify(messageService, times(2)).createMessage(
                eq(THREAD), eq(TENANT), eq(OWNER),
                roleCaptor.capture(), contentCaptor.capture(),
                isNull(), toolCallsCaptor.capture(),
                toolCallIdCaptor.capture(), any(), isNull(),
                any(), any(), anyString());

        assertThat(roleCaptor.getAllValues().get(0))
                .isEqualTo(MessageRole.ASSISTANT);
        assertThat(roleCaptor.getAllValues().get(1))
                .isEqualTo(MessageRole.TOOL);

        assertThat(toolCallsCaptor.getAllValues().get(0))
                .contains("\"name\":\"search\"");
        assertThat(toolCallIdCaptor.getAllValues().get(1))
                .isEqualTo("tc-1");
        assertThat(contentCaptor.getAllValues().get(1))
                .isEqualTo("5 results");
    }

    @Test
    void handlesMultipleToolCallsPerIteration() {
        producer.observe(new StreamEvent.ToolCallDelta(
                0, "tc-1", "search", "{\"q\":\"a\"}"));
        producer.observe(new StreamEvent.ToolCallDelta(
                1, "tc-2", "fetch", "{\"url\":\"b\"}"));
        producer.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));
        producer.observe(new StreamEvent.ToolResultEvent(
                "tc-1", "result-a"));
        producer.observe(new StreamEvent.ToolResultEvent(
                "tc-2", "result-b"));
        producer.observe(new StreamEvent.StatusEvent(
                null, "tool_execution",
                "Tool execution completed", StatusPhase.COMPLETED));

        ArgumentCaptor<MessageRole> roleCaptor =
                ArgumentCaptor.forClass(MessageRole.class);
        verify(messageService, times(3)).createMessage(
                eq(THREAD), eq(TENANT), eq(OWNER),
                roleCaptor.capture(), any(), isNull(),
                any(), any(), any(), isNull(),
                any(), any(), anyString());

        assertThat(roleCaptor.getAllValues().get(0))
                .isEqualTo(MessageRole.ASSISTANT);
        assertThat(roleCaptor.getAllValues().get(1))
                .isEqualTo(MessageRole.TOOL);
        assertThat(roleCaptor.getAllValues().get(2))
                .isEqualTo(MessageRole.TOOL);
    }

    @Test
    void handlesMultipleIterations() {
        emitFullIteration("tc-1", "search", "result-1");
        emitFullIteration("tc-2", "fetch", "result-2");

        verify(messageService, times(4)).createMessage(
                eq(THREAD), eq(TENANT), eq(OWNER),
                any(MessageRole.class), any(), isNull(),
                any(), any(), any(), isNull(),
                any(), any(), anyString());
    }

    @Test
    void includesNarrationContentInToolCallMessage() {
        producer.observe(new StreamEvent.ContentDelta(
                "Let me search for that."));
        producer.observe(new StreamEvent.ToolCallDelta(
                0, "tc-1", "search", "{\"q\":\"test\"}"));
        producer.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));
        producer.observe(new StreamEvent.ToolResultEvent(
                "tc-1", "found"));
        producer.observe(new StreamEvent.StatusEvent(
                null, "tool_execution",
                "Tool execution completed", StatusPhase.COMPLETED));

        ArgumentCaptor<String> contentCaptor =
                ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> toolCallsCaptor =
                ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MessageRole> roleCaptor =
                ArgumentCaptor.forClass(MessageRole.class);

        verify(messageService, times(2)).createMessage(
                eq(THREAD), eq(TENANT), eq(OWNER),
                roleCaptor.capture(), contentCaptor.capture(),
                isNull(), toolCallsCaptor.capture(),
                any(), any(), isNull(), any(), any(), anyString());

        assertThat(contentCaptor.getAllValues().get(0))
                .isEqualTo("Let me search for that.");
        assertThat(toolCallsCaptor.getAllValues().get(0))
                .contains("\"name\":\"search\"");
    }

    @Test
    void doesNotAccumulateContentAfterToolCallsStart() {
        producer.observe(new StreamEvent.ToolCallDelta(
                0, "tc-1", "search", "{\"q\":\"test\"}"));
        producer.observe(new StreamEvent.ContentDelta(
                "Should be ignored"));
        producer.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));
        producer.observe(new StreamEvent.ToolResultEvent(
                "tc-1", "found"));
        producer.observe(new StreamEvent.StatusEvent(
                null, "tool_execution",
                "Tool execution completed", StatusPhase.COMPLETED));

        ArgumentCaptor<String> contentCaptor =
                ArgumentCaptor.forClass(String.class);
        verify(messageService, times(2)).createMessage(
                eq(THREAD), eq(TENANT), eq(OWNER),
                any(MessageRole.class), contentCaptor.capture(),
                isNull(), any(), any(), any(), isNull(),
                any(), any(), anyString());

        assertThat(contentCaptor.getAllValues().get(0)).isNull();
    }

    @Test
    void persistsCancellationMessage() {
        producer.persistCancellationMessage(7, null);

        ArgumentCaptor<String> contentCaptor =
                ArgumentCaptor.forClass(String.class);
        verify(messageService).createMessage(
                eq(THREAD), eq(TENANT), eq(OWNER),
                eq(MessageRole.ASSISTANT),
                contentCaptor.capture(), isNull(),
                isNull(), isNull(), isNull(), isNull(),
                eq(MODEL), isNull(), anyString());

        assertThat(contentCaptor.getValue())
                .isEqualTo("Task cancelled by user after 7 steps");
    }

    @Test
    void persistsCancellationMessageWithReason() {
        producer.persistCancellationMessage(3, "Approval timed out");

        ArgumentCaptor<String> contentCaptor =
                ArgumentCaptor.forClass(String.class);
        verify(messageService).createMessage(
                eq(THREAD), eq(TENANT), eq(OWNER),
                eq(MessageRole.ASSISTANT),
                contentCaptor.capture(), isNull(),
                isNull(), isNull(), isNull(), isNull(),
                eq(MODEL), isNull(), anyString());

        assertThat(contentCaptor.getValue())
                .isEqualTo("Task cancelled by user after 3 steps: "
                        + "Approval timed out");
    }

    @Test
    void persistsFailureMessage() {
        producer.persistFailureMessage(4,
                "model provider became unavailable");

        ArgumentCaptor<String> contentCaptor =
                ArgumentCaptor.forClass(String.class);
        verify(messageService).createMessage(
                eq(THREAD), eq(TENANT), eq(OWNER),
                eq(MessageRole.ASSISTANT),
                contentCaptor.capture(), isNull(),
                isNull(), isNull(), isNull(), isNull(),
                eq(MODEL), isNull(), anyString());

        assertThat(contentCaptor.getValue()).isEqualTo(
                "Task failed: model provider became unavailable "
                        + "during step 4");
    }

    @Test
    void metadataIncludesTaskIdAndSequence() {
        producer.observe(new StreamEvent.ToolCallDelta(
                0, "tc-1", "search", "{}"));
        producer.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));
        producer.observe(new StreamEvent.ToolResultEvent(
                "tc-1", "ok"));
        producer.observe(new StreamEvent.StatusEvent(
                null, "tool_execution",
                "Tool execution completed", StatusPhase.COMPLETED));

        ArgumentCaptor<String> metadataCaptor =
                ArgumentCaptor.forClass(String.class);
        verify(messageService, times(2)).createMessage(
                anyString(), anyString(), anyString(),
                any(MessageRole.class), any(), any(),
                any(), any(), any(), any(), any(), any(),
                metadataCaptor.capture());

        String assistantMeta = metadataCaptor.getAllValues().get(0);
        assertThat(assistantMeta).contains("\"taskId\":\"task-1\"");
        assertThat(assistantMeta).contains("\"agentMode\":true");
        assertThat(assistantMeta).contains("\"seq\":0");

        String toolMeta = metadataCaptor.getAllValues().get(1);
        assertThat(toolMeta).contains("\"seq\":1");
    }

    @Test
    void ignoresNonToolIterationEvents() {
        producer.observe(new StreamEvent.ContentDelta("Hello"));
        producer.observe(new StreamEvent.ThinkingDelta("Thinking..."));
        producer.observe(new StreamEvent.FinishEvent(
                FinishReason.STOP, null));

        verify(messageService, never()).createMessage(
                anyString(), anyString(), anyString(),
                any(MessageRole.class), any(), any(),
                any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void toleratesMessageServiceFailure() {
        doThrow(new RuntimeException("DB down"))
                .when(messageService).createMessage(
                        anyString(), anyString(), anyString(),
                        any(MessageRole.class), any(), any(),
                        any(), any(), any(), any(), any(), any(),
                        any());

        producer.observe(new StreamEvent.ToolCallDelta(
                0, "tc-1", "search", "{}"));
        producer.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));
        producer.observe(new StreamEvent.ToolResultEvent(
                "tc-1", "ok"));
        producer.observe(new StreamEvent.StatusEvent(
                null, "tool_execution",
                "Tool execution completed", StatusPhase.COMPLETED));
    }

    @Test
    void toolCallPersistenceFailureSetsFlag() {
        doThrow(new RuntimeException("DB down"))
                .when(messageService).createMessage(
                        anyString(), anyString(), anyString(),
                        eq(MessageRole.ASSISTANT), any(), any(),
                        any(), any(), any(), any(), any(), any(),
                        any());

        assertThat(producer.hasPersistenceFailure()).isFalse();

        producer.observe(new StreamEvent.ToolCallDelta(
                0, "tc-1", "search", "{}"));
        producer.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));
        producer.observe(new StreamEvent.ToolResultEvent(
                "tc-1", "ok"));
        producer.observe(new StreamEvent.StatusEvent(
                null, "tool_execution",
                "Tool execution completed", StatusPhase.COMPLETED));

        assertThat(producer.hasPersistenceFailure()).isTrue();
    }

    @Test
    void toolResultPersistenceFailureSetsFlag() {
        // First call (ASSISTANT tool-call) succeeds, second call (TOOL result) fails
        ChatMessage toolCallMsg = new ChatMessage(THREAD, TENANT,
                MessageRole.ASSISTANT, "stub", "text/plain");
        when(messageService.createMessage(anyString(), anyString(),
                anyString(), eq(MessageRole.ASSISTANT), any(), any(),
                any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(toolCallMsg);
        doThrow(new RuntimeException("DB down"))
                .when(messageService).createMessage(
                        anyString(), anyString(), anyString(),
                        eq(MessageRole.TOOL), any(), any(),
                        any(), any(), any(), any(), any(), any(),
                        any());

        assertThat(producer.hasPersistenceFailure()).isFalse();

        producer.observe(new StreamEvent.ToolCallDelta(
                0, "tc-1", "search", "{}"));
        producer.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));
        producer.observe(new StreamEvent.ToolResultEvent(
                "tc-1", "ok"));
        producer.observe(new StreamEvent.StatusEvent(
                null, "tool_execution",
                "Tool execution completed", StatusPhase.COMPLETED));

        assertThat(producer.hasPersistenceFailure()).isTrue();
    }

    @Test
    void persistenceFailureFlagIsMonotonic() {
        // First iteration fails, second succeeds — flag stays true
        java.util.concurrent.atomic.AtomicInteger callCount =
                new java.util.concurrent.atomic.AtomicInteger(0);
        when(messageService.createMessage(anyString(), anyString(),
                anyString(), eq(MessageRole.ASSISTANT), any(), any(),
                any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(inv -> {
                    if (callCount.getAndIncrement() == 0) {
                        throw new RuntimeException("DB down");
                    }
                    return new ChatMessage(THREAD, TENANT,
                            MessageRole.ASSISTANT, "stub", "text/plain");
                });

        // First iteration — fails
        emitFullIteration("tc-1", "search", "result-1");
        assertThat(producer.hasPersistenceFailure()).isTrue();

        // Second iteration — succeeds, but flag stays true
        lenient().when(messageService.createMessage(anyString(), anyString(),
                anyString(), eq(MessageRole.TOOL), any(), any(),
                any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new ChatMessage(THREAD, TENANT,
                        MessageRole.TOOL, "stub", "text/plain"));
        emitFullIteration("tc-2", "fetch", "result-2");
        assertThat(producer.hasPersistenceFailure()).isTrue();
    }

    @Test
    void successfulIterationDoesNotSetPersistenceFailure() {
        emitFullIteration("tc-1", "search", "result-1");
        assertThat(producer.hasPersistenceFailure()).isFalse();
    }

    @Test
    void flushRemainingPersistsBufferedIteration() {
        producer.observe(new StreamEvent.ToolCallDelta(
                0, "tc-1", "search", "{}"));
        producer.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));
        producer.observe(new StreamEvent.ToolResultEvent(
                "tc-1", "ok"));

        verify(messageService, never()).createMessage(
                anyString(), anyString(), anyString(),
                any(MessageRole.class), any(), any(),
                any(), any(), any(), any(), any(), any(), any());

        producer.flushRemaining();

        verify(messageService, times(2)).createMessage(
                eq(THREAD), eq(TENANT), eq(OWNER),
                any(MessageRole.class), any(), isNull(),
                any(), any(), any(), isNull(),
                any(), any(), anyString());
    }

    @Test
    void persistsCancellationMessageFiltersUserCancelledReason() {
        producer.persistCancellationMessage(5, "User cancelled");

        ArgumentCaptor<String> contentCaptor =
                ArgumentCaptor.forClass(String.class);
        verify(messageService).createMessage(
                eq(THREAD), eq(TENANT), eq(OWNER),
                eq(MessageRole.ASSISTANT),
                contentCaptor.capture(), isNull(),
                isNull(), isNull(), isNull(), isNull(),
                eq(MODEL), isNull(), anyString());

        assertThat(contentCaptor.getValue())
                .isEqualTo("Task cancelled by user after 5 steps");
        assertThat(contentCaptor.getValue())
                .doesNotContain("User cancelled");
    }

    @Test
    void persistsFailureMessageWithNullDetail() {
        producer.persistFailureMessage(2, null);

        ArgumentCaptor<String> contentCaptor =
                ArgumentCaptor.forClass(String.class);
        verify(messageService).createMessage(
                eq(THREAD), eq(TENANT), eq(OWNER),
                eq(MessageRole.ASSISTANT),
                contentCaptor.capture(), isNull(),
                isNull(), isNull(), isNull(), isNull(),
                eq(MODEL), isNull(), anyString());

        assertThat(contentCaptor.getValue())
                .isEqualTo("Task failed: unknown error during step 2");
    }

    @Test
    void flushRemainingWithNothingBufferedIsNoOp() {
        producer.flushRemaining();

        verify(messageService, never()).createMessage(
                anyString(), anyString(), anyString(),
                any(MessageRole.class), any(), any(),
                any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void flushRemainingPersistsToolCallsEvenWithoutResults() {
        producer.observe(new StreamEvent.ToolCallDelta(
                0, "tc-1", "search", "{\"q\":\"test\"}"));
        producer.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));

        producer.flushRemaining();

        ArgumentCaptor<MessageRole> roleCaptor =
                ArgumentCaptor.forClass(MessageRole.class);
        ArgumentCaptor<String> toolCallsCaptor =
                ArgumentCaptor.forClass(String.class);
        verify(messageService).createMessage(
                eq(THREAD), eq(TENANT), eq(OWNER),
                roleCaptor.capture(), any(), isNull(),
                toolCallsCaptor.capture(), any(), any(), isNull(),
                any(), any(), anyString());

        assertThat(roleCaptor.getValue())
                .isEqualTo(MessageRole.ASSISTANT);
        assertThat(toolCallsCaptor.getValue())
                .contains("\"name\":\"search\"");
    }

    @Test
    void duplicateStatusEventDoesNotDoubleFlush() {
        producer.observe(new StreamEvent.ToolCallDelta(
                0, "tc-1", "search", "{}"));
        producer.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));
        producer.observe(new StreamEvent.ToolResultEvent(
                "tc-1", "ok"));
        producer.observe(new StreamEvent.StatusEvent(
                null, "tool_execution",
                "Tool execution completed", StatusPhase.COMPLETED));
        producer.observe(new StreamEvent.StatusEvent(
                null, "tool_execution",
                "Tool execution completed", StatusPhase.COMPLETED));

        verify(messageService, times(2)).createMessage(
                eq(THREAD), eq(TENANT), eq(OWNER),
                any(MessageRole.class), any(), isNull(),
                any(), any(), any(), isNull(),
                any(), any(), anyString());
    }

    @Test
    void chainsParentMessageIdThroughMessages() {
        ChatMessage first = new ChatMessage(THREAD, TENANT,
                MessageRole.ASSISTANT, "stub", "text/plain");
        ChatMessage second = new ChatMessage(THREAD, TENANT,
                MessageRole.TOOL, "stub", "text/plain");
        when(messageService.createMessage(anyString(), anyString(),
                anyString(), any(MessageRole.class), any(), any(),
                any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(first, second);

        producer.setInitialParentId("user-msg-1");

        producer.observe(new StreamEvent.ToolCallDelta(
                0, "tc-1", "search", "{\"q\":\"test\"}"));
        producer.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));
        producer.observe(new StreamEvent.ToolResultEvent(
                "tc-1", "5 results"));
        producer.observe(new StreamEvent.StatusEvent(
                null, "tool_execution",
                "Tool execution completed", StatusPhase.COMPLETED));

        ArgumentCaptor<String> parentCaptor =
                ArgumentCaptor.forClass(String.class);
        verify(messageService, times(2)).createMessage(
                eq(THREAD), eq(TENANT), eq(OWNER),
                any(MessageRole.class), any(), isNull(),
                any(), any(), parentCaptor.capture(), isNull(),
                any(), any(), anyString());

        // First message (tool-call) has user message as parent
        assertThat(parentCaptor.getAllValues().get(0))
                .isEqualTo("user-msg-1");
        // Second message (tool-result) has tool-call message as parent
        assertThat(parentCaptor.getAllValues().get(1))
                .isEqualTo(first.getId());
    }

    private void emitFullIteration(String toolCallId, String toolName,
                                   String result) {
        producer.observe(new StreamEvent.ToolCallDelta(
                0, toolCallId, toolName, "{}"));
        producer.observe(new StreamEvent.FinishEvent(
                FinishReason.TOOL_CALL, null));
        producer.observe(new StreamEvent.ToolResultEvent(
                toolCallId, result));
        producer.observe(new StreamEvent.StatusEvent(
                null, "tool_execution",
                "Tool execution completed", StatusPhase.COMPLETED));
    }
}
