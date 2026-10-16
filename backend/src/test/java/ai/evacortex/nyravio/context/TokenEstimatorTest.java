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

import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.ToolDefinition;
import java.util.List;
import org.junit.jupiter.api.Test;

class TokenEstimatorTest {

    @Test
    void nullStringReturnsZero() {
        assertThat(TokenEstimator.estimate((String) null)).isZero();
    }

    @Test
    void emptyStringReturnsZero() {
        assertThat(TokenEstimator.estimate("")).isZero();
    }

    @Test
    void fourCharStringReturnsOne() {
        assertThat(TokenEstimator.estimate("abcd")).isEqualTo(1);
    }

    @Test
    void fiveCharStringReturnsTwo() {
        assertThat(TokenEstimator.estimate("abcde")).isEqualTo(2);
    }

    @Test
    void nullMessageListReturnsZero() {
        assertThat(TokenEstimator.estimate((List<MessageEntry>) null))
                .isZero();
    }

    @Test
    void singleMessageEstimate() {
        var msg = new MessageEntry(
                LlmRole.USER, "Hello world!", null, null);
        int expected = TokenEstimator.estimate("Hello world!")
                + TokenEstimator.MESSAGE_OVERHEAD;
        assertThat(TokenEstimator.estimate(List.of(msg)))
                .isEqualTo(expected);
    }

    @Test
    void messageWithToolCallsIncludesToolCallTokens() {
        String toolCalls = "{\"name\":\"search\",\"args\":{\"q\":\"test\"}}";
        var msg = new MessageEntry(
                LlmRole.ASSISTANT, "Let me search.", null, toolCalls);
        int expected = TokenEstimator.estimate("Let me search.")
                + TokenEstimator.estimate(toolCalls)
                + TokenEstimator.MESSAGE_OVERHEAD;
        assertThat(TokenEstimator.estimate(List.of(msg)))
                .isEqualTo(expected);
    }

    @Test
    void messageWithNullContentReturnsOverheadOnly() {
        var msg = new MessageEntry(
                LlmRole.TOOL, null, "call_1", null);
        assertThat(TokenEstimator.estimate(List.of(msg)))
                .isEqualTo(TokenEstimator.MESSAGE_OVERHEAD);
    }

    @Test
    void nullToolDefinitionListReturnsZero() {
        assertThat(TokenEstimator.estimateToolDefinitions(null))
                .isZero();
    }

    @Test
    void toolDefinitionEstimate() {
        var tool = new ToolDefinition(
                "get_weather",
                "Gets current weather",
                "{\"type\":\"object\",\"properties\":{}}");
        int expected = TokenEstimator.estimate("get_weather")
                + TokenEstimator.estimate("Gets current weather")
                + TokenEstimator.estimate(
                        "{\"type\":\"object\",\"properties\":{}}")
                + TokenEstimator.TOOL_OVERHEAD;
        assertThat(TokenEstimator.estimateToolDefinitions(List.of(tool)))
                .isEqualTo(expected);
    }

    @Test
    void largeStringDoesNotOverflow() {
        String large = "x".repeat(1_000_000);
        assertThat(TokenEstimator.estimate(large)).isEqualTo(250_000);
    }
}
