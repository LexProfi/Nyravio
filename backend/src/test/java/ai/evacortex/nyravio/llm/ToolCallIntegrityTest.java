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

import static org.assertj.core.api.Assertions.assertThat;
import java.util.List;
import org.junit.jupiter.api.Test;

class ToolCallIntegrityTest {
    private static MessageEntry assistant(String json) {
        return new MessageEntry(LlmRole.ASSISTANT, null, null, json);
    }

    private static MessageEntry tool(String callId) {
        return new MessageEntry(LlmRole.TOOL, "result", callId, null);
    }

    private static String canonicalCall(String id, String name) {
        return "{\"id\":\"" + id + "\",\"type\":\"function\","
                + "\"function\":{\"name\":\"" + name
                + "\",\"arguments\":\"{}\"}}";
    }

    @Test
    void acceptsCompleteParallelToolResultsInEitherOrder() {
        MessageEntry call = assistant("[" + canonicalCall("a", "first")
                + "," + canonicalCall("b", "second") + "]");
        assertThat(ToolCallIntegrity.complete(call, List.of(tool("b"), tool("a"))))
                .isTrue();
    }

    @Test
    void rejectsMissingDuplicatedAndUnknownResults() {
        MessageEntry call = assistant("[" + canonicalCall("a", "first")
                + "," + canonicalCall("b", "second") + "]");
        assertThat(ToolCallIntegrity.complete(call, List.of(tool("a")))).isFalse();
        assertThat(ToolCallIntegrity.complete(call, List.of(tool("a"), tool("a"))))
                .isFalse();
        assertThat(ToolCallIntegrity.complete(call, List.of(tool("a"), tool("c"))))
                .isFalse();
    }

    @Test
    void rejectsInvalidCallJsonAndOrphanResults() {
        assertThat(ToolCallIntegrity.complete(assistant("broken"), List.of(tool("a"))))
                .isFalse();
        assertThat(ToolCallIntegrity.sanitize(List.of(
                new MessageEntry(LlmRole.USER, "Hi", null, null),
                tool("orphan"))))
                .hasSize(1);
    }

    @Test
    void rejectsMatchingResultIdsWhenTheDeclaredFunctionIsMalformed() {
        for (String malformed : List.of(
                "[{\"id\":\"x\"}]",
                "[{\"id\":\"x\",\"function\":{\"name\":\"\"}}]",
                "[{\"id\":\"x\",\"type\":\"bogus\",\"name\":\"read\"}]",
                "[{\"id\":\"x\",\"type\":\"function\",\"name\":\"read\"}]",
                "[{\"id\":\"x\",\"function\":{\"name\":\"read\",\"arguments\":\"{broken\"}}]",
                "[{\"id\":\"x\",\"function\":{\"name\":\"read\",\"arguments\":\"[]\"}}]",
                "[{\"id\":\"x\",\"function\":{\"name\":\"read\",\"arguments\":null}}]")) {
            assertThat(ToolCallIntegrity.complete(assistant(malformed), List.of(tool("x"))))
                    .as("Malformed stored function history: %s", malformed)
                    .isFalse();
        }
    }

    @Test
    void acceptsCanonicalAndLegacyProviderFunctionShapes() {
        for (String valid : List.of(
                "[{\"id\":\"x\",\"type\":\"function\",\"function\":{\"name\":\"read\",\"arguments\":\"{\\\"key\\\":1}\"}}]",
                "[{\"id\":\"x\",\"type\":\"tool_use\",\"name\":\"read\",\"input\":{\"key\":1}}]",
                "[{\"id\":\"x\",\"name\":\"read\",\"args\":{\"key\":1}}]",
                "[{\"id\":\"x\",\"function\":{\"name\":\"read\"}}]")) {
            assertThat(ToolCallIntegrity.complete(assistant(valid), List.of(tool("x"))))
                    .as("Valid stored function history: %s", valid)
                    .isTrue();
        }
    }

    @Test
    void sanitizeDropsMalformedCompleteToolExchangeWithoutLosingOtherMessages() {
        MessageEntry before = new MessageEntry(LlmRole.USER, "Question", null, null);
        MessageEntry malformed = assistant("[{\"id\":\"x\"}]");
        MessageEntry after = new MessageEntry(LlmRole.USER, "Next question", null, null);
        assertThat(ToolCallIntegrity.sanitize(List.of(
                before, malformed, tool("x"), after)))
                .containsExactly(before, after);
    }

    @Test
    void previousWorkspaceReadsCannotReturnAsAuthorizedEvidence() {
        var privateCall = canonicalCall("lookup", "search_memory");
        var other = canonicalCall("other", "lookup");
        var skill = canonicalCall("guidance", "read_skill");
        var batch = assistant("[" + privateCall + "," + skill + "," + other + "]");
        var sensitive = new MessageEntry(LlmRole.TOOL, "obsolete personal data", "lookup", null);
        var history = List.of(batch, sensitive, tool("guidance"), tool("other"));
        assertThat(ToolCallIntegrity.sanitize(history)).isEqualTo(history);
        var replay = ManagedConversationHistoryService.sanitizeToolHistory(history);
        assertThat(replay).hasSize(2);
        assertThat(replay.getFirst().toolCalls()).isEqualTo("[" + other + "]");
        assertThat(replay.getLast()).isEqualTo(tool("other"));
        assertThat(ManagedConversationHistoryService.sanitizeToolHistory(
                List.of(assistant("[" + privateCall + "]"), sensitive))).isEmpty();
    }

    @Test
    void workspaceReferencesArePrivateToLiveToolCalls() {
        for (String name : List.of("search_memory", "remember", "forget")) {
            String history = ToolLoopOrchestrator.serializeToolCallsForHistory(List.of(
                    new AccumulatedToolCall(0, "lookup", name, "{\"ref\":\"private-reference\"}")));
            assertThat(history).contains(name, "lookup").doesNotContain("private-reference");
        }
        var result = new ToolCallResult.Success("lookup", "search_memory", "private-result");
        assertThat(result.content()).isEqualTo("private-result");
        assertThat(result.publicContent()).doesNotContain("private-result");
        assertThat(new ToolCallResult.Success("edit", "remember", "stored").publicContent()).isEqualTo("stored");
    }

    @Test
    void portableReplayDropsPrivateMutationsAndNativeMetadataWithoutChangingLiveBatch() {
        var batch = assistant("""
                [{"id":"a","name":"remember","args":{"content":"obsolete"}},
                 {"id":"b","type":"tool_use","name":"forget","input":{"ref":"temporary"}},
                 {"id":"c","name":"lookup","args":{"n":1},"thoughtSignature":"sensitive"}]
                """);
        var history = List.of(batch, tool("c"), tool("b"), tool("a"));
        var safe = ToolCallIntegrity.sanitizeStored(history);
        assertThat(safe).hasSize(2);
        assertThat(safe.getLast()).isEqualTo(tool("c"));
        assertThat(safe.getFirst().toolCalls()).contains("lookup", "arguments")
                .doesNotContain("obsolete", "temporary", "sensitive", "remember", "forget");
        assertThat(ToolCallIntegrity.sanitizeStored(safe)).isEqualTo(safe);
        assertThat(ToolCallIntegrity.sanitize(history)).isEqualTo(history);
    }
}
