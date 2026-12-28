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

import java.util.Locale;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public final class TitleOutputParser {

    static final int TITLE_MAX_LENGTH = 100;
    static final String JSON_TITLE_FIELD = "title";

    private static final Pattern EMOJI_PATTERN = Pattern.compile(
            "[\\x{1F600}-\\x{1F64F}"
                    + "\\x{1F300}-\\x{1F5FF}"
                    + "\\x{1F680}-\\x{1F6FF}"
                    + "\\x{1F1E0}-\\x{1F1FF}"
                    + "\\x{2600}-\\x{27BF}"
                    + "\\x{2300}-\\x{23FF}"
                    + "\\x{FE00}-\\x{FE0F}"
                    + "\\x{200D}"
                    + "\\x{20E3}"
                    + "\\x{E0020}-\\x{E007F}]+");

    private static final Pattern TRAILING_PUNCTUATION = Pattern.compile(
            "[.!?;:,]+$");

    private TitleOutputParser() {}

    static String parse(String raw, ObjectMapper mapper) {
        if (raw == null || raw.isBlank()) return null;
        String text = raw.strip();
        if (text.startsWith("{")) text = tryExtractFromJson(text, mapper);
        if (text == null || text.startsWith("[") || text.contains("```")
                || text.contains("<") || text.contains(">") || text.lines().count() != 1
                || text.codePoints().anyMatch(Character::isISOControl)) return null;
        return cleanAndValidate(text);
    }

    private static String tryExtractFromJson(String text, ObjectMapper objectMapper) {
        try {
            JsonNode root = objectMapper.readTree(text);
            if (root != null && root.has(JSON_TITLE_FIELD)) {
                JsonNode titleNode = root.get(JSON_TITLE_FIELD);
                if (titleNode.isString()) {
                    return titleNode.asString();
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static String cleanAndValidate(String text) {
        String cleaned = stripSurroundingQuotes(text);
        cleaned = EMOJI_PATTERN.matcher(cleaned).replaceAll("");
        cleaned = TRAILING_PUNCTUATION.matcher(cleaned).replaceAll("");
        cleaned = cleaned.strip();

        if (cleaned.isEmpty()) {
            return null;
        }

        cleaned = capitalizeFirst(cleaned);

        if (cleaned.codePointCount(0, cleaned.length()) > TITLE_MAX_LENGTH) {
            cleaned = cleaned.substring(0, cleaned.offsetByCodePoints(0, TITLE_MAX_LENGTH));
        }

        return cleaned;
    }

    private static String stripSurroundingQuotes(String text) {
        return OutputParserUtils.stripSurroundingQuotes(text);
    }

    private static String capitalizeFirst(String text) {
        if (text.isEmpty()) {
            return text;
        }
        return text.substring(0, 1).toUpperCase(Locale.ROOT)
                + text.substring(1);
    }
}
