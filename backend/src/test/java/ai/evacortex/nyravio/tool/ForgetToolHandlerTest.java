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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.llm.AccumulatedToolCall;
import ai.evacortex.nyravio.llm.ToolCallResult;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import ai.evacortex.nyravio.memory.MemoryOperationPolicy;
import ai.evacortex.nyravio.memory.MemoryOperationResult;
import ai.evacortex.nyravio.memory.PersonalMemoryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class ForgetToolHandlerTest {

    private static final String PROJECT = "proj-1";

    private PersonalMemoryService memoryService;
    private MemoryOperationPolicy operationPolicy;
    private ForgetToolHandler handler;

    private final ToolDispatchContext globalContext =
            new ToolDispatchContext(
                    "tenant", "user", null, "corr", "conv");

    private final ToolDispatchContext projectContext =
            new ToolDispatchContext(
                    "tenant", "user", PROJECT, "corr", "conv");

    @BeforeEach
    void setUp() {
        memoryService = mock(PersonalMemoryService.class);
        operationPolicy = mock(MemoryOperationPolicy.class);
        handler = new ForgetToolHandler(
                memoryService, operationPolicy, new ObjectMapper());
    }

    @Test
    void toolName() {
        assertThat(handler.toolName()).isEqualTo("forget");
    }

    @Test
    void toolDefinitionMatchesName() {
        assertThat(handler.toolDefinition().name())
                .isEqualTo("forget");
    }

    @Test
    void toolDefinitionHasSchema() {
        assertThat(handler.toolDefinition().parametersSchema())
                .contains("description")
                .contains("required");
    }

    @Test
    void executionTypeIsSideEffect() {
        assertThat(handler.executionType())
                .isEqualTo(ToolExecutionType.SIDE_EFFECT);
    }

    @Test
    void executeForgetsSuccessfully() {
        when(operationPolicy.checkAutoExtraction(anyString(), anyString()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(true, null));
        when(memoryService.forgetByDescription(
                eq("tenant"), eq("user"), isNull(), eq("my email"),
                anyString(), anyString(), isNull(), any()))
                .thenReturn(new MemoryOperationResult.Forgotten(1));

        var call = new AccumulatedToolCall(
                0, "c1", "forget",
                "{\"description\":\"my email\"}");

        ToolCallResult result = handler.execute(call, globalContext).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        assertThat(((ToolCallResult.Success) result).content()).isEqualTo("forgotten");
    }

    @Test
    void executeReturnsSuccessEvenOnZeroMatches() {
        when(operationPolicy.checkAutoExtraction(anyString(), anyString()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(true, null));
        when(memoryService.forgetByDescription(
                eq("tenant"), eq("user"), isNull(), eq("nonexistent"),
                anyString(), anyString(), isNull(), any()))
                .thenReturn(new MemoryOperationResult.NoMatches());

        var call = new AccumulatedToolCall(
                0, "c2", "forget",
                "{\"description\":\"nonexistent\"}");

        ToolCallResult result = handler.execute(call, globalContext).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
    }

    @Test
    void executeReturnsFailureWhenDescriptionMissing() {
        when(operationPolicy.checkAutoExtraction(anyString(), anyString()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(true, null));

        var call = new AccumulatedToolCall(
                0, "c3", "forget", "{}");

        ToolCallResult result = handler.execute(call, globalContext).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("description");
        verify(memoryService, never()).forgetByDescription(
                any(), any(), any(), any(), any(), any(), isNull(), any());
    }

    @Test
    void executeReturnsFailureWhenDescriptionBlank() {
        when(operationPolicy.checkAutoExtraction(anyString(), anyString()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(true, null));

        var call = new AccumulatedToolCall(
                0, "c4", "forget",
                "{\"description\":\"  \"}");

        ToolCallResult result = handler.execute(call, globalContext).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
    }

    @Test
    void executeReturnsFailureWhenDescriptionIsJsonNull() {
        when(operationPolicy.checkAutoExtraction(anyString(), anyString()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(true, null));

        var call = new AccumulatedToolCall(
                0, "c6", "forget",
                "{\"description\":null}");

        ToolCallResult result = handler.execute(call, globalContext).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("description");
        verify(memoryService, never()).forgetByDescription(
                any(), any(), any(), any(), any(), any(), isNull(), any());
    }

    @Test
    void executeReturnsFailureOnMalformedJson() {
        when(operationPolicy.checkAutoExtraction(anyString(), anyString()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(true, null));

        var call = new AccumulatedToolCall(
                0, "c5", "forget", "not-json");

        ToolCallResult result = handler.execute(call, globalContext).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
    }

    @Test
    void executePreservesCallId() {
        when(operationPolicy.checkAutoExtraction(anyString(), anyString()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(true, null));
        when(memoryService.forgetByDescription(
                any(), any(), any(), any(), any(), any(), isNull(), any()))
                .thenReturn(new MemoryOperationResult.NoMatches());

        var call = new AccumulatedToolCall(
                0, "call_99", "forget",
                "{\"description\":\"test\"}");

        ToolCallResult result = handler.execute(call, globalContext).join();

        assertThat(result.toolCallId()).isEqualTo("call_99");
    }

    @Test
    void executePassesProjectIdFromContext() {
        when(operationPolicy.checkAutoExtraction(anyString(), anyString()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(true, null));
        when(memoryService.forgetByDescription(
                eq("tenant"), eq("user"), eq(PROJECT), eq("my email"),
                anyString(), anyString(), isNull(), any()))
                .thenReturn(new MemoryOperationResult.Forgotten(1));

        var call = new AccumulatedToolCall(
                0, "c7", "forget",
                "{\"description\":\"my email\"}");

        ToolCallResult result = handler.execute(call, projectContext).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        verify(memoryService).forgetByDescription(
                eq("tenant"), eq("user"), eq(PROJECT), eq("my email"),
                anyString(), eq("conv"), isNull(), any());
    }

    @Test
    void executeWithGlobalContextPassesNullProjectId() {
        when(operationPolicy.checkAutoExtraction(anyString(), anyString()))
                .thenReturn(new MemoryOperationPolicy.PolicyDecision(true, null));
        when(memoryService.forgetByDescription(
                eq("tenant"), eq("user"), isNull(), eq("test"),
                anyString(), anyString(), isNull(), any()))
                .thenReturn(new MemoryOperationResult.NoMatches());

        var call = new AccumulatedToolCall(
                0, "c8", "forget",
                "{\"description\":\"test\"}");

        handler.execute(call, globalContext).join();

        verify(memoryService).forgetByDescription(
                eq("tenant"), eq("user"), isNull(), eq("test"),
                anyString(), eq("conv"), isNull(), any());
    }
}
