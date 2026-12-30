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

class StreamEventTest {

    @Test
    void contentDeltaCarriesText() {
        StreamEvent event = new StreamEvent.ContentDelta("Hello");
        assertThat(event).isInstanceOf(StreamEvent.ContentDelta.class);
        assertThat(((StreamEvent.ContentDelta) event).text()).isEqualTo("Hello");
    }

    @Test
    void thinkingDeltaCarriesText() {
        StreamEvent event = new StreamEvent.ThinkingDelta("reasoning");
        assertThat(((StreamEvent.ThinkingDelta) event).text()).isEqualTo("reasoning");
    }

    @Test
    void finishEventWithAllReasons() {
        for (FinishReason reason : FinishReason.values()) {
            StreamEvent.FinishEvent finish = new StreamEvent.FinishEvent(reason, null);
            assertThat(finish.reason()).isEqualTo(reason);
            assertThat(finish.errorDetail()).isNull();
        }
    }

    @Test
    void usageReportWithOptionalFields() {
        StreamEvent.UsageReport full = new StreamEvent.UsageReport(
                100, 50, 20, 80, 10);
        assertThat(full.inputTokens()).isEqualTo(100);
        assertThat(full.outputTokens()).isEqualTo(50);
        assertThat(full.reasoningTokens()).isEqualTo(20);
        assertThat(full.cacheReadTokens()).isEqualTo(80);
        assertThat(full.cacheWriteTokens()).isEqualTo(10);

        StreamEvent.UsageReport minimal = new StreamEvent.UsageReport(
                100, 50, null, null, null);
        assertThat(minimal.reasoningTokens()).isNull();
        assertThat(minimal.cacheReadTokens()).isNull();
    }

    @Test
    void sealedInterfaceExhaustiveSwitch() {
        List<StreamEvent> events = List.of(
                new StreamEvent.ContentDelta("text"),
                StreamEvent.ProviderProgress.INSTANCE,
                new StreamEvent.ThinkingDelta("think"),
                new StreamEvent.StatusEvent("op1", "Searching", null, StatusPhase.STARTED),
                new StreamEvent.ToolCallDelta(0, "tc1", "search", "{\"q\":"),
                new StreamEvent.ToolResultEvent("tc1", "result"),
                new StreamEvent.CitationEvent("url", "Source", "https://example.com", null),
                new StreamEvent.ArtifactEvent("a1", "code", "Main.java", "java",
                        "class Main {}", "v1"),
                new StreamEvent.CodeResultEvent("output", "", 0, List.of()),
                new StreamEvent.UsageReport(10, 5, null, null, null),
                new StreamEvent.FinishEvent(FinishReason.STOP, null),
                new StreamEvent.TaskStarted("t1", "running", "inline"),
                new StreamEvent.TaskStep("t1", 1, "tool_call", "started", "search", null),
                new StreamEvent.TaskStateChange("t1", "completed", "natural", 5, 10000L),
                new StreamEvent.IterationComplete(0),
                new StreamEvent.MemoryEvent(
                        StreamEvent.MemoryEvent.MemoryEventType.RECALLED, 3, null)
        );

        for (StreamEvent event : events) {
            String type = switch (event) {
                case StreamEvent.ProvenanceEvent ignored -> "provenance";
                case StreamEvent.ContentDelta e -> "content";
                case StreamEvent.ProviderProgress ignored -> "progress";
                case StreamEvent.ThinkingDelta e -> "thinking";
                case StreamEvent.StatusEvent e -> "status";
                case StreamEvent.ToolCallDelta e -> "tool_call";
                case StreamEvent.ToolResultEvent e -> "tool_result";
                case StreamEvent.CitationEvent e -> "citation";
                case StreamEvent.ArtifactEvent e -> "artifact";
                case StreamEvent.CodeResultEvent e -> "code_result";
                case StreamEvent.UsageProgress e -> "usage_progress";
                case StreamEvent.UsageReport e -> "usage";
                case StreamEvent.FinishEvent e -> "finish";
                case StreamEvent.ApprovalRequired e -> "approval";
                case StreamEvent.TaskStarted e -> "task_started";
                case StreamEvent.TaskStep e -> "task_step";
                case StreamEvent.TaskStateChange e -> "task_state_change";
                case StreamEvent.IterationComplete e -> "iteration_complete";
                case StreamEvent.MemoryEvent e -> "memory";
                case StreamEvent.AgentParentResolved e -> "agent_parent_resolved";
                case StreamEvent.ValidatedToolsEvent e -> "validated_tools";
                case StreamEvent.ValidatedAuxEvent e -> "validated_aux";
            };
            assertThat(type).isNotBlank();
        }
    }

    @Test
    void recordEquality() {
        StreamEvent.ContentDelta a = new StreamEvent.ContentDelta("hello");
        StreamEvent.ContentDelta b = new StreamEvent.ContentDelta("hello");
        StreamEvent.ContentDelta c = new StreamEvent.ContentDelta("world");

        assertThat(a).isEqualTo(b);
        assertThat(a.hashCode()).isEqualTo(b.hashCode());
        assertThat(a).isNotEqualTo(c);
    }

    @Test
    void statusEventCarriesAllFields() {
        StreamEvent.StatusEvent status = new StreamEvent.StatusEvent(
                "op-123", "Searching the web", "query: test", StatusPhase.IN_PROGRESS);
        assertThat(status.operationId()).isEqualTo("op-123");
        assertThat(status.label()).isEqualTo("Searching the web");
        assertThat(status.detail()).isEqualTo("query: test");
        assertThat(status.phase()).isEqualTo(StatusPhase.IN_PROGRESS);
    }

    @Test
    void toolCallDeltaAccumulatesFragments() {
        StreamEvent.ToolCallDelta nameChunk = new StreamEvent.ToolCallDelta(
                0, "tc-1", "get_weather", null);
        StreamEvent.ToolCallDelta argChunk = new StreamEvent.ToolCallDelta(
                0, "tc-1", null, "{\"city\":\"NYC\"}");

        assertThat(nameChunk.name()).isEqualTo("get_weather");
        assertThat(nameChunk.argumentFragment()).isNull();
        assertThat(argChunk.name()).isNull();
        assertThat(argChunk.argumentFragment()).isEqualTo("{\"city\":\"NYC\"}");
    }

    @Test
    void artifactEventCarriesVersioning() {
        StreamEvent.ArtifactEvent v1 = new StreamEvent.ArtifactEvent(
                "art-1", "code", "app.py", "python", "print('hello')", "v1");
        StreamEvent.ArtifactEvent v2 = new StreamEvent.ArtifactEvent(
                "art-1", "code", "app.py", "python", "print('world')", "v2");

        assertThat(v1.artifactId()).isEqualTo(v2.artifactId());
        assertThat(v1.versionId()).isNotEqualTo(v2.versionId());
    }
}
