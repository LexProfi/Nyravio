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
package ai.evacortex.nyravio.stt;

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
class SpeechToTextConfigTest {

    @Mock
    private AdminConfigService adminConfigService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    @Test
    void defaultsOnlyNewOfficialBindingsAndPreservesExplicitChoices() {
        var config = objectMapper.createObjectNode().put("providerConnectionId", "0")
                .put("whisperEndpoint", "https://api.openai.com/v1");
        when(adminConfigService.read(SpeechToTextConfig.CONFIG_KEY)).thenReturn(Optional.of(config));
        assertThat(SpeechToTextConfig.resolve(adminConfigService).whisperModel()).isEqualTo("gpt-transcribe");
        config.put("whisperEndpoint", "http://local:8080");
        assertThat(SpeechToTextConfig.resolve(adminConfigService).whisperModel()).isEmpty();
        config.put("whisperEndpoint", "https://api.openai.com").put("whisperModel", "whisper-1");
        assertThat(SpeechToTextConfig.resolve(adminConfigService).whisperModel()).isEqualTo("whisper-1");
    }

    @Test
    void defaultsWhenNoAdminConfig() {
        when(adminConfigService.read(SpeechToTextConfig.CONFIG_KEY))
                .thenReturn(Optional.empty());

        SpeechToTextConfig config = SpeechToTextConfig.resolve(
                adminConfigService);

        assertThat(config.enabled())
                .isEqualTo(SpeechToTextConfig.DEFAULT_ENABLED);
        assertThat(config.defaultProvider())
                .isEqualTo(SpeechToTextConfig.DEFAULT_PROVIDER);
        assertThat(config.defaultLanguage())
                .isEqualTo(SpeechToTextConfig.DEFAULT_LANGUAGE);
        assertThat(config.maxDurationSeconds())
                .isEqualTo(SpeechToTextConfig.DEFAULT_MAX_DURATION_SECONDS);
        assertThat(config.maxFileSizeMb())
                .isEqualTo(SpeechToTextConfig.DEFAULT_MAX_FILE_SIZE_MB);
        assertThat(config.allowedFormats())
                .isEqualTo(SpeechToTextConfig.DEFAULT_ALLOWED_FORMATS);
        assertThat(config.whisperModel())
                .isEqualTo(SpeechToTextConfig.DEFAULT_WHISPER_MODEL);
        assertThat(config.whisperEndpoint())
                .isEqualTo(SpeechToTextConfig.DEFAULT_WHISPER_ENDPOINT);
        assertThat(config.callTimeoutSeconds())
                .isEqualTo(SpeechToTextConfig.DEFAULT_CALL_TIMEOUT_SECONDS);
    }

    @Test
    void disabledByDefault() {
        SpeechToTextConfig config = SpeechToTextConfig.defaults();
        assertThat(config.enabled()).isFalse();
    }

    @Test
    void partialOverrideMergesWithDefaults() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("enabled", true);
        node.put("defaultLanguage", "ru");
        node.put("maxDurationSeconds", 120);

        when(adminConfigService.read(SpeechToTextConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        SpeechToTextConfig config = SpeechToTextConfig.resolve(
                adminConfigService);

        assertThat(config.enabled()).isTrue();
        assertThat(config.defaultLanguage()).isEqualTo("ru");
        assertThat(config.maxDurationSeconds()).isEqualTo(120);
        // Defaults preserved for unset fields
        assertThat(config.defaultProvider())
                .isEqualTo(SpeechToTextConfig.DEFAULT_PROVIDER);
        assertThat(config.maxFileSizeMb())
                .isEqualTo(SpeechToTextConfig.DEFAULT_MAX_FILE_SIZE_MB);
        assertThat(config.whisperModel())
                .isEqualTo(SpeechToTextConfig.DEFAULT_WHISPER_MODEL);
    }

    @Test
    void invalidIntegerFallsBackToDefault() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("maxDurationSeconds", -5);
        node.put("callTimeoutSeconds", 0);

        when(adminConfigService.read(SpeechToTextConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        SpeechToTextConfig config = SpeechToTextConfig.resolve(
                adminConfigService);

        assertThat(config.maxDurationSeconds())
                .isEqualTo(SpeechToTextConfig.DEFAULT_MAX_DURATION_SECONDS);
        assertThat(config.callTimeoutSeconds())
                .isEqualTo(SpeechToTextConfig.DEFAULT_CALL_TIMEOUT_SECONDS);
    }

    @Test
    void blankStringFallsBackToDefault() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("whisperModel", "  ");
        node.put("defaultProvider", "");

        when(adminConfigService.read(SpeechToTextConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        SpeechToTextConfig config = SpeechToTextConfig.resolve(
                adminConfigService);

        assertThat(config.whisperModel())
                .isEqualTo(SpeechToTextConfig.DEFAULT_WHISPER_MODEL);
        assertThat(config.defaultProvider())
                .isEqualTo(SpeechToTextConfig.DEFAULT_PROVIDER);
    }

    @Test
    void customWhisperEndpointPreserved() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("whisperEndpoint", "https://my-whisper.example.com");

        when(adminConfigService.read(SpeechToTextConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        SpeechToTextConfig config = SpeechToTextConfig.resolve(
                adminConfigService);

        assertThat(config.whisperEndpoint())
                .isEqualTo("https://my-whisper.example.com");
    }
}
