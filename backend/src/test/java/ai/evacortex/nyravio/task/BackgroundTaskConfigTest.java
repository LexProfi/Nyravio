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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.admin.AdminConfigService;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@ExtendWith(MockitoExtension.class)
class BackgroundTaskConfigTest {

    @Mock
    private AdminConfigService adminConfigService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void defaultsWhenNoAdminConfig() {
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.empty());

        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config.autoTitlingEnabled())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_AUTO_TITLING_ENABLED);
        assertThat(config.localTaskModel()).isNull();
        assertThat(config.externalTaskModel()).isNull();
        assertThat(config.titleGenerationPrompt())
                .contains("natural sentence case","acronyms").isEqualTo(BackgroundTaskConfig.DEFAULT_TITLE_PROMPT);
        assertThat(config.syncTimeoutSeconds())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_SYNC_TIMEOUT_SECONDS);
        assertThat(config.titleMaxOutputTokens())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_TITLE_MAX_TOKENS);
    }

    @Test
    void partialOverrideMergesWithDefaults() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(BackgroundTaskConfig.FIELD_AUTO_TITLING_ENABLED, false);
        node.put(BackgroundTaskConfig.FIELD_LOCAL_TASK_MODEL, "llama-3.2");
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config.autoTitlingEnabled()).isFalse();
        assertThat(config.localTaskModel()).isEqualTo("llama-3.2");
        assertThat(config.externalTaskModel()).isNull();
        assertThat(config.titleGenerationPrompt())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_TITLE_PROMPT);
        assertThat(config.syncTimeoutSeconds())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_SYNC_TIMEOUT_SECONDS);
        assertThat(config.titleMaxOutputTokens())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_TITLE_MAX_TOKENS);
    }

    @Test
    void fullOverride() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(BackgroundTaskConfig.FIELD_AUTO_TITLING_ENABLED, false);
        node.put(BackgroundTaskConfig.FIELD_LOCAL_TASK_MODEL, "llama-3.2");
        node.put(BackgroundTaskConfig.FIELD_EXTERNAL_TASK_MODEL, "gpt-4o-mini");
        node.put(BackgroundTaskConfig.FIELD_TITLE_GENERATION_PROMPT, "Custom prompt");
        node.put(BackgroundTaskConfig.FIELD_SYNC_TIMEOUT_SECONDS, 10);
        node.put(BackgroundTaskConfig.FIELD_TITLE_MAX_OUTPUT_TOKENS, 200);
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config.autoTitlingEnabled()).isFalse();
        assertThat(config.localTaskModel()).isEqualTo("llama-3.2");
        assertThat(config.externalTaskModel()).isEqualTo("gpt-4o-mini");
        assertThat(config.titleGenerationPrompt()).isEqualTo("Custom prompt");
        assertThat(config.syncTimeoutSeconds()).isEqualTo(10);
        assertThat(config.titleMaxOutputTokens()).isEqualTo(200);
    }

    @Test
    void emptyConfigObjectReturnsDefaults() {
        ObjectNode node = objectMapper.createObjectNode();
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config).isEqualTo(BackgroundTaskConfig.defaults());
    }

    @Test
    void nullJsonValuesKeepDefaults() {
        ObjectNode node = objectMapper.createObjectNode();
        node.putNull(BackgroundTaskConfig.FIELD_LOCAL_TASK_MODEL);
        node.putNull(BackgroundTaskConfig.FIELD_EXTERNAL_TASK_MODEL);
        node.putNull(BackgroundTaskConfig.FIELD_TITLE_GENERATION_PROMPT);
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config.localTaskModel()).isNull();
        assertThat(config.externalTaskModel()).isNull();
        assertThat(config.titleGenerationPrompt())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_TITLE_PROMPT);
    }

    @Test
    void blankStringValuesReturnNull() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(BackgroundTaskConfig.FIELD_LOCAL_TASK_MODEL, "   ");
        node.put(BackgroundTaskConfig.FIELD_EXTERNAL_TASK_MODEL, "");
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config.localTaskModel()).isNull();
        assertThat(config.externalTaskModel()).isNull();
    }

    @Test
    void negativeIntegerValuesKeepDefaults() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(BackgroundTaskConfig.FIELD_SYNC_TIMEOUT_SECONDS, -1);
        node.put(BackgroundTaskConfig.FIELD_TITLE_MAX_OUTPUT_TOKENS, 0);
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config.syncTimeoutSeconds())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_SYNC_TIMEOUT_SECONDS);
        assertThat(config.titleMaxOutputTokens())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_TITLE_MAX_TOKENS);
    }

    @Test
    void readExceptionReturnsDefaults() {
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenThrow(new RuntimeException("DB unavailable"));

        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config).isEqualTo(BackgroundTaskConfig.defaults());
    }

    @Test
    void defaultsFollowUpFieldsWhenAbsent() {
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.empty());

        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config.followUpSuggestionsEnabled())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_FOLLOW_UP_ENABLED);
        assertThat(config.followUpGenerationPrompt())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_FOLLOW_UP_PROMPT);
        assertThat(config.followUpSuggestionMaxOutputTokens())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_FOLLOW_UP_MAX_TOKENS);
    }

    @Test
    void resolvesFollowUpFieldsFromAdminConfig() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(BackgroundTaskConfig.FIELD_FOLLOW_UP_ENABLED, false);
        node.put(BackgroundTaskConfig.FIELD_FOLLOW_UP_GENERATION_PROMPT,
                "Custom follow-up prompt");
        node.put(BackgroundTaskConfig.FIELD_FOLLOW_UP_MAX_OUTPUT_TOKENS, 300);
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config.followUpSuggestionsEnabled()).isFalse();
        assertThat(config.followUpGenerationPrompt())
                .isEqualTo("Custom follow-up prompt");
        assertThat(config.followUpSuggestionMaxOutputTokens())
                .isEqualTo(300);
    }

    @Test
    void defaultsNewFieldsWhenAbsent() {
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.empty());

        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config.autocompleteEnabled())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_AUTOCOMPLETE_ENABLED);
        assertThat(config.autocompleteMaxInputLength())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_AUTOCOMPLETE_MAX_INPUT_LENGTH);
        assertThat(config.emojiGenerationPrompt())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_EMOJI_PROMPT);
        assertThat(config.autocompleteGenerationPrompt())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_AUTOCOMPLETE_PROMPT);
        assertThat(config.imagePromptGenerationPrompt())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_IMAGE_PROMPT_PROMPT);
        assertThat(config.voiceModePromptOverride()).isNull();
        assertThat(config.autocompleteMaxOutputTokens())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_AUTOCOMPLETE_MAX_TOKENS);
        assertThat(config.defaultMaxOutputTokens())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_MAX_OUTPUT_TOKENS);
    }

    @Test
    void autocompleteDisabledByDefault() {
        BackgroundTaskConfig config = BackgroundTaskConfig.defaults();
        assertThat(config.autocompleteEnabled()).isFalse();
    }

    @Test
    void voiceModePromptOverrideNullByDefault() {
        BackgroundTaskConfig config = BackgroundTaskConfig.defaults();
        assertThat(config.voiceModePromptOverride()).isNull();
    }

    @Test
    void resolvesAutocompleteFieldsFromAdminConfig() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(BackgroundTaskConfig.FIELD_AUTOCOMPLETE_ENABLED, true);
        node.put(BackgroundTaskConfig.FIELD_AUTOCOMPLETE_MAX_INPUT_LENGTH, 500);
        node.put(BackgroundTaskConfig.FIELD_AUTOCOMPLETE_GENERATION_PROMPT,
                "Custom autocomplete prompt");
        node.put(BackgroundTaskConfig.FIELD_AUTOCOMPLETE_MAX_OUTPUT_TOKENS, 800);
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config.autocompleteEnabled()).isTrue();
        assertThat(config.autocompleteMaxInputLength()).isEqualTo(500);
        assertThat(config.autocompleteGenerationPrompt())
                .isEqualTo("Custom autocomplete prompt");
        assertThat(config.autocompleteMaxOutputTokens()).isEqualTo(800);
    }

    @Test
    void autocompleteMaxInputLengthNegativeOneAllowed() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(BackgroundTaskConfig.FIELD_AUTOCOMPLETE_MAX_INPUT_LENGTH, -1);
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config.autocompleteMaxInputLength()).isEqualTo(-1);
    }

    @Test
    void autocompleteMaxInputLengthZeroAllowed() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(BackgroundTaskConfig.FIELD_AUTOCOMPLETE_MAX_INPUT_LENGTH, 0);
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config.autocompleteMaxInputLength()).isEqualTo(0);
    }

    @Test
    void voiceModePromptOverrideSetFromConfig() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(BackgroundTaskConfig.FIELD_VOICE_MODE_PROMPT_OVERRIDE,
                "You are a voice assistant");
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config.voiceModePromptOverride())
                .isEqualTo("You are a voice assistant");
    }

    @Test
    void voiceModePromptOverrideBlankBecomesNull() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(BackgroundTaskConfig.FIELD_VOICE_MODE_PROMPT_OVERRIDE, "   ");
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config.voiceModePromptOverride()).isNull();
    }

    @Test
    void defaultMaxOutputTokensResolves() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(BackgroundTaskConfig.FIELD_DEFAULT_MAX_OUTPUT_TOKENS, 300);
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config.defaultMaxOutputTokens()).isEqualTo(300);
    }

    @Test
    void resolvesEmojiAndImagePromptFromConfig() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(BackgroundTaskConfig.FIELD_EMOJI_GENERATION_PROMPT,
                "Custom emoji prompt");
        node.put(BackgroundTaskConfig.FIELD_IMAGE_PROMPT_GENERATION_PROMPT,
                "Custom image prompt");
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config.emojiGenerationPrompt())
                .isEqualTo("Custom emoji prompt");
        assertThat(config.imagePromptGenerationPrompt())
                .isEqualTo("Custom image prompt");
    }

    @Test
    void wrongTypedValuesKeepDefaults() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(BackgroundTaskConfig.FIELD_AUTO_TITLING_ENABLED, "not-a-boolean");
        node.put(BackgroundTaskConfig.FIELD_SYNC_TIMEOUT_SECONDS, "not-a-number");
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config.autoTitlingEnabled())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_AUTO_TITLING_ENABLED);
        assertThat(config.syncTimeoutSeconds())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_SYNC_TIMEOUT_SECONDS);
    }
}
