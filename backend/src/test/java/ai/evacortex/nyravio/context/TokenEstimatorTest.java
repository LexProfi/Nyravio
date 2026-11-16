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
import ai.evacortex.nyravio.llm.ProviderType;
import ai.evacortex.nyravio.llm.ToolDefinition;
import java.util.List;
import org.junit.jupiter.api.Nested;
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
    void fourCharStringEstimate() {
        // ceil(ceil(4 / 3.0) * 1.05) = ceil(2 * 1.05) = 3
        assertThat(TokenEstimator.estimate("abcd")).isEqualTo(3);
    }

    @Test
    void fiveCharStringEstimate() {
        // ceil(ceil(5 / 3.0) * 1.05) = ceil(2 * 1.05) = 3
        assertThat(TokenEstimator.estimate("abcde")).isEqualTo(3);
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
        // ceil(ceil(1_000_000 / 3.0) * 1.05) = ceil(333_334 * 1.05) = 350_001
        assertThat(TokenEstimator.estimate(large)).isEqualTo(350_001);
    }

    @Nested
    class ProviderSpecificEstimation {

        @Test
        void anthropicUsesHigherCharsPerToken() {
            String text = "a]".repeat(100); // 200 chars
            int defaultTokens = TokenEstimator.estimate(text);
            int anthropicTokens = TokenEstimator.estimate(text, ProviderType.ANTHROPIC);
            // Anthropic ratio 3.5 > default 3.0, so fewer tokens
            assertThat(anthropicTokens).isLessThan(defaultTokens);
        }

        @Test
        void googleUsesHighestCharsPerToken() {
            String text = "x".repeat(300);
            int googleTokens = TokenEstimator.estimate(text, ProviderType.GOOGLE);
            int openaiTokens = TokenEstimator.estimate(text, ProviderType.OPENAI_COMPATIBLE);
            // Google ratio 3.7 > OpenAI 3.3, so fewer tokens
            assertThat(googleTokens).isLessThan(openaiTokens);
        }

        @Test
        void localUsesDefaultRatio() {
            String text = "x".repeat(100);
            int localTokens = TokenEstimator.estimate(text, ProviderType.LOCAL);
            int defaultTokens = TokenEstimator.estimate(text);
            // Both use 3.0 chars-per-token
            assertThat(localTokens).isEqualTo(defaultTokens);
        }

        @Test
        void nullProviderUsesDefault() {
            String text = "x".repeat(100);
            assertThat(TokenEstimator.estimate(text, null))
                    .isEqualTo(TokenEstimator.estimate(text));
        }
    }

    @Nested
    class ContentAwareEstimation {

        @Test
        void russianTextEstimatesMoreTokens() {
            // Cyrillic text should produce more tokens than same-length English.
            String russian = "Привет мир, это тестовое сообщение на русском языке.";
            String english = "Hello world, this is a test message in English language.";
            int russianTokens = TokenEstimator.estimate(russian);
            int englishTokens = TokenEstimator.estimate(english);
            // Russian text needs more tokens for the same semantic content.
            assertThat(russianTokens).isGreaterThan(englishTokens);
        }

        @Test
        void chineseTextEstimatesMoreTokens() {
            String chinese = "你好世界这是一条测试消息用中文写的";
            String english = "Hello world test message in English";
            // Similar char length but CJK should estimate more tokens.
            int chineseTokens = TokenEstimator.estimate(chinese);
            int englishTokens = TokenEstimator.estimate(english);
            assertThat(chineseTokens).isGreaterThan(englishTokens);
        }

        @Test
        void codeTextEstimatesMoreTokens() {
            String code = "if (x == 0) { return []; } else { a = b[i]; }";
            String prose = "The quick brown fox jumps over the lazy dog now";
            int codeTokens = TokenEstimator.estimate(code);
            int proseTokens = TokenEstimator.estimate(prose);
            // Code with many brackets/symbols should estimate more tokens.
            assertThat(codeTokens).isGreaterThan(proseTokens);
        }

        @Test
        void englishProseContentFactorIsOne() {
            // Pure ASCII prose should have factor 1.0.
            double factor = TokenEstimator.detectContentFactor(
                    "The quick brown fox jumps over the lazy dog");
            assertThat(factor).isEqualTo(1.0);
        }

        @Test
        void dominantCyrillicReducesFactor() {
            // Mostly Cyrillic text should get a factor < 1.0.
            double factor = TokenEstimator.detectContentFactor(
                    "Это полностью русский текст без единого слова на английском");
            assertThat(factor).isLessThan(1.0);
        }

        @Test
        void dominantCjkReducesFactor() {
            double factor = TokenEstimator.detectContentFactor(
                    "你好世界这是一条完全用中文写的测试消息");
            assertThat(factor).isLessThan(1.0);
        }

        @Test
        void emptyStringContentFactorIsOne() {
            assertThat(TokenEstimator.detectContentFactor("")).isEqualTo(1.0);
        }
    }

    @Nested
    class DetectProvider {

        @Test
        void detectsClaude() {
            assertThat(TokenEstimator.detectProvider("claude-3-opus"))
                    .isEqualTo(ProviderType.ANTHROPIC);
            assertThat(TokenEstimator.detectProvider("Claude-3.5-Sonnet"))
                    .isEqualTo(ProviderType.ANTHROPIC);
        }

        @Test
        void detectsGpt() {
            assertThat(TokenEstimator.detectProvider("gpt-4o"))
                    .isEqualTo(ProviderType.OPENAI_COMPATIBLE);
            assertThat(TokenEstimator.detectProvider("o3-mini"))
                    .isEqualTo(ProviderType.OPENAI_COMPATIBLE);
            assertThat(TokenEstimator.detectProvider("o4-mini"))
                    .isEqualTo(ProviderType.OPENAI_COMPATIBLE);
        }

        @Test
        void detectsGemini() {
            assertThat(TokenEstimator.detectProvider("gemini-2.0-flash"))
                    .isEqualTo(ProviderType.GOOGLE);
            assertThat(TokenEstimator.detectProvider("models/gemini-pro"))
                    .isEqualTo(ProviderType.GOOGLE);
        }

        @Test
        void detectsLocal() {
            assertThat(TokenEstimator.detectProvider("llama-3.1-70b"))
                    .isEqualTo(ProviderType.LOCAL);
            assertThat(TokenEstimator.detectProvider("mistral-large"))
                    .isEqualTo(ProviderType.LOCAL);
            assertThat(TokenEstimator.detectProvider("qwen2-72b"))
                    .isEqualTo(ProviderType.LOCAL);
        }

        @Test
        void returnsNullForUnknown() {
            assertThat(TokenEstimator.detectProvider("some-custom-model"))
                    .isNull();
        }

        @Test
        void returnsNullForNullInput() {
            assertThat(TokenEstimator.detectProvider(null)).isNull();
        }
    }
}
