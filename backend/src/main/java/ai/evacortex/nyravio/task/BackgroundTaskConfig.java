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

import ai.evacortex.nyravio.admin.AdminConfigService;
import java.util.Optional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public record BackgroundTaskConfig(
        boolean autoTitlingEnabled,
        String localTaskModel,
        String externalTaskModel,
        String titleGenerationPrompt,
        int syncTimeoutSeconds,
        int titleMaxOutputTokens
) {

    static final String CONFIG_KEY = "background-tasks";

    static final boolean DEFAULT_AUTO_TITLING_ENABLED = true;
    static final int DEFAULT_SYNC_TIMEOUT_SECONDS = 5;
    static final int DEFAULT_TITLE_MAX_TOKENS = 100;

    static final String DEFAULT_TITLE_PROMPT = """
            You generate short conversation titles.

            Rules:
            - Output valid JSON: {"title": "Your Title Here"}
            - Title must be 3 to 5 words
            - No emoji
            - No quotes in the title text
            - No ending punctuation
            - Capitalize only the first letter of the title
            - Use the same language as the conversation
            - Capture the main topic, not a summary""";

    static final String FIELD_AUTO_TITLING_ENABLED = "autoTitlingEnabled";
    static final String FIELD_LOCAL_TASK_MODEL = "localTaskModel";
    static final String FIELD_EXTERNAL_TASK_MODEL = "externalTaskModel";
    static final String FIELD_TITLE_GENERATION_PROMPT = "titleGenerationPrompt";
    static final String FIELD_SYNC_TIMEOUT_SECONDS = "syncTimeoutSeconds";
    static final String FIELD_TITLE_MAX_OUTPUT_TOKENS = "titleMaxOutputTokens";

    static BackgroundTaskConfig resolve(AdminConfigService adminConfigService,
                                        ObjectMapper objectMapper) {
        try {
            Optional<JsonNode> configOpt = adminConfigService.read(CONFIG_KEY);
            if (configOpt.isEmpty()) {
                return defaults();
            }
            JsonNode config = configOpt.get();
            return new BackgroundTaskConfig(
                    booleanOr(config, FIELD_AUTO_TITLING_ENABLED,
                            DEFAULT_AUTO_TITLING_ENABLED),
                    textOrNull(config, FIELD_LOCAL_TASK_MODEL),
                    textOrNull(config, FIELD_EXTERNAL_TASK_MODEL),
                    textOr(config, FIELD_TITLE_GENERATION_PROMPT,
                            DEFAULT_TITLE_PROMPT),
                    intOr(config, FIELD_SYNC_TIMEOUT_SECONDS,
                            DEFAULT_SYNC_TIMEOUT_SECONDS),
                    intOr(config, FIELD_TITLE_MAX_OUTPUT_TOKENS,
                            DEFAULT_TITLE_MAX_TOKENS));
        } catch (Exception e) {
            return defaults();
        }
    }

    static BackgroundTaskConfig defaults() {
        return new BackgroundTaskConfig(
                DEFAULT_AUTO_TITLING_ENABLED,
                null,
                null,
                DEFAULT_TITLE_PROMPT,
                DEFAULT_SYNC_TIMEOUT_SECONDS,
                DEFAULT_TITLE_MAX_TOKENS);
    }

    private static boolean booleanOr(JsonNode node, String field,
                                     boolean defaultValue) {
        JsonNode child = node.get(field);
        if (child != null && child.isBoolean()) {
            return child.booleanValue();
        }
        return defaultValue;
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode child = node.get(field);
        if (child != null && child.isString()) {
            String value = child.asString();
            return (value != null && !value.isBlank()) ? value : null;
        }
        return null;
    }

    private static String textOr(JsonNode node, String field,
                                 String defaultValue) {
        String value = textOrNull(node, field);
        return value != null ? value : defaultValue;
    }

    private static int intOr(JsonNode node, String field, int defaultValue) {
        JsonNode child = node.get(field);
        if (child != null && child.isNumber()) {
            int value = child.intValue();
            return value > 0 ? value : defaultValue;
        }
        return defaultValue;
    }
}
