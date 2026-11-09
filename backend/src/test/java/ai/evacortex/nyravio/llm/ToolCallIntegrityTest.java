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

    @Test
    void acceptsCompleteParallelToolResultsInEitherOrder() {
        MessageEntry call = assistant("[{\"id\":\"a\"},{\"id\":\"b\"}]");
        assertThat(ToolCallIntegrity.complete(call, List.of(tool("b"), tool("a"))))
                .isTrue();
    }

    @Test
    void rejectsMissingDuplicatedAndUnknownResults() {
        MessageEntry call = assistant("[{\"id\":\"a\"},{\"id\":\"b\"}]");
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
}
