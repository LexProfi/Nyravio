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

import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.ProviderType;
import ai.evacortex.nyravio.llm.RichToolContent;
import ai.evacortex.nyravio.llm.RichToolOutput;
import ai.evacortex.nyravio.llm.ToolDefinition;
import java.util.List;
import java.util.Locale;

/**
 * Heuristic token count estimator with content-aware and provider-specific
 * adjustments.
 *
 * <p>CJK/Cyrillic text and code typically produce more tokens per character
 * than English prose. The estimator samples the content to detect dominant
 * script and applies a tighter chars-per-token ratio when needed.
 *
 * <p>Safety margin ensures estimates lean conservative (over-count),
 * preventing context-window overflows.
 */
public final class TokenEstimator {

    static final int MESSAGE_OVERHEAD = 4;
    static final int TOOL_OVERHEAD = 8;
    static final double SAFETY_MARGIN = 1.05;

    // Provider-specific English-prose chars-per-token ratios.
    static final double CHARS_PER_TOKEN_OPENAI = 3.3;
    static final double CHARS_PER_TOKEN_ANTHROPIC = 3.5;
    static final double CHARS_PER_TOKEN_GOOGLE = 3.7;
    static final double CHARS_PER_TOKEN_LOCAL = 3.0;
    static final double CHARS_PER_TOKEN_DEFAULT = 3.0;

    // Adjustment factors for non-English content.
    // CJK characters are typically 1-2 tokens each (not 1 char = 0.3 tokens).
    static final double CJK_RATIO_FACTOR = 0.45;
    // Cyrillic (Russian etc.) is ~1.5-2 chars per token.
    static final double CYRILLIC_RATIO_FACTOR = 0.6;
    // Code has more special tokens, shorter words.
    static final double CODE_RATIO_FACTOR = 0.75;

    // Fraction of text sampled for script detection (first + last portions).
    private static final int SAMPLE_SIZE = 200;

    private TokenEstimator() {}

    public static int estimate(CharSequence text) {
        return estimate(text, null);
    }

