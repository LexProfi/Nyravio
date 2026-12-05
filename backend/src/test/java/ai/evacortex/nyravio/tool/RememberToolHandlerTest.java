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
package ai.evacortex.nyravio.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.llm.AccumulatedToolCall;
import ai.evacortex.nyravio.llm.ToolCallResult;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import ai.evacortex.nyravio.memory.ExtractionMethod;
import ai.evacortex.nyravio.memory.MemoryGroundingService;
import ai.evacortex.nyravio.memory.MemoryGroundingService.GroundingResult;
import ai.evacortex.nyravio.memory.MemoryOperationPolicy;
import ai.evacortex.nyravio.memory.MemoryOperationResult;
import ai.evacortex.nyravio.memory.OriginAuthor;
import ai.evacortex.nyravio.memory.PersonalMemoryService;
import ai.evacortex.nyravio.memory.UserFact;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class RememberToolHandlerTest {

    private PersonalMemoryService memoryService;
    private MemoryOperationPolicy operationPolicy;
    private MemoryGroundingService groundingService;
    private RememberToolHandler handler;

    private final ToolDispatchContext context =
            new ToolDispatchContext(
                    "tenant", "user", "proj", "corr", "conv");

    @BeforeEach
    void setUp() {
        memoryService = mock(PersonalMemoryService.class);
        operationPolicy = mock(MemoryOperationPolicy.class);
        groundingService = mock(MemoryGroundingService.class);
        when(operationPolicy.checkToolOperation("tenant", "conv"))
                .thenReturn(MemoryOperationPolicy.PolicyResult.OK);
        // Default: grounding returns SKIPPED (no preparedUserMessageId in short context)
        when(groundingService.verifySource(any(), any(), any(), any(), any()))
                .thenReturn(GroundingResult.SKIPPED);
        handler = new RememberToolHandler(
                memoryService, operationPolicy, groundingService, new ObjectMapper());
    }

    @Test
    void toolName() {
        assertThat(handler.toolName()).isEqualTo("remember");
    }

    @Test
    void toolDefinitionMatchesName() {
        assertThat(handler.toolDefinition().name())
                .isEqualTo("remember");
    }

    @Test
    void toolDefinitionHasSchema() {
        assertThat(handler.toolDefinition().parametersSchema())
                .contains("fact")
                .contains("category")
                .contains("required");
    }

    @Test
    void executionTypeIsSideEffect() {
        assertThat(handler.executionType())
                .isEqualTo(ToolExecutionType.SIDE_EFFECT);
    }

    @Test
    void executeStoresFactSuccessfully() {
        UserFact stored = new UserFact(
                "tenant", "user", "Prefers Rust", "preference",
                "conv", "proj", null);
        when(memoryService.storeFactV2(
                eq("tenant"), eq("user"), eq("Prefers Rust"),
                eq("preference"), eq("conv"), eq("proj"), isNull(),
                eq(OriginAuthor.ASSISTANT), eq(ExtractionMethod.TOOL_EXTRACTION),
                isNull(), isNull(), isNull()))
                .thenReturn(new MemoryOperationResult.Stored(stored));

        var call = new AccumulatedToolCall(
                0, "c1", "remember",
                "{\"fact\":\"Prefers Rust\",\"category\":\"preference\"}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        String content = ((ToolCallResult.Success) result).content();
        assertThat(content).contains("\"status\":\"stored\"");
        assertThat(content).contains("\"fact\":\"Prefers Rust\"");
        assertThat(content).contains("\"category\":\"preference\"");
    }

    @Test
    void executeWithoutCategoryPassesNull() {
        UserFact stored = new UserFact(
                "tenant", "user", "Likes dogs", "uncategorized",
                "conv", "proj", null);
        when(memoryService.storeFactV2(
                eq("tenant"), eq("user"), eq("Likes dogs"),
                isNull(), eq("conv"), eq("proj"), isNull(),
                eq(OriginAuthor.ASSISTANT), eq(ExtractionMethod.TOOL_EXTRACTION),
                isNull(), isNull(), isNull()))
                .thenReturn(new MemoryOperationResult.Stored(stored));

        var call = new AccumulatedToolCall(
                0, "c2", "remember",
                "{\"fact\":\"Likes dogs\"}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
    }

    @Test
    void executeReturnsFailureWhenFactMissing() {
        var call = new AccumulatedToolCall(
                0, "c3", "remember", "{}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("fact");
        verify(memoryService, never()).storeFactV2(
                any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any());
    }

    @Test
    void executeReturnsFailureWhenFactBlank() {
        var call = new AccumulatedToolCall(
                0, "c4", "remember",
                "{\"fact\":\"  \"}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
    }

    @Test
    void executeReturnsFailureWhenAtCapacity() {
        when(memoryService.storeFactV2(
                any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any()))
                .thenReturn(new MemoryOperationResult.QuotaExceeded(500, 500));

        var call = new AccumulatedToolCall(
                0, "c5", "remember",
                "{\"fact\":\"something\"}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("limit");
    }

    @Test
    void executeReturnsFailureWhenFactIsJsonNull() {
        var call = new AccumulatedToolCall(
                0, "c7", "remember",
                "{\"fact\":null}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("fact");
        verify(memoryService, never()).storeFactV2(
                any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any());
    }

    @Test
    void executeReturnsFailureOnMalformedJson() {
        var call = new AccumulatedToolCall(
                0, "c6", "remember", "not-json");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
    }

    @Test
    void executePreservesCallId() {
        UserFact stored = new UserFact(
                "tenant", "user", "test", "uncategorized",
                "conv", "proj", null);
        when(memoryService.storeFactV2(
                any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any()))
                .thenReturn(new MemoryOperationResult.Stored(stored));

        var call = new AccumulatedToolCall(
                0, "call_42", "remember",
                "{\"fact\":\"test\"}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result.toolCallId()).isEqualTo("call_42");
    }

    @Test
    void executeReturnsFailureWhenPolicyDenies() {
        when(operationPolicy.checkToolOperation("tenant", "conv"))
                .thenReturn(new MemoryOperationPolicy.PolicyResult(
                        false, "Memory storage is currently disabled"));

        var call = new AccumulatedToolCall(
                0, "c10", "remember",
                "{\"fact\":\"Prefers Rust\"}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("disabled");
        verify(memoryService, never()).storeFactV2(
                any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any());
    }

    @Test
    void executeReturnsFailureWhenConversationExtractionDisabled() {
        when(operationPolicy.checkToolOperation("tenant", "conv"))
                .thenReturn(new MemoryOperationPolicy.PolicyResult(
                        false, "Memory extraction is disabled for this conversation"));

        var call = new AccumulatedToolCall(
                0, "c11", "remember",
                "{\"fact\":\"Prefers Rust\"}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("disabled");
    }

    @Test
    void executeReturnsAlreadyAppliedForDuplicate() {
        UserFact existing = new UserFact(
                "tenant", "user", "Prefers Rust", "preference",
                "conv", "proj", null);
        when(memoryService.storeFactV2(
                any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any()))
                .thenReturn(new MemoryOperationResult.AlreadyApplied(existing));

        var call = new AccumulatedToolCall(
                0, "c12", "remember",
                "{\"fact\":\"Prefers Rust\",\"category\":\"preference\"}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        String content = ((ToolCallResult.Success) result).content();
        assertThat(content).contains("\"status\":\"already_known\"");
        assertThat(content).contains("\"fact\":\"Prefers Rust\"");
    }

    @Test
    void executeReturnsFailureWhenUnauthorizedForProject() {
        when(memoryService.storeFactV2(
                any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any()))
                .thenReturn(new MemoryOperationResult.Unauthorized("no access to project"));

        var call = new AccumulatedToolCall(
                0, "c14", "remember",
                "{\"fact\":\"project secret\"}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("not authorized");
    }

    @Test
    void executeReturnsQuotaExceededWhenFull() {
        when(memoryService.storeFactV2(
                any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any()))
                .thenReturn(new MemoryOperationResult.QuotaExceeded(500, 500));

        var call = new AccumulatedToolCall(
                0, "c13", "remember",
                "{\"fact\":\"one more fact\"}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("500/500");
    }

    // ── Provenance & grounding tests ────────────────────────────────────

    @Test
    void executeWithHighRelevance_setsUserOrigin() {
        var contextWithMsg = context.withPreparedUserMessageId("msg-42");
        when(groundingService.verifySource("msg-42", "tenant", "user", "conv",
                "I like Java"))
                .thenReturn(GroundingResult.validWithRelevance("msg-42", 0.8f));

        UserFact stored = new UserFact(
                "tenant", "user", "I like Java", "preference",
                "conv", "proj", null);
        when(memoryService.storeFactV2(
                eq("tenant"), eq("user"), eq("I like Java"),
                eq("preference"), eq("conv"), eq("proj"), isNull(),
                eq(OriginAuthor.USER), eq(ExtractionMethod.TOOL_EXTRACTION),
                eq("msg:msg-42"), eq("msg-42"), eq("conv")))
                .thenReturn(new MemoryOperationResult.Stored(stored));

        var call = new AccumulatedToolCall(
                0, "c20", "remember",
                "{\"fact\":\"I like Java\",\"category\":\"preference\"}");

        ToolCallResult result = handler.execute(call, contextWithMsg).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        verify(memoryService).storeFactV2(
                any(), any(), any(), any(), any(), any(), any(),
                eq(OriginAuthor.USER), any(), eq("msg:msg-42"),
                eq("msg-42"), eq("conv"));
    }

    @Test
    void executeWithLowRelevance_keepsAssistantOrigin() {
        var contextWithMsg = context.withPreparedUserMessageId("msg-42");
        when(groundingService.verifySource("msg-42", "tenant", "user", "conv",
                "User is a database expert"))
                .thenReturn(GroundingResult.validWithRelevance("msg-42", 0.1f));

        UserFact stored = new UserFact(
                "tenant", "user", "User is a database expert", "preference",
                "conv", "proj", null);
        when(memoryService.storeFactV2(
                eq("tenant"), eq("user"), eq("User is a database expert"),
                eq("preference"), eq("conv"), eq("proj"), isNull(),
                eq(OriginAuthor.ASSISTANT), eq(ExtractionMethod.TOOL_EXTRACTION),
                eq("msg:msg-42"), eq("msg-42"), eq("conv")))
                .thenReturn(new MemoryOperationResult.Stored(stored));

        var call = new AccumulatedToolCall(
                0, "c20b", "remember",
                "{\"fact\":\"User is a database expert\",\"category\":\"preference\"}");

        ToolCallResult result = handler.execute(call, contextWithMsg).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        verify(memoryService).storeFactV2(
                any(), any(), any(), any(), any(), any(), any(),
                eq(OriginAuthor.ASSISTANT), any(), eq("msg:msg-42"),
                eq("msg-42"), eq("conv"));
    }

    @Test
    void executeWithNullRelevance_keepsAssistantOrigin() {
        var contextWithMsg = context.withPreparedUserMessageId("msg-42");
        when(groundingService.verifySource("msg-42", "tenant", "user", "conv",
                "I like Python"))
                .thenReturn(GroundingResult.valid("msg-42"));

        UserFact stored = new UserFact(
                "tenant", "user", "I like Python", "preference",
                "conv", "proj", null);
        when(memoryService.storeFactV2(
                eq("tenant"), eq("user"), eq("I like Python"),
                eq("preference"), eq("conv"), eq("proj"), isNull(),
                eq(OriginAuthor.ASSISTANT), eq(ExtractionMethod.TOOL_EXTRACTION),
                eq("msg:msg-42"), eq("msg-42"), eq("conv")))
                .thenReturn(new MemoryOperationResult.Stored(stored));

        var call = new AccumulatedToolCall(
                0, "c20c", "remember",
                "{\"fact\":\"I like Python\",\"category\":\"preference\"}");

        ToolCallResult result = handler.execute(call, contextWithMsg).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        verify(memoryService).storeFactV2(
                any(), any(), any(), any(), any(), any(), any(),
                eq(OriginAuthor.ASSISTANT), any(), eq("msg:msg-42"),
                eq("msg-42"), eq("conv"));
    }

    @Test
    void executeWithoutPreparedMessageId_keepsAssistantOrigin() {
        // Default context has no preparedUserMessageId (null).
        // Grounding returns SKIPPED → sourceMessageId is null → origin stays ASSISTANT.
        when(groundingService.verifySource(isNull(), eq("tenant"), eq("user"),
                eq("conv"), eq("I like Python")))
                .thenReturn(GroundingResult.SKIPPED);

        UserFact stored = new UserFact(
                "tenant", "user", "I like Python", "preference",
                "conv", "proj", null);
        when(memoryService.storeFactV2(
                any(), any(), any(), any(), any(), any(), any(),
                eq(OriginAuthor.ASSISTANT), any(), isNull(), isNull(), isNull()))
                .thenReturn(new MemoryOperationResult.Stored(stored));

        var call = new AccumulatedToolCall(
                0, "c21", "remember",
                "{\"fact\":\"I like Python\",\"category\":\"preference\"}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        verify(memoryService).storeFactV2(
                any(), any(), any(), any(), any(), any(), any(),
                eq(OriginAuthor.ASSISTANT), any(), isNull(), isNull(), isNull());
    }

    @Test
    void executeWithFailedGrounding_returnsFailure() {
        var contextWithMsg = context.withPreparedUserMessageId("bad-msg");
        when(groundingService.verifySource("bad-msg", "tenant", "user", "conv",
                "I like Java"))
                .thenReturn(GroundingResult.failed("source message not found"));

        var call = new AccumulatedToolCall(
                0, "c22", "remember",
                "{\"fact\":\"I like Java\"}");

        ToolCallResult result = handler.execute(call, contextWithMsg).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("Cannot ground fact")
                .contains("source message not found");
        verify(memoryService, never()).storeFactV2(
                any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any());
    }

    @Test
    void executeWithResurrectionBlocked_returnsBlockedStatus() {
        when(memoryService.storeFactV2(
                any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any()))
                .thenReturn(new MemoryOperationResult.ResurrectionBlocked("fact-old"));

        var call = new AccumulatedToolCall(
                0, "c23", "remember",
                "{\"fact\":\"forgotten fact\"}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        String content = ((ToolCallResult.Success) result).content();
        assertThat(content).contains("\"status\":\"resurrection_blocked\"");
    }
}
