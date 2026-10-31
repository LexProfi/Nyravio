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
package ai.evacortex.nyravio.task;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class EmojiOutputParser {

    static final String FALLBACK_EMOJI = "\uD83D\uDC4D";

    private static final String EMOJI_BASE =
            "[\\x{1F600}-\\x{1F64F}"
                    + "\\x{1F300}-\\x{1F5FF}"
                    + "\\x{1F680}-\\x{1F6FF}"
                    + "\\x{1F1E0}-\\x{1F1FF}"
                    + "\\x{1F900}-\\x{1F9FF}"
                    + "\\x{1FA00}-\\x{1FA6F}"
                    + "\\x{1FA70}-\\x{1FAFF}"
                    + "\\x{2600}-\\x{27BF}"
                    + "\\x{2300}-\\x{23FF}"
                    + "\\x{2702}-\\x{27B0}"
                    + "\\x{FE00}-\\x{FE0F}"
                    + "\\x{200D}"
                    + "\\x{20E3}"
                    + "\\x{E0020}-\\x{E007F}"
                    + "\\x{2764}"
                    + "\\x{2B50}"
                    + "\\x{2B55}"
                    + "\\x{231A}-\\x{231B}"
                    + "\\x{25AA}-\\x{25AB}"
                    + "\\x{25B6}"
                    + "\\x{25FB}-\\x{25FE}"
                    + "\\x{2934}-\\x{2935}"
                    + "\\x{2B05}-\\x{2B07}]";

    private static final Pattern EMOJI_GRAPHEME = Pattern.compile(
            EMOJI_BASE + "("
                    + "[\\x{FE0F}\\x{FE0E}]"
                    + "|\\x{200D}" + EMOJI_BASE
                    + "|[\\x{1F3FB}-\\x{1F3FF}]"
                    + ")*");

    private EmojiOutputParser() {}

    static String parse(String rawOutput) {
        if (rawOutput == null || rawOutput.isBlank()) {
            return null;
        }

        String cleaned = rawOutput.strip();
        cleaned = stripSurroundingQuotes(cleaned);
        cleaned = cleaned.strip();

        if (cleaned.isEmpty()) {
            return null;
        }

        Matcher matcher = EMOJI_GRAPHEME.matcher(cleaned);
        if (matcher.find()) {
            return matcher.group();
        }

        return null;
    }

    private static String stripSurroundingQuotes(String text) {
        return OutputParserUtils.stripSurroundingQuotes(text);
    }
}
