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
import ai.evacortex.nyravio.memory.StoreFactCommand;
import ai.evacortex.nyravio.memory.UserFact;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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
        when(operationPolicy.checkAutoExtraction("tenant", "conv"))
                .thenReturn(MemoryOperationPolicy.PolicyResult.OK);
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
        when(memoryService.storeFact(any(StoreFactCommand.class)))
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

        var captor = ArgumentCaptor.forClass(StoreFactCommand.class);
        verify(memoryService).storeFact(captor.capture());
        assertThat(captor.getValue()).isInstanceOf(StoreFactCommand.ToolRemember.class);
        var cmd = (StoreFactCommand.ToolRemember) captor.getValue();
        assertThat(cmd.extractionMethod()).isEqualTo(ExtractionMethod.TOOL_EXTRACTION);
        assertThat(cmd.originAuthor()).isEqualTo(OriginAuthor.ASSISTANT);
    }

    @Test
    void executeWithoutCategoryPassesNull() {
        UserFact stored = new UserFact(
                "tenant", "user", "Likes dogs", "uncategorized",
                "conv", "proj", null);
        when(memoryService.storeFact(any(StoreFactCommand.class)))
                .thenReturn(new MemoryOperationResult.Stored(stored));

        var call = new AccumulatedToolCall(
                0, "c2", "remember",
                "{\"fact\":\"Likes dogs\"}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        var captor = ArgumentCaptor.forClass(StoreFactCommand.class);
        verify(memoryService).storeFact(captor.capture());
        assertThat(captor.getValue().category()).isNull();
    }

    @Test
    void executeReturnsFailureWhenFactMissing() {
        var call = new AccumulatedToolCall(
                0, "c3", "remember", "{}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("fact");
        verify(memoryService, never()).storeFact(any());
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
        when(memoryService.storeFact(any(StoreFactCommand.class)))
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
        verify(memoryService, never()).storeFact(any());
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
        when(memoryService.storeFact(any(StoreFactCommand.class)))
                .thenReturn(new MemoryOperationResult.Stored(stored));

        var call = new AccumulatedToolCall(
                0, "call_42", "remember",
                "{\"fact\":\"test\"}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result.toolCallId()).isEqualTo("call_42");
    }

    @Test
    void executeReturnsFailureWhenPolicyDenies() {
        when(operationPolicy.checkAutoExtraction("tenant", "conv"))
                .thenReturn(new MemoryOperationPolicy.PolicyResult(
                        false, "Memory storage is currently disabled"));

        var call = new AccumulatedToolCall(
                0, "c10", "remember",
                "{\"fact\":\"Prefers Rust\"}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("disabled");
        verify(memoryService, never()).storeFact(any());
    }

    @Test
    void executeReturnsFailureWhenConversationExtractionDisabled() {
        when(operationPolicy.checkAutoExtraction("tenant", "conv"))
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
        when(memoryService.storeFact(any(StoreFactCommand.class)))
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
        when(memoryService.storeFact(any(StoreFactCommand.class)))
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
        when(memoryService.storeFact(any(StoreFactCommand.class)))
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
    void executeWithDirectHint_setsUserOrigin() {
        var contextWithMsg = context.withPreparedUserMessageId("msg-42");
        when(groundingService.verifySource("msg-42", "tenant", "user", "conv",
                "I like Java"))
                .thenReturn(GroundingResult.validWithRelevance("msg-42", "user", 0.8f, 0));

        UserFact stored = new UserFact(
                "tenant", "user", "I like Java", "preference",
                "conv", "proj", null);
        when(memoryService.storeFact(any(StoreFactCommand.class)))
                .thenReturn(new MemoryOperationResult.Stored(stored));

        var call = new AccumulatedToolCall(
                0, "c20", "remember",
                "{\"fact\":\"I like Java\",\"category\":\"preference\","
                        + "\"origin_hint\":\"direct\"}");

        ToolCallResult result = handler.execute(call, contextWithMsg).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        var captor = ArgumentCaptor.forClass(StoreFactCommand.class);
        verify(memoryService).storeFact(captor.capture());
        var cmd = (StoreFactCommand.ToolRemember) captor.getValue();
        assertThat(cmd.originAuthor()).isEqualTo(OriginAuthor.USER);
        assertThat(cmd.originHint()).isEqualTo("direct");
        assertThat(cmd.sourceMessageId()).isEqualTo("msg-42");
        assertThat(cmd.sourceReference()).isEqualTo("msg:msg-42");
        assertThat(cmd.sourceConversationId()).isEqualTo("conv");
    }

    @Test
    void executeWithAbsentHint_defaultsToAssistantOrigin() {
        var contextWithMsg = context.withPreparedUserMessageId("msg-42");
        when(groundingService.verifySource("msg-42", "tenant", "user", "conv",
                "User is a database expert"))
                .thenReturn(GroundingResult.validWithRelevance("msg-42", "user", 0.1f, 0));

        UserFact stored = new UserFact(
                "tenant", "user", "User is a database expert", "preference",
                "conv", "proj", null);
        when(memoryService.storeFact(any(StoreFactCommand.class)))
                .thenReturn(new MemoryOperationResult.Stored(stored));

        var call = new AccumulatedToolCall(
                0, "c20b", "remember",
                "{\"fact\":\"User is a database expert\",\"category\":\"preference\"}");

        ToolCallResult result = handler.execute(call, contextWithMsg).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        var captor = ArgumentCaptor.forClass(StoreFactCommand.class);
        verify(memoryService).storeFact(captor.capture());
        var cmd = (StoreFactCommand.ToolRemember) captor.getValue();
        assertThat(cmd.originAuthor()).isEqualTo(OriginAuthor.ASSISTANT);
        assertThat(cmd.originHint()).isNull();
        assertThat(cmd.sourceMessageId()).isEqualTo("msg-42");
    }

    @Test
    void executeWithInferredHint_setsAssistantOrigin() {
        var contextWithMsg = context.withPreparedUserMessageId("msg-42");
        when(groundingService.verifySource("msg-42", "tenant", "user", "conv",
                "I like Python"))
                .thenReturn(GroundingResult.valid("msg-42", "user", 0));

        UserFact stored = new UserFact(
                "tenant", "user", "I like Python", "preference",
                "conv", "proj", null);
        when(memoryService.storeFact(any(StoreFactCommand.class)))
                .thenReturn(new MemoryOperationResult.Stored(stored));

        var call = new AccumulatedToolCall(
                0, "c20c", "remember",
                "{\"fact\":\"I like Python\",\"category\":\"preference\","
                        + "\"origin_hint\":\"inferred\"}");

        ToolCallResult result = handler.execute(call, contextWithMsg).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        var captor = ArgumentCaptor.forClass(StoreFactCommand.class);
        verify(memoryService).storeFact(captor.capture());
        var cmd = (StoreFactCommand.ToolRemember) captor.getValue();
        assertThat(cmd.originAuthor()).isEqualTo(OriginAuthor.ASSISTANT);
        assertThat(cmd.originHint()).isEqualTo("inferred");
        assertThat(cmd.sourceMessageId()).isEqualTo("msg-42");
    }

    @Test
    void executeWithAssistantSource_forcesAssistantOriginRegardlessOfHint() {
        var contextWithMsg = context.withPreparedUserMessageId("msg-42");
        when(groundingService.verifySource("msg-42", "tenant", "user", "conv",
                "User prefers dark mode"))
                .thenReturn(GroundingResult.valid("msg-42", "assistant", 0));

        UserFact stored = new UserFact(
                "tenant", "user", "User prefers dark mode", "preference",
                "conv", "proj", null);
        when(memoryService.storeFact(any(StoreFactCommand.class)))
                .thenReturn(new MemoryOperationResult.Stored(stored));

        var call = new AccumulatedToolCall(
                0, "c20d", "remember",
                "{\"fact\":\"User prefers dark mode\",\"category\":\"preference\","
                        + "\"origin_hint\":\"direct\"}");

        ToolCallResult result = handler.execute(call, contextWithMsg).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        var captor = ArgumentCaptor.forClass(StoreFactCommand.class);
        verify(memoryService).storeFact(captor.capture());
        var cmd = (StoreFactCommand.ToolRemember) captor.getValue();
        assertThat(cmd.originAuthor()).isEqualTo(OriginAuthor.ASSISTANT);
        assertThat(cmd.originHint()).isEqualTo("direct");
    }

    @Test
    void executeWithoutPreparedMessageId_keepsAssistantOrigin() {
        when(groundingService.verifySource(isNull(), any(), any(), any(), any()))
                .thenReturn(GroundingResult.SKIPPED);

        UserFact stored = new UserFact(
                "tenant", "user", "I like Python", "preference",
                "conv", "proj", null);
        when(memoryService.storeFact(any(StoreFactCommand.class)))
                .thenReturn(new MemoryOperationResult.Stored(stored));

        var call = new AccumulatedToolCall(
                0, "c21", "remember",
                "{\"fact\":\"I like Python\",\"category\":\"preference\"}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        var captor = ArgumentCaptor.forClass(StoreFactCommand.class);
        verify(memoryService).storeFact(captor.capture());
        var cmd = (StoreFactCommand.ToolRemember) captor.getValue();
        assertThat(cmd.originAuthor()).isEqualTo(OriginAuthor.ASSISTANT);
        assertThat(cmd.sourceMessageId()).isNull();
        assertThat(cmd.sourceReference()).isNull();
        assertThat(cmd.sourceConversationId()).isNull();
    }

    @Test
    void negationInversion_structuralGroundingIgnoresTokenOverlap() {
        var contextWithMsg = context.withPreparedUserMessageId("msg-42");
        when(groundingService.verifySource("msg-42", "tenant", "user", "conv",
                "User likes Java"))
                .thenReturn(GroundingResult.validWithRelevance("msg-42", "user", 0.5f, 0));

        UserFact stored = new UserFact(
                "tenant", "user", "User likes Java", "preference",
                "conv", "proj", null);
        when(memoryService.storeFact(any(StoreFactCommand.class)))
                .thenReturn(new MemoryOperationResult.Stored(stored));

        var call = new AccumulatedToolCall(
                0, "c20e", "remember",
                "{\"fact\":\"User likes Java\",\"category\":\"preference\","
                        + "\"origin_hint\":\"direct\"}");

        ToolCallResult result = handler.execute(call, contextWithMsg).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        var captor = ArgumentCaptor.forClass(StoreFactCommand.class);
        verify(memoryService).storeFact(captor.capture());
        var cmd = (StoreFactCommand.ToolRemember) captor.getValue();
        assertThat(cmd.originAuthor()).isEqualTo(OriginAuthor.USER);
        assertThat(cmd.extractionMethod()).isEqualTo(ExtractionMethod.TOOL_EXTRACTION);
        assertThat(cmd.sourceMessageId()).isEqualTo("msg-42");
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
        verify(memoryService, never()).storeFact(any());
    }

    @Test
    void executeWithResurrectionBlocked_returnsBlockedStatus() {
        when(memoryService.storeFact(any(StoreFactCommand.class)))
                .thenReturn(new MemoryOperationResult.ResurrectionBlocked("fact-old"));

        var call = new AccumulatedToolCall(
                0, "c23", "remember",
                "{\"fact\":\"forgotten fact\"}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        String content = ((ToolCallResult.Success) result).content();
        assertThat(content).contains("\"status\":\"resurrection_blocked\"");
    }

    // ── Mandatory grounding scenarios (§3.3a structural grounding) ──────

    private void assertGroundingScenario(String fact, String sourceMessageId,
                                          OriginAuthor expectedOrigin) {
        assertGroundingScenario(fact, sourceMessageId, expectedOrigin, "direct");
    }

    private void assertGroundingScenario(String fact, String sourceMessageId,
                                          OriginAuthor expectedOrigin,
                                          String originHint) {
        ToolDispatchContext ctx = sourceMessageId != null
                ? context.withPreparedUserMessageId(sourceMessageId) : context;
        if (sourceMessageId != null) {
            when(groundingService.verifySource(
                    sourceMessageId, "tenant", "user", "conv", fact))
                    .thenReturn(GroundingResult.validWithRelevance(sourceMessageId, "user", 0.5f, 0));
        } else {
            when(groundingService.verifySource(isNull(), any(), any(), any(), any()))
                    .thenReturn(GroundingResult.SKIPPED);
        }

        UserFact stored = new UserFact("tenant", "user", fact, "general",
                "conv", "proj", null);
        when(memoryService.storeFact(any(StoreFactCommand.class)))
                .thenReturn(new MemoryOperationResult.Stored(stored));

        String argsJson = originHint != null
                ? "{\"fact\":\"" + fact.replace("\"", "\\\"")
                        + "\",\"origin_hint\":\"" + originHint + "\"}"
                : "{\"fact\":\"" + fact.replace("\"", "\\\"") + "\"}";
        var call = new AccumulatedToolCall(0, "g-test", "remember", argsJson);
        handler.execute(call, ctx).join();

        var captor = ArgumentCaptor.forClass(StoreFactCommand.class);
        verify(memoryService).storeFact(captor.capture());
        var cmd = (StoreFactCommand.ToolRemember) captor.getValue();
        assertThat(cmd.originAuthor()).isEqualTo(expectedOrigin);

        org.mockito.Mockito.reset(memoryService);
        org.mockito.Mockito.reset(groundingService);
        when(groundingService.verifySource(any(), any(), any(), any(), any()))
                .thenReturn(GroundingResult.SKIPPED);
    }

    @Test
    void grounding_directAssertion_userOrigin() {
        assertGroundingScenario(
                "I prefer dark mode", "msg-g1", OriginAuthor.USER);
    }

    @Test
    void grounding_correctParaphrase_userOrigin() {
        assertGroundingScenario(
                "User prefers dark mode", "msg-g2", OriginAuthor.USER);
    }

    @Test
    void grounding_negationInversion_userOriginByStructure() {
        assertGroundingScenario(
                "User does not like bright themes", "msg-g3", OriginAuthor.USER);
    }

    @Test
    void grounding_hypothetical_userOriginByStructure() {
        assertGroundingScenario(
                "If the user were on macOS they would use iTerm", "msg-g4",
                OriginAuthor.USER);
    }

    @Test
    void grounding_conditional_userOriginByStructure() {
        assertGroundingScenario(
                "When tired user prefers simple UIs", "msg-g5",
                OriginAuthor.USER);
    }

    @Test
    void grounding_intentVsFact_userOriginByStructure() {
        assertGroundingScenario(
                "User wants to learn Rust", "msg-g6", OriginAuthor.USER);
    }

    @Test
    void grounding_pastVsCurrent_userOriginByStructure() {
        assertGroundingScenario(
                "User used to like Python but now prefers Go", "msg-g7",
                OriginAuthor.USER);
    }

    @Test
    void grounding_relativeVsUser_userOriginByStructure() {
        assertGroundingScenario(
                "User's colleague prefers Java", "msg-g8", OriginAuthor.USER);
    }

    @Test
    void grounding_quotedThirdParty_userOriginByStructure() {
        assertGroundingScenario(
                "User's boss recommended learning Kubernetes", "msg-g9",
                OriginAuthor.USER);
    }

    @Test
    void grounding_questionVsStatement_userOriginByStructure() {
        assertGroundingScenario(
                "User asked about Java performance", "msg-g10",
                OriginAuthor.USER);
    }

    @Test
    void grounding_absentFromSource_assistantOrigin() {
        assertGroundingScenario(
                "User is experienced with microservices", null,
                OriginAuthor.ASSISTANT);
    }

    @Test
    void grounding_assistantGenerated_assistantOrigin() {
        assertGroundingScenario(
                "Based on code review user follows clean architecture",
                null, OriginAuthor.ASSISTANT);
    }

    @Test
    void grounding_toolResultDerived_assistantOrigin() {
        assertGroundingScenario(
                "Project uses PostgreSQL 16 based on docker-compose",
                null, OriginAuthor.ASSISTANT);
    }

    @Test
    void grounding_multilingual_userOriginByStructure() {
        assertGroundingScenario(
                "Пользователь предпочитает тёмную тему", "msg-g14",
                OriginAuthor.USER);
    }

    // ── Malformed relation rejection ──────────────────────────────────

    @Test
    void executeRejectsInvalidRelationType() {
        var call = new AccumulatedToolCall(
                0, "c40", "remember",
                "{\"fact\":\"Updated preference\","
                        + "\"relation\":{\"type\":\"SUPERSEDE\","
                        + "\"target\":\"old preference\"}}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("Invalid relation type")
                .contains("SUPERSEDE")
                .contains("independent, equivalent, supersedes");
        verify(memoryService, never()).storeFact(any());
    }

    @Test
    void executeAcceptsValidRelationTypes() {
        when(memoryService.storeFact(any(StoreFactCommand.class)))
                .thenReturn(new MemoryOperationResult.Stored(
                        new UserFact("tenant", "user", "fact", "general",
                                "conv", "proj", null)));

        for (String type : List.of("independent", "equivalent", "supersedes")) {
            var call = new AccumulatedToolCall(
                    0, "c41-" + type, "remember",
                    "{\"fact\":\"fact\","
                            + "\"relation\":{\"type\":\"" + type + "\"}}");

            ToolCallResult result = handler.execute(call, context).join();

            assertThat(result).isNotInstanceOf(ToolCallResult.Failure.class);
        }
    }

    @Test
    void executeAcceptsNoRelation() {
        when(memoryService.storeFact(any(StoreFactCommand.class)))
                .thenReturn(new MemoryOperationResult.Stored(
                        new UserFact("tenant", "user", "fact", "general",
                                "conv", "proj", null)));

        var call = new AccumulatedToolCall(
                0, "c42", "remember",
                "{\"fact\":\"fact without relation\"}");

        ToolCallResult result = handler.execute(call, context).join();

        assertThat(result).isNotInstanceOf(ToolCallResult.Failure.class);
    }

    @Test
    void parseRelation_validType_returnsParsed() {
        tools.jackson.databind.ObjectMapper om = new tools.jackson.databind.ObjectMapper();
        tools.jackson.databind.JsonNode node = om.readTree(
                "{\"type\":\"supersedes\",\"target\":\"old fact\"}");
        RememberToolHandler.RelationParseResult result =
                RememberToolHandler.parseRelation(node);
        assertThat(result).isInstanceOf(RememberToolHandler.RelationParseResult.Parsed.class);
    }

    @Test
    void parseRelation_invalidType_returnsInvalid() {
        tools.jackson.databind.ObjectMapper om = new tools.jackson.databind.ObjectMapper();
        tools.jackson.databind.JsonNode node = om.readTree(
                "{\"type\":\"REPLACES\"}");
        RememberToolHandler.RelationParseResult result =
                RememberToolHandler.parseRelation(node);
        assertThat(result).isInstanceOf(RememberToolHandler.RelationParseResult.Invalid.class);
    }

    @Test
    void parseRelation_missingTypeNode_returnsNone() {
        tools.jackson.databind.ObjectMapper om = new tools.jackson.databind.ObjectMapper();
        tools.jackson.databind.JsonNode node = om.readTree("{}");
        RememberToolHandler.RelationParseResult result =
                RememberToolHandler.parseRelation(node);
        assertThat(result).isInstanceOf(RememberToolHandler.RelationParseResult.None.class);
    }

    @Test
    void parseRelation_null_returnsNone() {
        RememberToolHandler.RelationParseResult result =
                RememberToolHandler.parseRelation(null);
        assertThat(result).isInstanceOf(RememberToolHandler.RelationParseResult.None.class);
    }
}
