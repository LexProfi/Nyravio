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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public record BackgroundTaskConfig(
        boolean autoTitlingEnabled,
        String localTaskModel,
        String externalTaskModel,
        String titleGenerationPrompt,
        int syncTimeoutSeconds,
        int titleMaxOutputTokens,
        boolean followUpSuggestionsEnabled,
        String followUpGenerationPrompt,
        int followUpSuggestionMaxOutputTokens,
        boolean autocompleteEnabled,
        int autocompleteMaxInputLength,
        String emojiGenerationPrompt,
        String autocompleteGenerationPrompt,
        String imagePromptGenerationPrompt,
        String voiceModePromptOverride,
        int autocompleteMaxOutputTokens,
        int defaultMaxOutputTokens
) {

    private static final Logger log =
            LoggerFactory.getLogger(BackgroundTaskConfig.class);

    static final String CONFIG_KEY = "background-tasks";

    static final boolean DEFAULT_AUTO_TITLING_ENABLED = true;
    static final boolean DEFAULT_FOLLOW_UP_ENABLED = true;
    static final boolean DEFAULT_AUTOCOMPLETE_ENABLED = false;
    static final int DEFAULT_SYNC_TIMEOUT_SECONDS = 5;
    static final int DEFAULT_TITLE_MAX_TOKENS = 100;
    static final int DEFAULT_FOLLOW_UP_MAX_TOKENS = 200;
    static final int DEFAULT_AUTOCOMPLETE_MAX_INPUT_LENGTH = -1;
    static final int DEFAULT_AUTOCOMPLETE_MAX_TOKENS = 500;
    static final int DEFAULT_MAX_OUTPUT_TOKENS = 200;

    static final String DEFAULT_TITLE_PROMPT = """
            Return only JSON {"title":"..."} with a 3 to 5 word title in the user's language.
            Name the specific goal or topic, ignoring greetings when a task is present.
            Use natural sentence case. Preserve names, acronyms and technical identifiers.
            Omit emoji, quotation marks within the title and final punctuation.""";

    static final String DEFAULT_FOLLOW_UP_PROMPT = """
            Return only JSON {"questions":["..."]} with 1 to 3 distinct follow-up questions.
            Write from the user's perspective in their language, under 10 words each.
            Preserve names and identifiers. Focus on unresolved choices, next steps or checks
            grounded in this exchange. Skip generic offers and questions about the conversation itself.""";

    static final String DEFAULT_EMOJI_PROMPT = """
            Return exactly one common emoji matching the message's tone or topic.
            Choose a neutral emoji if uncertain. Include no other text or whitespace.""";

    static final String DEFAULT_AUTOCOMPLETE_PROMPT = """
            Continue the user's unfinished message in their language, tone and style.
            Return only the missing text, at most two sentences. Preserve identifiers.
            Do not repeat the input, answer it, add greetings or sign-offs, or invent commitments.
            Return nothing for a complete thought.""";

    static final String DEFAULT_IMAGE_PROMPT_PROMPT = """
            Return one plain image prompt under 200 words without quotes, markup, negative prompts
            or technical parameters. Preserve the subject, exclusions, exact lettering and layout.
            Fill unspecified details with concrete choices of style, composition, lighting and mood.""";

    static final String FIELD_AUTO_TITLING_ENABLED = "autoTitlingEnabled";
    static final String FIELD_LOCAL_TASK_MODEL = "localTaskModel";
    static final String FIELD_EXTERNAL_TASK_MODEL = "externalTaskModel";
    static final String FIELD_TITLE_GENERATION_PROMPT = "titleGenerationPrompt";
    static final String FIELD_SYNC_TIMEOUT_SECONDS = "syncTimeoutSeconds";
    static final String FIELD_TITLE_MAX_OUTPUT_TOKENS = "titleMaxOutputTokens";
    static final String FIELD_FOLLOW_UP_ENABLED = "followUpSuggestionsEnabled";
    static final String FIELD_FOLLOW_UP_GENERATION_PROMPT =
            "followUpGenerationPrompt";
    static final String FIELD_FOLLOW_UP_MAX_OUTPUT_TOKENS =
            "followUpSuggestionMaxOutputTokens";
    static final String FIELD_AUTOCOMPLETE_ENABLED = "autocompleteEnabled";
    static final String FIELD_AUTOCOMPLETE_MAX_INPUT_LENGTH =
            "autocompleteMaxInputLength";
    static final String FIELD_EMOJI_GENERATION_PROMPT = "emojiGenerationPrompt";
    static final String FIELD_AUTOCOMPLETE_GENERATION_PROMPT =
            "autocompleteGenerationPrompt";
    static final String FIELD_IMAGE_PROMPT_GENERATION_PROMPT =
            "imagePromptGenerationPrompt";
    static final String FIELD_VOICE_MODE_PROMPT_OVERRIDE =
            "voiceModePromptOverride";
    static final String FIELD_AUTOCOMPLETE_MAX_OUTPUT_TOKENS =
            "autocompleteMaxOutputTokens";
    static final String FIELD_DEFAULT_MAX_OUTPUT_TOKENS =
            "defaultMaxOutputTokens";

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
                            DEFAULT_TITLE_MAX_TOKENS),
                    booleanOr(config, FIELD_FOLLOW_UP_ENABLED,
                            DEFAULT_FOLLOW_UP_ENABLED),
                    textOr(config, FIELD_FOLLOW_UP_GENERATION_PROMPT,
                            DEFAULT_FOLLOW_UP_PROMPT),
                    intOr(config, FIELD_FOLLOW_UP_MAX_OUTPUT_TOKENS,
                            DEFAULT_FOLLOW_UP_MAX_TOKENS),
                    booleanOr(config, FIELD_AUTOCOMPLETE_ENABLED,
                            DEFAULT_AUTOCOMPLETE_ENABLED),
                    intOrAllowNegative(config,
                            FIELD_AUTOCOMPLETE_MAX_INPUT_LENGTH,
                            DEFAULT_AUTOCOMPLETE_MAX_INPUT_LENGTH),
                    textOr(config, FIELD_EMOJI_GENERATION_PROMPT,
                            DEFAULT_EMOJI_PROMPT),
                    textOr(config, FIELD_AUTOCOMPLETE_GENERATION_PROMPT,
                            DEFAULT_AUTOCOMPLETE_PROMPT),
                    textOr(config, FIELD_IMAGE_PROMPT_GENERATION_PROMPT,
                            DEFAULT_IMAGE_PROMPT_PROMPT),
                    textOrNull(config, FIELD_VOICE_MODE_PROMPT_OVERRIDE),
                    intOr(config, FIELD_AUTOCOMPLETE_MAX_OUTPUT_TOKENS,
                            DEFAULT_AUTOCOMPLETE_MAX_TOKENS),
                    intOr(config, FIELD_DEFAULT_MAX_OUTPUT_TOKENS,
                            DEFAULT_MAX_OUTPUT_TOKENS));
        } catch (Exception e) {
            log.warn("Failed to resolve background task config, "
                    + "using defaults: {}", e.getMessage());
            return defaults();
        }
    }

    public static BackgroundTaskConfig defaults() {
        return new BackgroundTaskConfig(
                DEFAULT_AUTO_TITLING_ENABLED,
                null,
                null,
                DEFAULT_TITLE_PROMPT,
                DEFAULT_SYNC_TIMEOUT_SECONDS,
                DEFAULT_TITLE_MAX_TOKENS,
                DEFAULT_FOLLOW_UP_ENABLED,
                DEFAULT_FOLLOW_UP_PROMPT,
                DEFAULT_FOLLOW_UP_MAX_TOKENS,
                DEFAULT_AUTOCOMPLETE_ENABLED,
                DEFAULT_AUTOCOMPLETE_MAX_INPUT_LENGTH,
                DEFAULT_EMOJI_PROMPT,
                DEFAULT_AUTOCOMPLETE_PROMPT,
                DEFAULT_IMAGE_PROMPT_PROMPT,
                null,
                DEFAULT_AUTOCOMPLETE_MAX_TOKENS,
                DEFAULT_MAX_OUTPUT_TOKENS);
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

    private static int intOrAllowNegative(JsonNode node, String field,
                                           int defaultValue) {
        JsonNode child = node.get(field);
        if (child != null && child.isNumber()) {
            return child.intValue();
        }
        return defaultValue;
    }
}
