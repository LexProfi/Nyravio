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

import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public final class FollowUpOutputParser {

    static final int MAX_QUESTIONS = 3;
    static final int MAX_QUESTION_LENGTH = 100;
    static final String JSON_QUESTIONS_FIELD = "questions";

    private FollowUpOutputParser() {}

    static List<String> parse(String rawOutput, ObjectMapper objectMapper) {
        if (rawOutput == null || rawOutput.isBlank()) {
            return List.of();
        }

        String trimmed = stripMarkdownFences(rawOutput.strip());
        try {
            JsonNode root = objectMapper.readTree(trimmed);
            if (root != null) {
                if (root.has(JSON_QUESTIONS_FIELD)
                        && root.get(JSON_QUESTIONS_FIELD).isArray()) {
                    return extractQuestions(
                            root.get(JSON_QUESTIONS_FIELD));
                }
                if (root.isArray()) {
                    return extractQuestions(root);
                }
            }
        } catch (Exception ignored) {
        }

        return List.of();
    }

    private static String stripMarkdownFences(String text) {
        if (text.startsWith("```")) {
            int firstNewline = text.indexOf('\n');
            if (firstNewline < 0) {
                return text;
            }
            String inner = text.substring(firstNewline + 1);
            int closingFence = inner.lastIndexOf("```");
            if (closingFence >= 0) {
                inner = inner.substring(0, closingFence);
            }
            return inner.strip();
        }
        return text;
    }

    private static List<String> extractQuestions(JsonNode arrayNode) {
        List<String> questions = new ArrayList<>();
        for (JsonNode element : arrayNode) {
            if (questions.size() >= MAX_QUESTIONS) {
                break;
            }
            if (!element.isString()) {
                continue;
            }
            String text = element.asString();
            if (text == null || text.isBlank()) {
                continue;
            }
            text = text.strip();
            if (text.length() > MAX_QUESTION_LENGTH) {
                continue;
            }
            questions.add(text);
        }
        return List.copyOf(questions);
    }
}