    public static int estimate(CharSequence text, ProviderType provider) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        double ratio = charsPerToken(provider);
        double contentFactor = detectContentFactor(text);
        double effectiveRatio = ratio * contentFactor;
        int base = (int) Math.ceil(text.length() / effectiveRatio);
        return (int) Math.ceil(base * SAFETY_MARGIN);
    }

    public static int estimateMessage(MessageEntry msg) {
        return estimateMessage(msg, null);
    }

    public static int estimateMessage(MessageEntry msg,
                                      ProviderType provider) {
        if (msg == null) {
            return MESSAGE_OVERHEAD;
        }
        int tokens = estimate(msg.content(), provider) + MESSAGE_OVERHEAD;
        if (msg.toolCalls() != null) {
            tokens += estimate(msg.toolCalls(), provider);
        }
        if (msg.richToolContent() != null) {
            tokens += estimateRichToolOutput(
                    msg.richToolContent(), provider);
        }
        return tokens;
    }

    static int estimateRichToolOutput(RichToolOutput rich,
                                      ProviderType provider) {
        int tokens = 0;
        if (rich.content() != null) {
            for (RichToolContent item : rich.content()) {
                if (item.text() != null) {
                    tokens += estimate(item.text(), provider);
                }
                if (item.raw() != null) {
                    tokens += estimate(item.raw().toString(), provider);
                }
            }
        }
        if (rich.structuredContent() != null) {
            tokens += estimate(
                    rich.structuredContent().toString(), provider);
        }
        return tokens;
    }

    public static int estimate(List<MessageEntry> messages) {
        return estimate(messages, null);
    }

    public static int estimate(List<MessageEntry> messages,
                               ProviderType provider) {
        if (messages == null || messages.isEmpty()) {
            return 0;
        }
        int total = 0;
        for (MessageEntry msg : messages) {
            total += estimateMessage(msg, provider);
        }
        return total;
    }

    public static int estimateToolDefinition(ToolDefinition tool) {
        return estimate(tool.name())
                + estimate(tool.description())
                + estimate(tool.parametersSchema())
                + TOOL_OVERHEAD;
    }

    public static int estimateToolDefinitions(
            List<ToolDefinition> tools) {
        if (tools == null || tools.isEmpty()) {
            return 0;
        }
        int total = 0;
        for (ToolDefinition tool : tools) {
            total += estimateToolDefinition(tool);
        }
        return total;
    }

    /**
     * Detects the dominant content type and returns a ratio adjustment factor.
     * Values &lt; 1.0 mean more tokens per character than English prose.
     */
    static double detectContentFactor(CharSequence text) {
        int len = text.length();
        if (len == 0) {
            return 1.0;
        }

        // Sample start and end for efficiency on large texts.
        int sampleLen = Math.min(len, SAMPLE_SIZE);
        int cjk = 0, cyrillic = 0, code = 0, total = 0;

        for (int i = 0; i < sampleLen; i++) {
            char c = text.charAt(i);
            total++;
            if (isCjk(c)) {
                cjk++;
            } else if (isCyrillic(c)) {
                cyrillic++;
            } else if (isCodeIndicator(c)) {
                code++;
            }
        }
        // Also sample from the end if text is longer than sample.
        if (len > SAMPLE_SIZE * 2) {
            for (int i = len - sampleLen; i < len; i++) {
                char c = text.charAt(i);
                total++;
                if (isCjk(c)) {
                    cjk++;
                } else if (isCyrillic(c)) {
                    cyrillic++;
                } else if (isCodeIndicator(c)) {
                    code++;
                }
            }
        }

        if (total == 0) {
            return 1.0;
        }

        double cjkFraction = (double) cjk / total;
        double cyrillicFraction = (double) cyrillic / total;
        double codeFraction = (double) code / total;

        // Weighted blend of factors based on content composition.
        // CJK-dominant text → strong adjustment; mixed → proportional.
        if (cjkFraction > 0.3) {
            return CJK_RATIO_FACTOR + (1.0 - CJK_RATIO_FACTOR) * (1.0 - cjkFraction);
        }
        if (cyrillicFraction > 0.3) {
            return CYRILLIC_RATIO_FACTOR + (1.0 - CYRILLIC_RATIO_FACTOR) * (1.0 - cyrillicFraction);
        }
        if (codeFraction > 0.15) {
            return CODE_RATIO_FACTOR + (1.0 - CODE_RATIO_FACTOR) * (1.0 - codeFraction);
        }

        return 1.0;
    }

    private static boolean isCjk(char c) {
        return (c >= 0x4E00 && c <= 0x9FFF)    // CJK Unified Ideographs
                || (c >= 0x3040 && c <= 0x309F)  // Hiragana
                || (c >= 0x30A0 && c <= 0x30FF)  // Katakana
                || (c >= 0xAC00 && c <= 0xD7AF)  // Hangul Syllables
                || (c >= 0x3400 && c <= 0x4DBF); // CJK Extension A
    }

    private static boolean isCyrillic(char c) {
        return (c >= 0x0400 && c <= 0x04FF)     // Cyrillic
                || (c >= 0x0500 && c <= 0x052F); // Cyrillic Supplement
    }

    private static boolean isCodeIndicator(char c) {
        return c == '{' || c == '}' || c == '(' || c == ')'
                || c == '[' || c == ']' || c == ';' || c == '='
                || c == '<' || c == '>';
    }

    static double charsPerToken(ProviderType provider) {
        if (provider == null) {
            return CHARS_PER_TOKEN_DEFAULT;
        }
        return switch (provider) {
            case OPENAI_COMPATIBLE -> CHARS_PER_TOKEN_OPENAI;
            case ANTHROPIC -> CHARS_PER_TOKEN_ANTHROPIC;
            case GOOGLE -> CHARS_PER_TOKEN_GOOGLE;
            case LOCAL -> CHARS_PER_TOKEN_LOCAL;
        };
    }

    public static ProviderType detectProvider(String modelName) {
        if (modelName == null) {
            return null;
        }
        String lower = modelName.toLowerCase(Locale.ROOT);
        if (lower.startsWith("claude") || lower.contains("anthropic")) {
            return ProviderType.ANTHROPIC;
        }
        if (lower.startsWith("gpt") || lower.startsWith("o1")
                || lower.startsWith("o3")
                || lower.startsWith("o4")) {
            return ProviderType.OPENAI_COMPATIBLE;
        }
        if (lower.startsWith("gemini") || lower.startsWith("models/")) {
            return ProviderType.GOOGLE;
        }
        if (lower.contains("llama") || lower.contains("mistral")
                || lower.contains("qwen") || lower.contains("phi")) {
            return ProviderType.LOCAL;
        }
        return null;
    }
}
