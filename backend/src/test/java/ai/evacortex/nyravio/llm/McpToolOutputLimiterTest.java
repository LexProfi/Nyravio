/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.llm;

import static org.assertj.core.api.Assertions.assertThat;

import ai.evacortex.nyravio.toolserver.McpJsonRpc;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class McpToolOutputLimiterTest {
    private static McpJsonRpc.ToolCallContent content(String value) {
        return new McpJsonRpc.ToolCallContent("text", value);
    }

    @Test
    void keepsSmallResultsExactly() {
        assertThat(McpToolOutputLimiter.join(
                List.of(content("alpha"), content("beta"))))
                .isEqualTo("alpha\nbeta");
    }

    @Test
    void keepsAnExactLimitResultWithoutTruncation() {
        String value = "x".repeat(McpToolOutputLimiter.MAX_RESULT_CHARS);
        assertThat(McpToolOutputLimiter.join(List.of(content(value))))
                .isEqualTo(value);
    }

    @Test
    void capsOversizedSingleResult() {
        String value = "x".repeat(McpToolOutputLimiter.MAX_RESULT_CHARS + 100);
        String output = McpToolOutputLimiter.join(List.of(content(value)));
        assertThat(output).hasSize(McpToolOutputLimiter.MAX_RESULT_CHARS);
        assertThat(output).isEqualTo(
                "x".repeat(McpToolOutputLimiter.MAX_RESULT_CHARS
                        - McpToolOutputLimiter.TRUNCATION_NOTICE.length())
                        + McpToolOutputLimiter.TRUNCATION_NOTICE);
    }

    @Test
    void capsAcrossMultipleBlocksIncludingNewline() {
        String first = "a".repeat(20);
        String output = McpToolOutputLimiter.join(
                List.of(content(first),
                        content("B".repeat(McpToolOutputLimiter.MAX_RESULT_CHARS))));
        int copy = McpToolOutputLimiter.MAX_RESULT_CHARS
                - McpToolOutputLimiter.TRUNCATION_NOTICE.length()
                - first.length() - 1;
        assertThat(output).hasSize(McpToolOutputLimiter.MAX_RESULT_CHARS);
        assertThat(output).isEqualTo(
                first + "\n" + "B".repeat(copy)
                        + McpToolOutputLimiter.TRUNCATION_NOTICE);
    }

    @Test
    void neverSplitsUtf16SurrogatePair() {
        int copyLimit = McpToolOutputLimiter.MAX_RESULT_CHARS
                - McpToolOutputLimiter.TRUNCATION_NOTICE.length();
        String prefix = "a".repeat(copyLimit - 1);
        String padding = "x".repeat(McpToolOutputLimiter.TRUNCATION_NOTICE.length() + 10);
        String output = McpToolOutputLimiter.join(
                List.of(content(prefix + "\uD83D\uDE80" + padding)));
        assertThat(output).isEqualTo(
                prefix + McpToolOutputLimiter.TRUNCATION_NOTICE);
        assertThat(output.length()).isLessThanOrEqualTo(
                McpToolOutputLimiter.MAX_RESULT_CHARS);
    }

    @Test
    void handlesNullOrMissingBlocks() {
        assertThat(McpToolOutputLimiter.join(null)).isEmpty();
        assertThat(McpToolOutputLimiter.join(List.of())).isEmpty();
        assertThat(McpToolOutputLimiter.join(Arrays.asList(
                null, content("ok"), null, content(null))))
                .isEqualTo("ok\n");
    }
}
