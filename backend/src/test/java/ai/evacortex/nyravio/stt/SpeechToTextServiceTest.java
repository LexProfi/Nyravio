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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.admin.AdminConfigService;
import ai.evacortex.nyravio.llm.AuthStrategy;
import ai.evacortex.nyravio.llm.ProviderConnection;
import ai.evacortex.nyravio.llm.ProviderType;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@ExtendWith(MockitoExtension.class)
class SpeechToTextServiceTest {

    @Mock
    private SpeechToTextProviderAdapter adapter;

    @Mock
    private SttConnectionResolver connectionResolver;

    @Mock
    private AdminConfigService adminConfigService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private SpeechToTextService service;

    @BeforeEach
    void setUp() {
        lenient().when(adapter.providerName()).thenReturn("openai");
        lenient().when(adapter.supports("whisper-1", "https://api.openai.com")).thenReturn(true);
        service = new SpeechToTextService(
                List.of(adapter), connectionResolver,
                adminConfigService);
    }

    private void enableStt() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("enabled", true).put("whisperModel", "whisper-1").put("whisperEndpoint", "https://api.openai.com").put("providerConnectionId", "0");
        when(adminConfigService.read(SpeechToTextConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));
    }

    private void disableStt() {
        when(adminConfigService.read(SpeechToTextConfig.CONFIG_KEY))
                .thenReturn(Optional.empty());
    }

    private ProviderConnection dummyConnection() {
        return new ProviderConnection(
                ProviderType.OPENAI_COMPATIBLE, 0,
                "https://api.openai.com", "sk-test",
                AuthStrategy.BEARER_TOKEN, true,
                List.of(), List.of(), Map.of(), null);
    }

    @Test
    void throwsWhenDisabled() {
        disableStt();
        MockMultipartFile file = new MockMultipartFile(
                "audio", "rec.webm", "audio/webm", new byte[]{1, 2, 3});
        assertThatThrownBy(() -> service.transcribe(file, null, service.settings().destination("t"), "t"))
                .isInstanceOf(SpeechToTextException.class)
                .hasMessageContaining("not enabled");
    }

    @Test
    void throwsWhenFileTooLarge() {
        enableStt();
        byte[] bigFile = new byte[26 * 1024 * 1024]; // 26 MB > default 25 MB
        MockMultipartFile file = new MockMultipartFile(
                "audio", "rec.webm", "audio/webm", bigFile);
        assertThatThrownBy(() -> service.transcribe(file, null, service.settings().destination("t"), "t"))
                .isInstanceOf(SpeechToTextException.class)
                .hasMessageContaining("maximum size");
    }

    @Test
    void throwsForUnsupportedFormat() {
        enableStt();
        MockMultipartFile file = new MockMultipartFile(
                "audio", "rec.txt", "text/plain", new byte[]{1, 2, 3});
        assertThatThrownBy(() -> service.transcribe(file, null, service.settings().destination("t"), "t"))
                .isInstanceOf(SpeechToTextException.class)
                .hasMessageContaining("Unsupported audio format");
    }

    @Test
    void throwsWhenNoProviderAvailable() {
        enableStt();
        when(connectionResolver.resolve(any()))
                .thenReturn(Optional.empty());
        MockMultipartFile file = new MockMultipartFile(
                "audio", "rec.webm", "audio/webm", new byte[]{1, 2, 3});
        assertThatThrownBy(() -> service.transcribe(file, null, service.settings().destination("t"), "t"))
                .isInstanceOf(SpeechToTextException.class)
                .hasMessageContaining("No provider connection");
    }

    @Test
    void successfulTranscription() {
        enableStt();
        ProviderConnection conn = dummyConnection();
        when(connectionResolver.resolve(any()))
                .thenReturn(Optional.of(conn));
        when(adapter.transcribe(any(), any()))
                .thenReturn(new SpeechToTextResult(
                        "Hello world", "en", 2500L));

        MockMultipartFile file = new MockMultipartFile(
                "audio", "rec.webm", "audio/webm", new byte[]{1, 2, 3});

        TranscriptionResponse response = service.transcribe(file, null, service.settings().destination("t"), "t");

        assertThat(response.text()).isEqualTo("Hello world");
        assertThat(response.detectedLanguage()).isEqualTo("en");
        assertThat(response.durationMs()).isEqualTo(2500L);
    }

    @Test
    void languageHintPassedThrough() {
        enableStt();
        ProviderConnection conn = dummyConnection();
        when(connectionResolver.resolve(any()))
                .thenReturn(Optional.of(conn));
        when(adapter.transcribe(any(), any()))
                .thenReturn(new SpeechToTextResult("Привет", "ru", 1000L));

        MockMultipartFile file = new MockMultipartFile(
                "audio", "rec.webm", "audio/webm", new byte[]{1, 2, 3});

        TranscriptionResponse response = service.transcribe(file, "ru", service.settings().destination("t"), "t");

        assertThat(response.text()).isEqualTo("Привет");
        assertThat(response.detectedLanguage()).isEqualTo("ru");
    }

    @Test
    void hidesDictationAndRejectsAudioOutsideTheProviderModelPolicy() {
        enableStt();
        var connection = new ProviderConnection(ProviderType.OPENAI_COMPATIBLE, 0,
                "https://api.openai.com", null, AuthStrategy.NONE, true,
                List.of("chat-only"), List.of(), Map.of(), null);
        when(connectionResolver.resolve(any())).thenReturn(Optional.of(connection));
        assertThat(service.available(service.settings())).isFalse();
        var audio = new MockMultipartFile("audio", "rec.webm", "audio/webm", new byte[]{1});
        assertThatThrownBy(() -> service.transcribe(audio, null, service.settings().destination("t"), "t"))
                .isInstanceOf(SpeechToTextException.class).hasMessageContaining("allowed models");
    }

    @Test
    void requiresAnAllowedExtensionEvenForAudioMimeTypes() {
        enableStt();
        var audio = new MockMultipartFile("audio", "recording", "audio/webm", new byte[]{1});
        assertThatThrownBy(() -> service.transcribe(audio, null, service.settings().destination("t"), "t"))
                .isInstanceOf(SpeechToTextException.class).hasMessageContaining("Unsupported audio format");
        org.mockito.Mockito.verifyNoInteractions(connectionResolver);
    }
}
