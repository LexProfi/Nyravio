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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.llm.AccumulatedToolCall;
import ai.evacortex.nyravio.llm.ToolCallResult;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import ai.evacortex.nyravio.memory.MemoryGroundingService;
import ai.evacortex.nyravio.memory.MemoryOperationPolicy;
import ai.evacortex.nyravio.memory.MemoryOperationResult;
import ai.evacortex.nyravio.memory.OriginAuthor;
import ai.evacortex.nyravio.memory.PersonalMemoryService;
import ai.evacortex.nyravio.memory.StoreFactCommand;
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
            new ToolDispatchContext("t1", "u1", "proj", "corr-1", "conv-1")
                    .withPreparedUserMessageId("prepared-msg-1");

    @BeforeEach
    void setUp() {
        memoryService = mock(PersonalMemoryService.class);
        operationPolicy = mock(MemoryOperationPolicy.class);
        groundingService = mock(MemoryGroundingService.class);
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
        when(operationPolicy.checkAutoExtraction(anyString(), anyString()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(true, null));
        when(groundingService.verifySource(anyString(), anyString(), anyString(), anyString(), anyString(), any()))
                .thenReturn(new MemoryGroundingService.GroundingResult(
                        true, null, "msg-1", OriginAuthor.USER, 0));

        UserFact stored = mock(UserFact.class);
        when(memoryService.storeFact(any(StoreFactCommand.class)))
                .thenReturn(new MemoryOperationResult.Stored(stored));

        var call = new AccumulatedToolCall(
                0, "c1", "remember",
                "{\"fact\":\"Prefers Rust\",\"category\":\"preference\"}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        assertThat(((ToolCallResult.Success) result).content()).isEqualTo("stored");
    }

    @Test
    void executeWithoutCategoryPassesNull() {
        when(operationPolicy.checkAutoExtraction(anyString(), anyString()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(true, null));
        when(groundingService.verifySource(anyString(), anyString(), anyString(), anyString(), anyString(), any()))
                .thenReturn(new MemoryGroundingService.GroundingResult(
                        true, null, "msg-1", OriginAuthor.USER, 0));

        UserFact stored = mock(UserFact.class);
        when(memoryService.storeFact(any(StoreFactCommand.class)))
                .thenReturn(new MemoryOperationResult.Stored(stored));

        var call = new AccumulatedToolCall(
                0, "c2", "remember",
                "{\"fact\":\"Likes dogs\"}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
    }

    @Test
    void executeReturnsFailureWhenFactMissing() {
        when(operationPolicy.checkAutoExtraction(anyString(), anyString()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(true, null));

        var call = new AccumulatedToolCall(
                0, "c3", "remember", "{}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("fact");
        verify(memoryService, never()).storeFact(any(StoreFactCommand.class));
    }

    @Test
    void executeReturnsFailureWhenFactBlank() {
        when(operationPolicy.checkAutoExtraction(anyString(), anyString()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(true, null));

        var call = new AccumulatedToolCall(
                0, "c4", "remember",
                "{\"fact\":\"  \"}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
    }

    @Test
    void executeReturnsFailureWhenAtCapacity() {
        when(operationPolicy.checkAutoExtraction(anyString(), anyString()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(true, null));
        when(groundingService.verifySource(anyString(), anyString(), anyString(), anyString(), anyString(), any()))
                .thenReturn(new MemoryGroundingService.GroundingResult(
                        true, null, "msg-1", OriginAuthor.USER, 0));
        when(memoryService.storeFact(any(StoreFactCommand.class)))
                .thenReturn(new MemoryOperationResult.QuotaExceeded(500, 500));

        var call = new AccumulatedToolCall(
                0, "c5", "remember",
                "{\"fact\":\"something\"}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .isEqualTo("memory:quota_exceeded");
    }

    @Test
    void executeReturnsFailureWhenFactIsJsonNull() {
        when(operationPolicy.checkAutoExtraction(anyString(), anyString()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(true, null));

        var call = new AccumulatedToolCall(
                0, "c7", "remember",
                "{\"fact\":null}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("fact");
        verify(memoryService, never()).storeFact(any(StoreFactCommand.class));
    }

    @Test
    void executeReturnsFailureOnMalformedJson() {
        when(operationPolicy.checkAutoExtraction(anyString(), anyString()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(true, null));

        var call = new AccumulatedToolCall(
                0, "c6", "remember", "not-json");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
    }

    @Test
    void executePreservesCallId() {
        when(operationPolicy.checkAutoExtraction(anyString(), anyString()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(true, null));
        when(groundingService.verifySource(anyString(), anyString(), anyString(), anyString(), anyString(), any()))
                .thenReturn(new MemoryGroundingService.GroundingResult(
                        true, null, "msg-1", OriginAuthor.USER, 0));
        when(memoryService.storeFact(any(StoreFactCommand.class)))
                .thenReturn(new MemoryOperationResult.QuotaExceeded(500, 500));

        var call = new AccumulatedToolCall(
                0, "call_42", "remember",
                "{\"fact\":\"test\"}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result.toolCallId()).isEqualTo("call_42");
    }

    @Test
    void invalidRelationCannotFallBackToAnIndependentWrite() {
        when(operationPolicy.checkAutoExtraction(anyString(), anyString()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(true, null));
        for (String args : java.util.List.of("{\"fact\":true}", "{\"fact\":\"A\",\"origin_hint\":\"guess\"}",
                "{\"fact\":\"A\",\"relation\":{\"type\":\"unknown\"}}", "{\"fact\":\"A\",\"relation\":{}}")) {
            var call = new AccumulatedToolCall(0, "c", "remember", args);
            assertThat(handler.execute(call, context).join()).isInstanceOf(ToolCallResult.Failure.class);
        }
        org.mockito.Mockito.verifyNoInteractions(groundingService, memoryService);
    }
}
