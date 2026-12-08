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
import ai.evacortex.nyravio.memory.MemoryOperationPolicy;
import ai.evacortex.nyravio.memory.MemoryOperationResult;
import ai.evacortex.nyravio.memory.PersonalMemoryService;
import ai.evacortex.nyravio.memory.UserFact;
import java.util.List;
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
        when(operationPolicy.checkAutoExtraction(eq("tenant"), any()))
                .thenReturn(MemoryOperationPolicy.PolicyResult.OK);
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
                .contains("required")
                .doesNotContain("\"id\"");
    }

    @Test
    void executionTypeIsSideEffect() {
        assertThat(handler.executionType())
                .isEqualTo(ToolExecutionType.SIDE_EFFECT);
    }

    @Test
    void executeForgetsSuccessfully() {
        UserFact fact = new UserFact(
                "tenant", "user", "my email is test@test.com", "identity",
                "conv", null, null);
        when(memoryService.forgetByDescriptionV2(
                eq("tenant"), eq("user"), isNull(), eq("my email"), any(), any(), any(), any(), any()))
                .thenReturn(new MemoryOperationResult.Forgotten(List.of(fact), 1));

        var call = new AccumulatedToolCall(
                0, "c1", "forget",
                "{\"description\":\"my email\"}");

        ToolCallResult result = handler.execute(call, globalContext).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        String content = ((ToolCallResult.Success) result).content();
        assertThat(content).contains("\"status\":\"forgotten\"");
        assertThat(content).contains("\"forgotten\":1");
        verify(memoryService).forgetByDescriptionV2(eq("tenant"), eq("user"), isNull(), eq("my email"), any(), any(), any(), any(), any());
    }

    @Test
    void executeReturnsNoMatchesOnZeroMatches() {
        when(memoryService.forgetByDescriptionV2(
                eq("tenant"), eq("user"), isNull(), eq("nonexistent"), any(), any(), any(), any(), any()))
                .thenReturn(new MemoryOperationResult.NoMatches());

        var call = new AccumulatedToolCall(
                0, "c2", "forget",
                "{\"description\":\"nonexistent\"}");

        ToolCallResult result = handler.execute(call, globalContext).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        String content = ((ToolCallResult.Success) result).content();
        assertThat(content).contains("\"status\":\"no_matches\"");
        assertThat(content).contains("\"forgotten\":0");
        verify(memoryService).forgetByDescriptionV2(eq("tenant"), eq("user"), isNull(), eq("nonexistent"), any(), any(), any(), any(), any());
    }

    @Test
    void executeReturnsFailureWhenDescriptionMissing() {
        var call = new AccumulatedToolCall(
                0, "c3", "forget", "{}");

        ToolCallResult result = handler.execute(call, globalContext).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("description");
        verify(memoryService, never()).forgetByDescriptionV2(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void executeReturnsFailureWhenDescriptionBlank() {
        var call = new AccumulatedToolCall(
                0, "c4", "forget",
                "{\"description\":\"  \"}");

        ToolCallResult result = handler.execute(call, globalContext).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
    }

    @Test
    void executeReturnsFailureWhenDescriptionIsJsonNull() {
        var call = new AccumulatedToolCall(
                0, "c6", "forget",
                "{\"description\":null}");

        ToolCallResult result = handler.execute(call, globalContext).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("description");
        verify(memoryService, never()).forgetByDescriptionV2(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void executeReturnsFailureOnMalformedJson() {
        var call = new AccumulatedToolCall(
                0, "c5", "forget", "not-json");

        ToolCallResult result = handler.execute(call, globalContext).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
    }

    @Test
    void executePreservesCallId() {
        when(memoryService.forgetByDescriptionV2(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new MemoryOperationResult.NoMatches());

        var call = new AccumulatedToolCall(
                0, "call_99", "forget",
                "{\"description\":\"test\"}");

        ToolCallResult result = handler.execute(call, globalContext).join();

        assertThat(result.toolCallId()).isEqualTo("call_99");
    }

    @Test
    void executePassesProjectIdFromContext() {
        UserFact fact = new UserFact(
                "tenant", "user", "my email is test@test.com", "identity",
                "conv", PROJECT, null);
        when(memoryService.forgetByDescriptionV2(
                eq("tenant"), eq("user"), eq(PROJECT), eq("my email"), any(), any(), any(), any(), any()))
                .thenReturn(new MemoryOperationResult.Forgotten(List.of(fact), 1));

        var call = new AccumulatedToolCall(
                0, "c7", "forget",
                "{\"description\":\"my email\"}");

        ToolCallResult result = handler.execute(call, projectContext).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        verify(memoryService).forgetByDescriptionV2(eq("tenant"), eq("user"), eq(PROJECT), eq("my email"), any(), any(), any(), any(), any());
    }

    @Test
    void executeWithGlobalContextPassesNullProjectId() {
        UserFact fact = new UserFact(
                "tenant", "user", "test fact", "uncategorized",
                "conv", null, null);
        when(memoryService.forgetByDescriptionV2(
                eq("tenant"), eq("user"), isNull(), eq("test"), any(), any(), any(), any(), any()))
                .thenReturn(new MemoryOperationResult.Forgotten(List.of(fact), 1));

        var call = new AccumulatedToolCall(
                0, "c8", "forget",
                "{\"description\":\"test\"}");

        handler.execute(call, globalContext).join();

        verify(memoryService).forgetByDescriptionV2(eq("tenant"), eq("user"), isNull(), eq("test"), any(), any(), any(), any(), any());
    }

    @Test
    void executeReturnsFailureWhenPolicyDenies() {
        when(operationPolicy.checkAutoExtraction("tenant", "conv"))
                .thenReturn(new MemoryOperationPolicy.PolicyResult(
                        false, "Memory management is currently disabled"));

        var call = new AccumulatedToolCall(
                0, "c10", "forget",
                "{\"description\":\"my email\"}");

        ToolCallResult result = handler.execute(call, globalContext).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("disabled");
        verify(memoryService, never()).forgetByDescriptionV2(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void executeReturnsNeedsClarificationForMultipleMatches() {
        UserFact fact1 = new UserFact(
                "tenant", "user", "work email is work@test.com", "identity",
                "conv", null, null);
        UserFact fact2 = new UserFact(
                "tenant", "user", "personal email is me@test.com", "identity",
                "conv", null, null);
        when(memoryService.forgetByDescriptionV2(
                eq("tenant"), eq("user"), isNull(), eq("email"), any(), any(), any(), any(), any()))
                .thenReturn(new MemoryOperationResult.NeedsClarification(
                        List.of(fact1, fact2)));

        var call = new AccumulatedToolCall(
                0, "c12", "forget",
                "{\"description\":\"email\"}");

        ToolCallResult result = handler.execute(call, globalContext).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        String content = ((ToolCallResult.Success) result).content();
        assertThat(content).contains("\"status\":\"needs_clarification\"");
        assertThat(content).contains("\"match_count\":2");
    }

    @Test
    void executeWithUnknownParamOnlyReturnsFailure() {
        var call = new AccumulatedToolCall(
                0, "c13", "forget",
                "{\"fact_id\":\"fact-123\"}");

        ToolCallResult result = handler.execute(call, globalContext).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("description");
        verify(memoryService, never()).forgetByDescriptionV2(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void executeForgetByIdRequiresDirectUserAuthorization() {
        var call = new AccumulatedToolCall(
                0, "c14", "forget",
                "{\"id\":\"fact-42\"}");
        ToolCallResult result = handler.execute(call, globalContext).join();
        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("direct user authorization");
        verify(memoryService, never()).forgetByIdV2(any(), any(), any(), any(), any());
        verify(memoryService, never()).forgetByDescriptionV2(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void executeForgetRejectsIdEvenWithDescription() {
        var call = new AccumulatedToolCall(
                0, "c16", "forget",
                "{\"id\":\"fact-42\",\"description\":\"some fact\"}");
        ToolCallResult result = handler.execute(call, globalContext).join();
        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        verify(memoryService, never()).forgetByIdV2(any(), any(), any(), any(), any());
        verify(memoryService, never()).forgetByDescriptionV2(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void needsClarificationDoesNotExposeFactIds() {
        UserFact fact1 = new UserFact(
                "tenant", "user", "work email is work@test.com", "identity",
                "conv", null, null);
        UserFact fact2 = new UserFact(
                "tenant", "user", "personal email is me@test.com", "identity",
                "conv", null, null);
        when(memoryService.forgetByDescriptionV2(
                eq("tenant"), eq("user"), isNull(), eq("email"), any(), any(), any(), any(), any()))
                .thenReturn(new MemoryOperationResult.NeedsClarification(
                        List.of(fact1, fact2)));

        var call = new AccumulatedToolCall(
                0, "c17", "forget",
                "{\"description\":\"email\"}");

        ToolCallResult result = handler.execute(call, globalContext).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        String content = ((ToolCallResult.Success) result).content();
        assertThat(content).doesNotContain("\"id\":");
        assertThat(content).contains("\"status\":\"needs_clarification\"");
    }

    @Test
    void needsClarificationResponseIncludesRequiresUserAction() {
        UserFact fact1 = new UserFact(
                "tenant", "user", "work email is work@test.com", "identity",
                "conv", null, null);
        UserFact fact2 = new UserFact(
                "tenant", "user", "personal email is me@test.com", "identity",
                "conv", null, null);
        when(memoryService.forgetByDescriptionV2(
                eq("tenant"), eq("user"), isNull(), eq("email"), any(), any(), any(), any(), any()))
                .thenReturn(new MemoryOperationResult.NeedsClarification(
                        List.of(fact1, fact2)));

        var call = new AccumulatedToolCall(
                0, "c20", "forget",
                "{\"description\":\"email\"}");

        ToolCallResult result = handler.execute(call, globalContext).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        String content = ((ToolCallResult.Success) result).content();
        assertThat(content).contains("\"requires_user_action\":true");
    }

    @Test
    void reCallAfterNeedsClarificationIsRejected() {
        UserFact fact1 = new UserFact(
                "tenant", "user", "work email is work@test.com", "identity",
                "conv", null, null);
        UserFact fact2 = new UserFact(
                "tenant", "user", "personal email is me@test.com", "identity",
                "conv", null, null);
        when(memoryService.forgetByDescriptionV2(
                eq("tenant"), eq("user"), isNull(), eq("email"), any(), any(), any(), any(), any()))
                .thenReturn(new MemoryOperationResult.NeedsClarification(
                        List.of(fact1, fact2)));

        var call1 = new AccumulatedToolCall(
                0, "c21", "forget",
                "{\"description\":\"email\"}");
        handler.execute(call1, globalContext).join();

        var call2 = new AccumulatedToolCall(
                0, "c22", "forget",
                "{\"description\":\"work email\"}");
        ToolCallResult result = handler.execute(call2, globalContext).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("User confirmation is required");
    }

    @Test
    void differentExecutionIdIsNotBlockedByOtherClarification() {
        UserFact fact1 = new UserFact(
                "tenant", "user", "work email is work@test.com", "identity",
                "conv", null, null);
        when(memoryService.forgetByDescriptionV2(
                eq("tenant"), eq("user"), isNull(), eq("email"), any(), any(), any(), any(), any()))
                .thenReturn(new MemoryOperationResult.NeedsClarification(
                        List.of(fact1)));
        when(memoryService.forgetByDescriptionV2(
                eq("tenant"), eq("user"), isNull(), eq("phone"), any(), any(), any(), any(), any()))
                .thenReturn(new MemoryOperationResult.NoMatches());

        var call1 = new AccumulatedToolCall(
                0, "c30", "forget",
                "{\"description\":\"email\"}");
        handler.execute(call1, globalContext).join();

        ToolDispatchContext otherExecution =
                new ToolDispatchContext(
                        "tenant", "user", null, "corr2", "conv2");
        var call2 = new AccumulatedToolCall(
                0, "c31", "forget",
                "{\"description\":\"phone\"}");
        ToolCallResult result = handler.execute(call2, otherExecution).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
    }

    @Test
    void executeReturnsFailureWhenConversationExtractionDisabled() {
        when(operationPolicy.checkAutoExtraction("tenant", "conv"))
                .thenReturn(new MemoryOperationPolicy.PolicyResult(
                        false, "Memory extraction is disabled for this conversation"));

        var call = new AccumulatedToolCall(
                0, "c11", "forget",
                "{\"description\":\"my email\"}");

        ToolCallResult result = handler.execute(call, globalContext).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("disabled");
    }
}
