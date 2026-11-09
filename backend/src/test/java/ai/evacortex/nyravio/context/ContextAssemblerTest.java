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
package ai.evacortex.nyravio.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.RequestMetadata;
import ai.evacortex.nyravio.llm.ToolDefinition;
import ai.evacortex.nyravio.model.ModelRepository;
import ai.evacortex.nyravio.model.RegisteredModel;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ContextAssemblerTest {

    // ── Helpers ──────────────────────────────────────

    private static MessageEntry system(String content) {
        return new MessageEntry(LlmRole.SYSTEM, content, null, null);
    }

    private static MessageEntry developer(String content) {
        return new MessageEntry(
                LlmRole.DEVELOPER, content, null, null);
    }

    private static MessageEntry user(String content) {
        return new MessageEntry(LlmRole.USER, content, null, null);
    }

    private static MessageEntry assistant(String content) {
        return new MessageEntry(
                LlmRole.ASSISTANT, content, null, null);
    }

    private static MessageEntry assistantWithTools(String toolCalls) {
        return new MessageEntry(
                LlmRole.ASSISTANT, null, null, toolCalls);
    }

    private static MessageEntry tool(String content, String callId) {
        return new MessageEntry(
                LlmRole.TOOL, content, callId, null);
    }

    private static ContextEngineProperties props(int totalBudget) {
        return new ContextEngineProperties(
                true, totalBudget, 4096, 20, 5,
                0.70, 0.85, 0.95,
                0.3, 0.3, 0.2, 2000, true, 2000,
                200, 3600);
    }

    private static ContextEngineProperties props(
            int totalBudget, int turnLimit, int chainLimit) {
        return new ContextEngineProperties(
                true, totalBudget, 4096, turnLimit, chainLimit,
                0.70, 0.85, 0.95,
                0.3, 0.3, 0.2, 2000, true, 2000,
                200, 3600);
    }

    private static ContextAssembler assembler(
            ContextEngineProperties p) {
        return new ContextAssembler(
                p,
                new BudgetPlanner(p),
                new TelemetryRingBuffer(200, 3_600_000L),
                List.of(),
                null);
    }

    private static ContextAssembler assembler(
            ContextEngineProperties p,
            TelemetryRingBuffer buffer) {
        return new ContextAssembler(
                p,
                new BudgetPlanner(p),
                buffer,
                List.of(),
                null);
    }

    private static ProviderRoute route() {
        return new ProviderRoute(
                null, "test-tenant", "test-correlation");
    }

    private static ChatCompletionRequest request(
            List<MessageEntry> messages) {
        return new ChatCompletionRequest(
                "test-model", messages, false, null, null,
                List.of(), null, null, null,
                new RequestMetadata("user-1", "proj-1", "corr-1"),
                Map.of());
    }

    private static ChatCompletionRequest requestWithTools(
            List<MessageEntry> messages,
            List<ToolDefinition> tools) {
        return new ChatCompletionRequest(
                "test-model", messages, false, null, null,
                tools, null, null, null,
                new RequestMetadata("user-1", "proj-1", "corr-1"),
                Map.of());
    }

    @Test
    void finalValidationRejectsUnfittableCurrentRequest() {
        var assembler = assembler(props(4150));
        var request = request(List.of(system("Important instructions"),
                user("X".repeat(5000))));

        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> assembler.ensureWithinBudget(request, route()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("context budget");
    }

    @Test
    void finalValidationTrimsOldTurnsWithoutChangingTheLatestQuestion() {
        var assembler = assembler(props(4600));
        var request = request(List.of(system("System"),
                user("old question"), assistant("A".repeat(3200)),
                user("latest question")));
        var validated = assembler.ensureWithinBudget(request, route());

        assertThat(validated.messages()).extracting(MessageEntry::content)
                .contains("System", "latest question")
                .doesNotContain("old question");
        assertThat(validated.messages().getLast().role()).isEqualTo(LlmRole.USER);
    }

    // ── Classification tests ────────────────────────

    @Test
    void classifiesSystemMessagesAsBaseInstructions() {
        var asm = assembler(props(128_000));
        var msgs = List.of(
                system("You are helpful."),
                user("Hello"));

        Map<ContentClass, List<MessageEntry>> classified =
                asm.classifyMessages(msgs);

        assertThat(classified.get(ContentClass.BASE_INSTRUCTIONS))
                .containsExactly(system("You are helpful."));
        assertThat(classified.get(ContentClass.CURRENT_INTERACTION))
                .containsExactly(user("Hello"));
    }

    @Test
    void classifiesMixedSystemDeveloperAsBaseInstructions() {
        var asm = assembler(props(128_000));
        var msgs = List.of(
                system("System prompt"),
                developer("Dev instructions"),
                user("Question"));

        Map<ContentClass, List<MessageEntry>> classified =
                asm.classifyMessages(msgs);

        assertThat(classified.get(ContentClass.BASE_INSTRUCTIONS))
                .hasSize(2)
                .extracting(MessageEntry::role)
                .containsExactly(LlmRole.SYSTEM, LlmRole.DEVELOPER);
    }

    @Test
    void classifiesLastUserMessageAsCurrentInteraction() {
        var asm = assembler(props(128_000));
        var msgs = List.of(
                system("Sys"),
                user("First"), assistant("Reply"),
                user("Current"));

        Map<ContentClass, List<MessageEntry>> classified =
                asm.classifyMessages(msgs);

        assertThat(classified.get(ContentClass.CURRENT_INTERACTION))
                .containsExactly(user("Current"));
    }

    @Test
    void classifiesLastUserAndFollowingAsCurrentInteraction() {
        var asm = assembler(props(128_000));
        var msgs = List.of(
                system("Sys"),
                user("First"), assistant("Reply"),
                user("Current"), assistant("Partial"));

        Map<ContentClass, List<MessageEntry>> classified =
                asm.classifyMessages(msgs);

        assertThat(classified.get(ContentClass.CURRENT_INTERACTION))
                .hasSize(2)
                .extracting(MessageEntry::content)
                .containsExactly("Current", "Partial");
    }

    @Test
    void classifiesMiddleMessagesAsRecentHistory() {
        var asm = assembler(props(128_000));
        var msgs = List.of(
                system("Sys"),
                user("Q1"), assistant("A1"),
                user("Q2"), assistant("A2"),
                user("Current"));

        Map<ContentClass, List<MessageEntry>> classified =
                asm.classifyMessages(msgs);

        assertThat(classified.get(ContentClass.RECENT_RAW_HISTORY))
                .hasSize(4)
                .extracting(MessageEntry::content)
                .containsExactly("Q1", "A1", "Q2", "A2");
    }

    @Test
    void classifiesToolCallChainsAsReferencedTurns() {
        var asm = assembler(props(128_000));
        var msgs = List.of(
                system("Sys"),
                user("Search X"),
                assistantWithTools("[{\"name\":\"search\"}]"),
                tool("Result X", "call-1"),
                assistant("Found it"),
                user("Current"));

        Map<ContentClass, List<MessageEntry>> classified =
                asm.classifyMessages(msgs);

        assertThat(classified.get(ContentClass.REFERENCED_TURNS))
                .hasSize(2);
        assertThat(classified.get(ContentClass.RECENT_RAW_HISTORY))
                .extracting(MessageEntry::content)
                .containsExactly("Search X", "Found it");
    }

    @Test
    void classifiesEmptyMessagesReturnsEmptyMap() {
        var asm = assembler(props(128_000));

        assertThat(asm.classifyMessages(List.of())).isEmpty();
        assertThat(asm.classifyMessages(null)).isEmpty();
    }

    @Test
    void classifiesOnlySystemAndUserNoMiddle() {
        var asm = assembler(props(128_000));
        var msgs = List.of(system("Sys"), user("Hello"));

        Map<ContentClass, List<MessageEntry>> classified =
                asm.classifyMessages(msgs);

        assertThat(classified).containsOnlyKeys(
                ContentClass.BASE_INSTRUCTIONS,
                ContentClass.CURRENT_INTERACTION);
        assertThat(classified)
                .doesNotContainKey(ContentClass.RECENT_RAW_HISTORY);
    }

    // ── Budget integration tests ────────────────────

    @Test
    void normalModePreservesAllMessages() {
        var asm = assembler(props(128_000));
        var msgs = List.of(
                system("System"),
                user("Q1"), assistant("A1"),
                user("Current"));

        ChatCompletionRequest result =
                asm.assemble(request(msgs), route());

        assertThat(result.messages())
                .extracting(MessageEntry::content)
                .containsExactly("System", "Q1", "A1", "Current");
    }

    @Test
    void softCompressionDoesNotInjectNote() {
        var p = new ContextEngineProperties(
                true, 25_000, 4096, 20, 5,
                0.70, 0.85, 0.95,
                0.3, 0.3, 0.2, 2000, true, 2000,
                200, 3600);
        var asm = assembler(p);
        var msgs = List.of(system("Sys"), user("Q"));

        ChatCompletionRequest result =
                asm.assemble(request(msgs), route());

        boolean hasNote = result.messages().stream()
                .anyMatch(m -> m.role() == LlmRole.DEVELOPER);
        assertThat(hasNote).isFalse();
    }

    @Test
    void hardCompressionInjectsNote() {
        var p = new ContextEngineProperties(
                true, 22_000, 4096, 20, 5,
                0.70, 0.85, 0.95,
                0.3, 0.3, 0.2, 2000, true, 2000,
                200, 3600);
        var asm = assembler(p);
        var msgs = List.of(system("Sys"), user("Q"));

        ChatCompletionRequest result =
                asm.assemble(request(msgs), route());

        assertThat(result.messages())
                .extracting(MessageEntry::content)
                .contains(ContextAssembler.HARD_COMPRESSION_NOTE);
    }

    @Test
    void emergencyDropsDroppableContent() {
        var p = new ContextEngineProperties(
                true, 20_200, 4096, 20, 5,
                0.70, 0.85, 0.95,
                0.3, 0.3, 0.2, 2000, true, 2000,
                200, 3600);
        var asm = assembler(p);
        var msgs = List.of(
                system("Sys"),
                user("Q1"), assistant("A1"),
                user("Q2"), assistant("A2"),
                user("Current"));

        ChatCompletionRequest result =
                asm.assemble(request(msgs), route());

        assertThat(result.messages())
                .extracting(MessageEntry::content)
                .contains("Sys", "Current");
        assertThat(result.messages())
                .extracting(MessageEntry::content)
                .contains(ContextAssembler.EMERGENCY_NOTE);
    }

    @Test
    void nonDroppableAlwaysIncluded() {
        var p = new ContextEngineProperties(
                true, 20_200, 4096, 20, 5,
                0.70, 0.85, 0.95,
                0.3, 0.3, 0.2, 2000, true, 2000,
                200, 3600);
        var asm = assembler(p);
        var msgs = List.of(
                system("Critical system prompt"),
                user("Important question"));

        ChatCompletionRequest result =
                asm.assemble(request(msgs), route());

        assertThat(result.messages())
                .extracting(MessageEntry::content)
                .contains("Critical system prompt",
                        "Important question");
    }

    @Test
    void toolDescriptionTokensAccountedInBudget() {
        var tools = List.of(
                new ToolDefinition("search",
                        "Search the web for information",
                        "{\"type\":\"object\"}"));
        var asm = assembler(props(128_000));
        var msgs = List.of(system("Sys"), user("Q"));

        ChatCompletionRequest result =
                asm.assemble(requestWithTools(msgs, tools), route());

        assertThat(result.messages()).isNotEmpty();
        assertThat(result.tools()).isEqualTo(tools);
    }

    // ── Trimming tests ──────────────────────────────

    @Test
    void recentHistoryRespectsTurnLimit() {
        var p = props(128_000, 2, 5);
        var asm = assembler(p);
        var msgs = List.of(
                system("Sys"),
                user("T1"), assistant("A1"),
                user("T2"), assistant("A2"),
                user("T3"), assistant("A3"),
                user("Current"));

        ChatCompletionRequest result =
                asm.assemble(request(msgs), route());

        assertThat(result.messages())
                .extracting(MessageEntry::content)
                .contains("T1", "A1", "T2", "A2", "T3", "A3");
    }

    @Test
    void olderTurnsMovedToCondensedHistory() {
        var p = props(128_000, 1, 5);
        var asm = assembler(p);
        var msgs = List.of(
                system("Sys"),
                user("Old"), assistant("OldReply"),
                user("Recent"), assistant("RecentReply"),
                user("Current"));

        ChatCompletionRequest result =
                asm.assemble(request(msgs), route());

        assertThat(result.messages())
                .extracting(MessageEntry::content)
                .contains("Old", "OldReply",
                        "Recent", "RecentReply");
    }

    @Test
    void recentHistoryTrimsToFitBudget() {
        String longContent = "x".repeat(12000);
        var p = props(128_000, 20, 5);
        var asm = assembler(p);
        var msgs = List.of(
                system("Sys"),
                user(longContent), assistant(longContent),
                user("Short"), assistant("Short"),
                user("Current"));

        ChatCompletionRequest result =
                asm.assemble(request(msgs), route());

        assertThat(result.messages())
                .extracting(MessageEntry::content)
                .contains("Current", "Sys");
    }

    @Test
    void referencedTurnsRespectsChainLimit() {
        var p = props(128_000, 20, 1);
        var asm = assembler(p);
        var msgs = List.of(
                system("Sys"),
                user("Q1"),
                assistantWithTools("[{\"name\":\"tool_a\"}]"),
                tool("Result A", "call-1"),
                user("Q2"),
                assistantWithTools("[{\"name\":\"tool_b\"}]"),
                tool("Result B", "call-2"),
                user("Current"));

        ChatCompletionRequest result =
                asm.assemble(request(msgs), route());

        assertThat(result.messages())
                .extracting(MessageEntry::content)
                .doesNotContain("Result A");
        assertThat(result.messages())
                .filteredOn(m -> m.role() == LlmRole.TOOL)
                .extracting(MessageEntry::content)
                .containsExactly("Result B");
    }

    @Test
    void referencedTurnsDropsOldestChainsFirst() {
        var p = props(128_000, 20, 2);
        var asm = assembler(p);
        var msgs = List.of(
                system("Sys"),
                assistantWithTools("[{\"name\":\"oldest\"}]"),
                tool("Oldest result", "c1"),
                assistantWithTools("[{\"name\":\"middle\"}]"),
                tool("Middle result", "c2"),
                assistantWithTools("[{\"name\":\"newest\"}]"),
                tool("Newest result", "c3"),
                user("Current"));

        ChatCompletionRequest result =
                asm.assemble(request(msgs), route());

        assertThat(result.messages())
                .filteredOn(m -> m.role() == LlmRole.TOOL)
                .extracting(MessageEntry::content)
                .containsExactly("Middle result", "Newest result");
    }

    @Test
    void emergencyDropsAllDroppable() {
        var p = new ContextEngineProperties(
                true, 20_200, 4096, 20, 5,
                0.70, 0.85, 0.95,
                0.3, 0.3, 0.2, 2000, true, 2000,
                200, 3600);
        var asm = assembler(p);
        var msgs = List.of(
                system("Sys"),
                assistantWithTools("[{\"name\":\"tool\"}]"),
                tool("Tool result", "c1"),
                user("Q1"), assistant("A1"),
                user("Current"));

        ChatCompletionRequest result =
                asm.assemble(request(msgs), route());

        assertThat(result.messages())
                .filteredOn(m -> m.role() == LlmRole.TOOL)
                .isEmpty();
    }

    // ── Render order tests ──────────────────────────

    @Test
    void baseInstructionsFirstInOutput() {
        var asm = assembler(props(128_000));
        var msgs = List.of(
                system("System first"),
                user("Q1"), assistant("A1"),
                user("Current"));

        ChatCompletionRequest result =
                asm.assemble(request(msgs), route());

        assertThat(result.messages().getFirst().content())
                .isEqualTo("System first");
    }

    @Test
    void runtimeNoteAfterBaseInstructions() {
        var p = new ContextEngineProperties(
                true, 22_000, 4096, 20, 5,
                0.70, 0.85, 0.95,
                0.3, 0.3, 0.2, 2000, true, 2000,
                200, 3600);
        var asm = assembler(p);
        var msgs = List.of(system("Sys"), user("Q"));

        ChatCompletionRequest result =
                asm.assemble(request(msgs), route());

        List<MessageEntry> assembled = result.messages();
        assertThat(assembled.get(0).content()).isEqualTo("Sys");
        assertThat(assembled.get(1).role())
                .isEqualTo(LlmRole.DEVELOPER);
    }

    @Test
    void referencedTurnsRetainOriginalChronology() {
        var asm = assembler(props(128_000));
        var msgs = List.of(
                system("Sys"),
                user("Q1"), assistant("A1"),
                assistantWithTools("[{\"name\":\"tool\"}]"),
                tool("Result", "c1"),
                user("Q2"), assistant("A2"),
                user("Current"));

        ChatCompletionRequest result =
                asm.assemble(request(msgs), route());

        List<String> contents = result.messages().stream()
                .map(MessageEntry::content).toList();

        int toolResultIdx = contents.indexOf("Result");
        int q1Idx = contents.indexOf("Q1");
        assertThat(toolResultIdx).isGreaterThan(q1Idx);
    }

    @Test
    void currentInteractionLastInOutput() {
        var asm = assembler(props(128_000));
        var msgs = List.of(
                system("Sys"),
                user("Q1"), assistant("A1"),
                user("Current"));

        ChatCompletionRequest result =
                asm.assemble(request(msgs), route());

        assertThat(result.messages().getLast().content())
                .isEqualTo("Current");
    }

    @Test
    void emptyClassesProduceNoMessages() {
        var asm = assembler(props(128_000));
        var msgs = List.of(system("Sys"), user("Q"));

        ChatCompletionRequest result =
                asm.assemble(request(msgs), route());

        assertThat(result.messages()).hasSize(2);
        assertThat(result.messages())
                .extracting(MessageEntry::role)
                .containsExactly(LlmRole.SYSTEM, LlmRole.USER);
    }

    // ── Telemetry tests ─────────────────────────────

    @Test
    void telemetryRecordEmittedAfterAssembly() {
        var buffer = new TelemetryRingBuffer(200, 3_600_000L);
        var asm = assembler(props(128_000), buffer);
        var msgs = List.of(system("Sys"), user("Q"));

        asm.assemble(request(msgs), route());

        assertThat(buffer.recent(10)).hasSize(1);
    }

    @Test
    void telemetryContainsCorrectPressureMode() {
        var buffer = new TelemetryRingBuffer(200, 3_600_000L);
        var asm = assembler(props(128_000), buffer);
        var msgs = List.of(system("Sys"), user("Q"));

        asm.assemble(request(msgs), route());

        AssemblyTelemetryRecord record = buffer.recent(1).getFirst();
        assertThat(record.pressureMode())
                .isEqualTo(PressureMode.NORMAL);
    }

    @Test
    void telemetryContainsClassDecisionsForAllClasses() {
        var buffer = new TelemetryRingBuffer(200, 3_600_000L);
        var asm = assembler(props(128_000), buffer);
        var msgs = List.of(system("Sys"), user("Q"));

        asm.assemble(request(msgs), route());

        AssemblyTelemetryRecord record = buffer.recent(1).getFirst();
        assertThat(record.classDecisions())
                .hasSize(ContentClass.values().length);
    }

    @Test
    void telemetryNormalizesModelId() {
        var buffer = new TelemetryRingBuffer(200, 3_600_000L);
        var asm = assembler(props(128_000), buffer);
        var msgs = List.of(system("Sys"), user("Q"));

        var req = new ChatCompletionRequest(
                "  GPT-4-Turbo  ", msgs, false, null, null,
                List.of(), null, null, null,
                new RequestMetadata("u", "p", "c"),
                Map.of());

        asm.assemble(req, route());

        AssemblyTelemetryRecord record = buffer.recent(1).getFirst();
        assertThat(record.normalizedModelId())
                .isEqualTo("gpt-4-turbo");
    }

    // ── End-to-end tests ────────────────────────────

    @Test
    void completeNormalConversationAssembled() {
        var asm = assembler(props(128_000));
        var msgs = List.of(
                system("You are a helpful assistant"),
                developer("Use tools wisely"),
                user("What is 2+2?"), assistant("4"),
                user("What is 3+3?"), assistant("6"),
                user("Final question"));

        ChatCompletionRequest result =
                asm.assemble(request(msgs), route());

        assertThat(result.messages())
                .extracting(MessageEntry::content)
                .containsExactly(
                        "You are a helpful assistant",
                        "Use tools wisely",
                        "What is 2+2?", "4",
                        "What is 3+3?", "6",
                        "Final question");
    }

    @Test
    void longConversationPreservesOlderViaCondensedHistory() {
        var p = props(128_000, 3, 5);
        var asm = assembler(p);

        List<MessageEntry> msgs = new ArrayList<>();
        msgs.add(system("System"));
        for (int i = 0; i < 10; i++) {
            msgs.add(user("Q" + i));
            msgs.add(assistant("A" + i));
        }
        msgs.add(user("Current"));

        ChatCompletionRequest result =
                asm.assemble(request(msgs), route());

        assertThat(result.messages())
                .extracting(MessageEntry::content)
                .contains("System", "Current", "Q7", "A7", "Q8", "A8", "Q9", "A9");
    }

    @Test
    void compressionNoteInjectedUnderPressure() {
        var p = new ContextEngineProperties(
                true, 22_000, 4096, 20, 5,
                0.70, 0.85, 0.95,
                0.3, 0.3, 0.2, 2000, true, 2000,
                200, 3600);
        var asm = assembler(p);
        var msgs = List.of(system("Sys"), user("Q"));

        ChatCompletionRequest result =
                asm.assemble(request(msgs), route());

        boolean hasNote = result.messages().stream()
                .anyMatch(m -> m.role() == LlmRole.DEVELOPER
                        && m.content() != null
                        && m.content().contains("significant"));
        assertThat(hasNote).isTrue();
    }

    @Test
    void requestFieldsPreserved() {
        var tools = List.of(new ToolDefinition(
                "calc", "Calculator", "{\"type\":\"object\"}"));
        var asm = assembler(props(128_000));
        var msgs = List.of(system("Sys"), user("Q"));

        var original = new ChatCompletionRequest(
                "gpt-4", msgs, true, null, 1024,
                tools, null, null, null,
                new RequestMetadata("u", "p", "c"),
                Map.of("key", "value"));

        ChatCompletionRequest result =
                asm.assemble(original, route());

        assertThat(result.modelIdentifier()).isEqualTo("gpt-4");
        assertThat(result.streaming()).isTrue();
        assertThat(result.maxOutputTokens()).isEqualTo(1024);
        assertThat(result.tools()).isEqualTo(tools);
        assertThat(result.metadata()).isEqualTo(original.metadata());
        assertThat(result.auxiliaryFields())
                .containsEntry("key", "value");
    }

    @Test
    void nullMessagesReturnsRequestUnchanged() {
        var asm = assembler(props(128_000));
        var req = new ChatCompletionRequest(
                "model", null, false, null, null,
                null, null, null, null, null, Map.of());

        ChatCompletionRequest result = asm.assemble(req, route());

        assertThat(result).isSameAs(req);
    }

    @Test
    void emptyMessagesReturnsRequestUnchangedNoTelemetry() {
        var buffer = new TelemetryRingBuffer(200, 3_600_000L);
        var asm = assembler(props(128_000), buffer);
        var req = new ChatCompletionRequest(
                "model", List.of(), false, null, null,
                List.of(), null, null, null, null, Map.of());

        ChatCompletionRequest result = asm.assemble(req, route());

        assertThat(result).isSameAs(req);
        assertThat(buffer.recent(10)).isEmpty();
    }

    @Test
    void multipleToolChainsTrimmedToLimit() {
        var p = props(128_000, 20, 2);
        var asm = assembler(p);
        var msgs = List.of(
                system("Sys"),
                assistantWithTools("[{\"name\":\"t1\"}]"),
                tool("R1", "c1"),
                assistantWithTools("[{\"name\":\"t2\"}]"),
                tool("R2", "c2"),
                assistantWithTools("[{\"name\":\"t3\"}]"),
                tool("R3", "c3"),
                assistantWithTools("[{\"name\":\"t4\"}]"),
                tool("R4", "c4"),
                user("Current"));

        ChatCompletionRequest result =
                asm.assemble(request(msgs), route());

        long toolMsgCount = result.messages().stream()
                .filter(m -> m.role() == LlmRole.TOOL).count();
        assertThat(toolMsgCount).isLessThanOrEqualTo(2);
        assertThat(result.messages())
                .filteredOn(m -> m.role() == LlmRole.TOOL)
                .extracting(MessageEntry::content)
                .contains("R4");
    }

    // ── Utility method tests ────────────────────────

    @Test
    void normalizeModelIdLowerCasesAndStrips() {
        var asm = assembler(props(128_000));
        assertThat(asm.normalizeModelId("  GPT-4  "))
                .isEqualTo("gpt-4");
        assertThat(asm.normalizeModelId("Claude-3.5-Sonnet"))
                .isEqualTo("claude-3.5-sonnet");
    }

    @Test
    void normalizeModelIdNullReturnsUnknown() {
        var asm = assembler(props(128_000));
        assertThat(asm.normalizeModelId(null))
                .isEqualTo(ContextAssembler.UNKNOWN_MODEL);
        assertThat(asm.normalizeModelId(""))
                .isEqualTo(ContextAssembler.UNKNOWN_MODEL);
        assertThat(asm.normalizeModelId("   "))
                .isEqualTo(ContextAssembler.UNKNOWN_MODEL);
    }

    @Test
    void compressionNoteMapping() {
        var asm = assembler(props(128_000));
        assertThat(asm.compressionNote(PressureMode.NORMAL))
                .isNull();
        assertThat(asm.compressionNote(PressureMode.SOFT_COMPRESSION))
                .isNull();
        assertThat(asm.compressionNote(
                PressureMode.HARD_COMPRESSION))
                .isEqualTo(ContextAssembler.HARD_COMPRESSION_NOTE);
        assertThat(asm.compressionNote(PressureMode.EMERGENCY))
                .isEqualTo(ContextAssembler.EMERGENCY_NOTE);
    }

    @Test
    void groupIntoTurnsGroupsByUserStart() {
        var asm = assembler(props(128_000));
        var msgs = List.of(
                user("Q1"), assistant("A1"),
                user("Q2"), assistant("A2"));

        List<List<MessageEntry>> turns = asm.groupIntoTurns(msgs);

        assertThat(turns).hasSize(2);
        assertThat(turns.get(0)).hasSize(2);
        assertThat(turns.get(1)).hasSize(2);
    }

    @Test
    void groupIntoTurnsHandlesLeadingAssistant() {
        var asm = assembler(props(128_000));
        var msgs = List.of(
                assistant("Orphan"),
                user("Q1"), assistant("A1"));

        List<List<MessageEntry>> turns = asm.groupIntoTurns(msgs);

        assertThat(turns).hasSize(2);
        assertThat(turns.get(0)).hasSize(1);
        assertThat(turns.get(0).getFirst().content())
                .isEqualTo("Orphan");
    }

    @Test
    void groupIntoToolChainsGroupsByAssistantStart() {
        var asm = assembler(props(128_000));
        var msgs = List.of(
                assistantWithTools("[t1]"), tool("R1", "c1"),
                assistantWithTools("[t2]"),
                tool("R2a", "c2"), tool("R2b", "c3"));

        List<List<MessageEntry>> chains =
                asm.groupIntoToolChains(msgs);

        assertThat(chains).hasSize(2);
        assertThat(chains.get(0)).hasSize(2);
        assertThat(chains.get(1)).hasSize(3);
    }

    // ── Redistribution tests ───────────────────────────

    @Test
    void surplusBudgetRedistributedToRecentHistory() {
        var p = props(128_000, 20, 5);
        var asm = assembler(p);
        String longMsg = "x".repeat(5000);

        var msgs = List.of(
                system("Sys"),
                user(longMsg), assistant(longMsg),
                user(longMsg), assistant(longMsg),
                user(longMsg), assistant(longMsg),
                user("Current"));

        ChatCompletionRequest result =
                asm.assemble(request(msgs), route());

        long historyMsgCount = result.messages().stream()
                .filter(m -> longMsg.equals(m.content()))
                .count();
        assertThat(historyMsgCount)
                .as("redistribution should recover trimmed history")
                .isEqualTo(6);
    }

    @Test
    void noRedistributionWhenHistoryFitsOriginalBudget() {
        var buffer = new TelemetryRingBuffer(200, 3_600_000L);
        var asm = assembler(props(128_000), buffer);
        var msgs = List.of(
                system("Sys"),
                user("Q1"), assistant("A1"),
                user("Current"));

        asm.assemble(request(msgs), route());

        AssemblyTelemetryRecord record = buffer.recent(1).getFirst();
        ClassDecision historyDecision =
                record.classDecisions().stream()
                        .filter(d -> d.contentClass()
                                == ContentClass.RECENT_RAW_HISTORY)
                        .findFirst().orElseThrow();
        assertThat(historyDecision.degraded()).isFalse();
    }

    // ── Provider error handling tests ──────────────────

    @Test
    void providerErrorRecordedAsEmptyBlock() {
        var p = props(128_000);
        ContentProvider failingProvider = new ContentProvider() {
            @Override
            public ContentClass targetClass() {
                return ContentClass.DURABLE_USER_FACTS;
            }
            @Override
            public ContentBlock provide(
                    AssemblyContext context, int budgetTokens) {
                throw new RuntimeException("test failure");
            }
        };
        var buffer = new TelemetryRingBuffer(200, 3_600_000L);
        var asm = new ContextAssembler(
                p, new BudgetPlanner(p), buffer,
                List.of(failingProvider), null);
        var msgs = List.of(system("Sys"), user("Q"));

        ChatCompletionRequest result =
                asm.assemble(request(msgs), route());

        assertThat(result.messages()).isNotEmpty();
        AssemblyTelemetryRecord record = buffer.recent(1).getFirst();
        ClassDecision factsDecision =
                record.classDecisions().stream()
                        .filter(d -> d.contentClass()
                                == ContentClass.DURABLE_USER_FACTS)
                        .findFirst().orElseThrow();
        assertThat(factsDecision.included()).isFalse();
        assertThat(factsDecision.degradationReason())
                .contains("error");
    }

    @Test
    void providerReceivesAssemblyContext() {
        var p = props(128_000);
        AssemblyContext[] captured = new AssemblyContext[1];
        ContentProvider capturingProvider = new ContentProvider() {
            @Override
            public ContentClass targetClass() {
                return ContentClass.DURABLE_USER_FACTS;
            }
            @Override
            public ContentBlock provide(
                    AssemblyContext context, int budgetTokens) {
                captured[0] = context;
                return new ContentBlock(
                        ContentClass.DURABLE_USER_FACTS,
                        List.of(), 0, 0, 0.0, null, false);
            }
        };
        var asm = new ContextAssembler(
                p, new BudgetPlanner(p),
                new TelemetryRingBuffer(200, 3_600_000L),
                List.of(capturingProvider), null);
        var msgs = List.of(system("Sys"), user("Q"));

        asm.assemble(request(msgs), route());

        assertThat(captured[0]).isNotNull();
        assertThat(captured[0].tenantId())
                .isEqualTo("test-tenant");
    }

    // ── Condensed history tests ───────────────────────

    @Test
    void classifiesOlderTurnsAsCondensedHistory() {
        var asm = assembler(props(128_000, 2, 5));
        List<MessageEntry> msgs = new ArrayList<>();
        msgs.add(system("Sys"));
        for (int i = 0; i < 5; i++) {
            msgs.add(user("Q" + i));
            msgs.add(assistant("A" + i));
        }
        msgs.add(user("Current"));

        Map<ContentClass, List<MessageEntry>> classified =
                asm.classifyMessages(msgs);

        assertThat(classified).containsKey(ContentClass.CONDENSED_HISTORY);
        assertThat(classified.get(ContentClass.CONDENSED_HISTORY))
                .extracting(MessageEntry::content)
                .contains("Q0", "A0", "Q1", "A1", "Q2", "A2");
        assertThat(classified.get(ContentClass.RECENT_RAW_HISTORY))
                .extracting(MessageEntry::content)
                .contains("Q3", "A3", "Q4", "A4");
    }

    @Test
    void shortConversationNoCondensedHistory() {
        var asm = assembler(props(128_000, 20, 5));
        var msgs = List.of(
                system("Sys"),
                user("Q1"), assistant("A1"),
                user("Q2"), assistant("A2"),
                user("Current"));

        Map<ContentClass, List<MessageEntry>> classified =
                asm.classifyMessages(msgs);

        assertThat(classified)
                .doesNotContainKey(ContentClass.CONDENSED_HISTORY);
        assertThat(classified)
                .containsKey(ContentClass.RECENT_RAW_HISTORY);
    }

    @Test
    void condensedHistoryRenderedBeforeRecentHistory() {
        var p = props(128_000, 1, 5);
        var asm = assembler(p);
        var msgs = List.of(
                system("Sys"),
                user("Older"), assistant("OlderReply"),
                user("Recent"), assistant("RecentReply"),
                user("Current"));

        ChatCompletionRequest result =
                asm.assemble(request(msgs), route());

        List<String> contents = result.messages().stream()
                .map(MessageEntry::content).toList();
        int olderIdx = contents.indexOf("Older");
        int recentIdx = contents.indexOf("Recent");
        assertThat(olderIdx)
                .as("condensed history before recent history")
                .isLessThan(recentIdx);
    }

    @Test
    void condensedHistoryDroppedUnderEmergency() {
        var p = new ContextEngineProperties(
                true, 20_200, 4096, 2, 5,
                0.70, 0.85, 0.95,
                0.3, 0.3, 0.2, 2000, true, 2000,
                200, 3600);
        var buffer = new TelemetryRingBuffer(200, 3_600_000L);
        var asm = assembler(p, buffer);
        var msgs = List.of(
                system("Sys"),
                user("Old1"), assistant("OldA1"),
                user("Old2"), assistant("OldA2"),
                user("Old3"), assistant("OldA3"),
                user("R1"), assistant("RA1"),
                user("R2"), assistant("RA2"),
                user("Current"));

        asm.assemble(request(msgs), route());

        AssemblyTelemetryRecord record = buffer.recent(1).getFirst();
        ClassDecision condensedDecision =
                record.classDecisions().stream()
                        .filter(d -> d.contentClass()
                                == ContentClass.CONDENSED_HISTORY)
                        .findFirst().orElseThrow();
        assertThat(condensedDecision.included()).isFalse();
    }

    @Test
    void condensedHistorySurplusRedistributedToRecentHistory() {
        var p = props(128_000, 2, 5);
        var buffer = new TelemetryRingBuffer(200, 3_600_000L);
        var asm = assembler(p, buffer);

        List<MessageEntry> msgs = new ArrayList<>();
        msgs.add(system("Sys"));
        String longMsg = "x".repeat(3000);
        for (int i = 0; i < 5; i++) {
            msgs.add(user(longMsg));
            msgs.add(assistant(longMsg));
        }
        msgs.add(user("Current"));

        asm.assemble(request(msgs), route());

        AssemblyTelemetryRecord record = buffer.recent(1).getFirst();
        ClassDecision condensed = record.classDecisions().stream()
                .filter(d -> d.contentClass()
                        == ContentClass.CONDENSED_HISTORY)
                .findFirst().orElseThrow();
        assertThat(condensed.allocatedTokens())
                .isGreaterThan(0);
        ClassDecision recentHistory = record.classDecisions().stream()
                .filter(d -> d.contentClass()
                        == ContentClass.RECENT_RAW_HISTORY)
                .findFirst().orElseThrow();
        assertThat(recentHistory.actualTokens())
                .as("recent history uses tokens after redistribution")
                .isGreaterThan(0);
    }

    @Test
    void condensedHistoryCompressorSelectsHighScoring() {
        var p = props(128_000, 1, 5);
        var asm = assembler(p);

        String substantive = "x".repeat(300);
        var msgs = List.of(
                system("Sys"),
                user("short"),
                assistant(substantive),
                user("another short"),
                user("Recent"), assistant("RecentReply"),
                user("Current"));

        ChatCompletionRequest result =
                asm.assemble(request(msgs), route());

        assertThat(result.messages())
                .extracting(MessageEntry::content)
                .contains(substantive);
    }

    // ── Model-aware budget resolution ──────────────────

    @Test
    void resolveContextBudgetUsesModelContextWindow() {
        var p = props(128_000);
        var model = new RegisteredModel(
                "test-tenant", "owner", "GPT-4", "gpt-4");
        model.setContextWindow(32_000);

        ModelRepository repo = stubRepo(Optional.of(model));
        var asm = new ContextAssembler(
                p, new BudgetPlanner(p),
                new TelemetryRingBuffer(200, 3_600_000L),
                List.of(), repo);

        int budget = asm.resolveContextBudget(
                "test-tenant", "gpt-4");
        assertThat(budget).isEqualTo(32_000);
    }

    @Test
    void resolveContextBudgetCapsAtGlobalBudget() {
        var p = props(16_000);
        var model = new RegisteredModel(
                "test-tenant", "owner", "GPT-4", "gpt-4");
        model.setContextWindow(128_000);

        ModelRepository repo = stubRepo(Optional.of(model));
        var asm = new ContextAssembler(
                p, new BudgetPlanner(p),
                new TelemetryRingBuffer(200, 3_600_000L),
                List.of(), repo);

        int budget = asm.resolveContextBudget(
                "test-tenant", "gpt-4");
        assertThat(budget).isEqualTo(16_000);
    }

    @Test
    void resolveContextBudgetFallsBackWhenModelNotFound() {
        var p = props(128_000);
        ModelRepository repo = stubRepo(Optional.empty());
        var asm = new ContextAssembler(
                p, new BudgetPlanner(p),
                new TelemetryRingBuffer(200, 3_600_000L),
                List.of(), repo);

        int budget = asm.resolveContextBudget(
                "test-tenant", "unknown-model");
        assertThat(budget).isEqualTo(128_000);
    }

    @Test
    void resolveContextBudgetFallsBackWhenNullContextWindow() {
        var p = props(128_000);
        var model = new RegisteredModel(
                "test-tenant", "owner", "GPT-4", "gpt-4");
        model.setContextWindow(null);

        ModelRepository repo = stubRepo(Optional.of(model));
        var asm = new ContextAssembler(
                p, new BudgetPlanner(p),
                new TelemetryRingBuffer(200, 3_600_000L),
                List.of(), repo);

        int budget = asm.resolveContextBudget(
                "test-tenant", "gpt-4");
        assertThat(budget).isEqualTo(128_000);
    }

    @Test
    void resolveContextBudgetFallsBackWhenZeroContextWindow() {
        var p = props(128_000);
        var model = new RegisteredModel(
                "test-tenant", "owner", "GPT-4", "gpt-4");
        model.setContextWindow(0);

        ModelRepository repo = stubRepo(Optional.of(model));
        var asm = new ContextAssembler(
                p, new BudgetPlanner(p),
                new TelemetryRingBuffer(200, 3_600_000L),
                List.of(), repo);

        int budget = asm.resolveContextBudget(
                "test-tenant", "gpt-4");
        assertThat(budget).isEqualTo(128_000);
    }

    @Test
    void resolveContextBudgetFallsBackWhenNegativeContextWindow() {
        var p = props(128_000);
        var model = new RegisteredModel(
                "test-tenant", "owner", "GPT-4", "gpt-4");
        model.setContextWindow(-1);

        ModelRepository repo = stubRepo(Optional.of(model));
        var asm = new ContextAssembler(
                p, new BudgetPlanner(p),
                new TelemetryRingBuffer(200, 3_600_000L),
                List.of(), repo);

        int budget = asm.resolveContextBudget(
                "test-tenant", "gpt-4");
        assertThat(budget).isEqualTo(128_000);
    }

    @Test
    void resolveContextBudgetFallsBackWhenNullModelRepository() {
        var p = props(128_000);
        var asm = new ContextAssembler(
                p, new BudgetPlanner(p),
                new TelemetryRingBuffer(200, 3_600_000L),
                List.of(), null);

        int budget = asm.resolveContextBudget(
                "test-tenant", "gpt-4");
        assertThat(budget).isEqualTo(128_000);
    }

    @Test
    void resolveContextBudgetFallsBackWhenNullTenantId() {
        var p = props(128_000);
        ModelRepository repo = stubRepo(Optional.empty());
        var asm = new ContextAssembler(
                p, new BudgetPlanner(p),
                new TelemetryRingBuffer(200, 3_600_000L),
                List.of(), repo);

        int budget = asm.resolveContextBudget(null, "gpt-4");
        assertThat(budget).isEqualTo(128_000);
    }

    @Test
    void resolveContextBudgetFallsBackWhenNullModelId() {
        var p = props(128_000);
        ModelRepository repo = stubRepo(Optional.empty());
        var asm = new ContextAssembler(
                p, new BudgetPlanner(p),
                new TelemetryRingBuffer(200, 3_600_000L),
                List.of(), repo);

        int budget = asm.resolveContextBudget(
                "test-tenant", null);
        assertThat(budget).isEqualTo(128_000);
    }

    @Test
    void resolveContextBudgetFallsBackOnRepositoryException() {
        var p = props(128_000);
        ModelRepository repo = throwingRepo();
        var asm = new ContextAssembler(
                p, new BudgetPlanner(p),
                new TelemetryRingBuffer(200, 3_600_000L),
                List.of(), repo);

        int budget = asm.resolveContextBudget(
                "test-tenant", "gpt-4");
        assertThat(budget).isEqualTo(128_000);
    }

    // ── Telemetry conversationId ───────────────────────

    @Test
    void telemetryRecordsConversationId() {
        var p = props(128_000);
        var buffer = new TelemetryRingBuffer(200, 3_600_000L);
        var asm = assembler(p, buffer);

        var messages = List.of(
                system("Sys"), user("Hello"));
        var request = new ChatCompletionRequest(
                "test-model", messages, false, null, null,
                List.of(), null, null, null,
                new RequestMetadata("u", "p", "c"),
                Map.of("chat_id", "chat-42"));

        asm.assemble(request, route());

        AssemblyTelemetryRecord record =
                buffer.recent(1).getFirst();
        assertThat(record.conversationId()).isEqualTo("chat-42");
    }

    @Test
    void telemetryConversationIdNullWhenNoChatId() {
        var p = props(128_000);
        var buffer = new TelemetryRingBuffer(200, 3_600_000L);
        var asm = assembler(p, buffer);

        var messages = List.of(
                system("Sys"), user("Hello"));
        var request = new ChatCompletionRequest(
                "test-model", messages, false, null, null,
                List.of(), null, null, null,
                new RequestMetadata("u", "p", "c"),
                Map.of());

        asm.assemble(request, route());

        AssemblyTelemetryRecord record =
                buffer.recent(1).getFirst();
        assertThat(record.conversationId()).isNull();
    }

    // ── Model-aware budget E2E ────────────────────────

    @Test
    void assembleUsesModelContextWindowForBudgetPlanning() {
        var p = props(128_000);
        var model = new RegisteredModel(
                "test-tenant", "owner", "GPT-4", "test-model");
        model.setContextWindow(8_000);

        ModelRepository repo = stubRepoStrict(
                "test-tenant", "test-model",
                Optional.of(model));
        var buffer = new TelemetryRingBuffer(200, 3_600_000L);
        var asm = new ContextAssembler(
                p, new BudgetPlanner(p), buffer,
                List.of(), repo);

        var messages = List.of(
                system("Sys"), user("Hello"));
        var request = request(messages);
        asm.assemble(request, route());

        AssemblyTelemetryRecord record =
                buffer.recent(1).getFirst();
        assertThat(record.totalAvailableBudget())
                .isEqualTo(8_000
                        - ContextEngineProperties
                        .DEFAULT_RESERVED_OUTPUT_BUDGET);
    }

    @Test
    void telemetryConversationIdNullWhenAuxiliaryFieldsNull() {
        var p = props(128_000);
        var buffer = new TelemetryRingBuffer(200, 3_600_000L);
        var asm = assembler(p, buffer);

        var messages = List.of(
                system("Sys"), user("Hello"));
        var request = new ChatCompletionRequest(
                "test-model", messages, false, null, null,
                List.of(), null, null, null,
                new RequestMetadata("u", "p", "c"),
                null);

        asm.assemble(request, route());

        AssemblyTelemetryRecord record =
                buffer.recent(1).getFirst();
        assertThat(record.conversationId()).isNull();
    }

    @Test
    void resolveContextBudgetCapsAtGlobalWhenEqual() {
        var p = props(32_000);
        var model = new RegisteredModel(
                "test-tenant", "owner", "GPT-4", "gpt-4");
        model.setContextWindow(32_000);

        ModelRepository repo = stubRepo(Optional.of(model));
        var asm = new ContextAssembler(
                p, new BudgetPlanner(p),
                new TelemetryRingBuffer(200, 3_600_000L),
                List.of(), repo);

        int budget = asm.resolveContextBudget(
                "test-tenant", "gpt-4");
        assertThat(budget).isEqualTo(32_000);
    }

    // ── Stub helpers ──────────────────────────────────

    private static ModelRepository stubRepo(
            Optional<RegisteredModel> result) {
        ModelRepository repo = mock(ModelRepository.class);
        when(repo
                .findFirstByTenantIdAndBaseModelIdAndDeletedFalseOrderByCreatedAtAsc(
                        anyString(), anyString()))
                .thenReturn(result);
        return repo;
    }

    private static ModelRepository stubRepoStrict(
            String tenantId, String baseModelId,
            Optional<RegisteredModel> result) {
        ModelRepository repo = mock(ModelRepository.class);
        when(repo
                .findFirstByTenantIdAndBaseModelIdAndDeletedFalseOrderByCreatedAtAsc(
                        org.mockito.Mockito.eq(tenantId),
                        org.mockito.Mockito.eq(baseModelId)))
                .thenReturn(result);
        return repo;
    }

    private static ModelRepository throwingRepo() {
        ModelRepository repo = mock(ModelRepository.class);
        when(repo
                .findFirstByTenantIdAndBaseModelIdAndDeletedFalseOrderByCreatedAtAsc(
                        anyString(), anyString()))
                .thenThrow(new RuntimeException("DB error"));
        return repo;
    }
}
