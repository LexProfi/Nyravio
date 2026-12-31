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
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.llm.AuthStrategy;
import ai.evacortex.nyravio.llm.ProviderConnection;
import ai.evacortex.nyravio.llm.ProviderType;
import ai.evacortex.nyravio.net.SsrfSafeTransport;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

@SuppressWarnings("unchecked")
@ExtendWith(MockitoExtension.class)
class WhisperSpeechToTextAdapterTest {
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "whisper-1,verbose_json,language", "gpt-4o-transcribe,json,language",
            "gpt-4o-mini-transcribe,json,language", "gpt-transcribe,json,languages[]",
            "gpt-4o-mini-transcribe-2025-12-15,json,language", "gpt-4o-transcribe-diarize,json,language"
    })
    void sendsModelSpecificDictationForm(String model, String format, String languageField) throws Exception {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn("{\"text\":\"Привет\"}");
        var request = org.mockito.ArgumentCaptor.forClass(HttpRequest.class);
        doReturn(response).when(transport).sendBounded(request.capture(), any(), anyInt(), eq(false));
        var config = new SpeechToTextConfig(true, "openai", "ru", 60, 25, List.of("mp4"),
                model, "https://api.openai.com/v1/", 60, "0");
        var audio = new SpeechToTextRequest(new byte[]{1}, "voice.mp4", "audio/mp4;codecs=mp4a.40.2",
                "RU", dummyConnection());
        assertThat(adapter.transcribe(audio, config).text()).isEqualTo("Привет");
        assertThat(request.getValue().uri().getPath()).isEqualTo("/v1/audio/transcriptions");
        var bytes = HttpResponse.BodySubscribers.ofByteArray();
        request.getValue().bodyPublisher().orElseThrow().subscribe(new java.util.concurrent.Flow.Subscriber<>() {
            public void onSubscribe(java.util.concurrent.Flow.Subscription s) { bytes.onSubscribe(s); }
            public void onNext(java.nio.ByteBuffer buffer) { bytes.onNext(List.of(buffer)); }
            public void onError(Throwable t) { bytes.onError(t); }
            public void onComplete() { bytes.onComplete(); }
        });
        String body = new String(bytes.getBody().toCompletableFuture().get(), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(body.contains("name=\"chunking_strategy\"\r\n\r\nauto")).isEqualTo(model.endsWith("-diarize"));
        assertThat(body).contains("name=\"response_format\"\r\n\r\n" + format,
                "name=\"" + languageField + "\"\r\n\r\nru", "Content-Type: audio/mp4\r\n")
                .doesNotContain("name=\"" + (languageField.equals("language") ? "languages[]" : "language") + "\"");
    }

    @Test
    void neverForwardsConnectionCredentialsToAnotherOrigin() {
        var cfg = new SpeechToTextConfig(true, "openai", "auto", 60, 25,
                List.of("webm"), "whisper-1", "https://other.example.org", 60, "0");
        assertThatThrownBy(() -> adapter.transcribe(dummyRequest(), cfg))
                .isInstanceOf(SpeechToTextException.class);
        org.mockito.Mockito.verifyNoInteractions(transport);
    }


    @Mock
    private SsrfSafeTransport transport;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private WhisperSpeechToTextAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new WhisperSpeechToTextAdapter(objectMapper, transport);
    }

    private ProviderConnection dummyConnection() {
        return new ProviderConnection(
                ProviderType.OPENAI_COMPATIBLE, 0,
                "https://api.openai.com", "sk-test",
                AuthStrategy.BEARER_TOKEN, true,
                List.of(), List.of(), Map.of(), null);
    }

    private SpeechToTextConfig defaultConfig() {
        return SpeechToTextConfig.defaults();
    }

    private SpeechToTextRequest dummyRequest() {
        return new SpeechToTextRequest(
                new byte[]{1, 2, 3}, "audio.webm", "audio/webm",
                null, dummyConnection());
    }

    @Test
    void providerNameIsOpenai() {
        assertThat(adapter.providerName()).isEqualTo("openai");
    }

    @Test
    void supportsTranscriptionModels() {
        assertThat(adapter.supports("whisper-1", "https://api.openai.com")).isTrue();
        assertThat(adapter.supports("whisper-large-v3", "https://local.example.com")).isTrue();
        assertThat(adapter.supports("gpt-transcribe", "https://api.openai.com")).isTrue();
        assertThat(adapter.supports("gpt-4o-transcribe", "https://api.openai.com")).isTrue();
        assertThat(adapter.supports("gpt-4o-mini-transcribe", "https://api.openai.com")).isTrue();
        assertThat(adapter.supports("gpt-4o", "https://api.openai.com")).isFalse();
        assertThat(adapter.supports("gpt-4", "https://api.openai.com")).isFalse();
        assertThat(adapter.supports(null, "https://api.openai.com")).isFalse();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"[]", "[{\"code\":\"ru\"},{\"code\":\"en\"}]"})
    void doesNotInventOneLanguage(String languages) throws Exception {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn("{\"text\":\"Hello Привет\",\"languages\":" + languages + "}");
        doReturn(response).when(transport).sendBounded(any(), any(), anyInt(), eq(false));
        assertThat(adapter.transcribe(dummyRequest(), defaultConfig()).detectedLanguage()).isNull();
    }

    @Test
    void successfulTranscription() throws Exception {
        String responseBody = """
                {
                    "text": "Hello world",
                    "language": "en",
                    "duration": 2.5
                }
                """;
        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn(responseBody);
        doReturn(mockResponse).when(transport).sendBounded(any(HttpRequest.class), any(Duration.class), anyInt(), anyBoolean());

        SpeechToTextResult result = adapter.transcribe(
                dummyRequest(), defaultConfig());

        assertThat(result.text()).isEqualTo("Hello world");
        assertThat(result.detectedLanguage()).isEqualTo("en");
        assertThat(result.durationMs()).isEqualTo(2500L);
    }

    @Test
    void rateLimitedThrowsCorrectErrorCode() throws Exception {
        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(429);
        doReturn(mockResponse).when(transport).sendBounded(any(HttpRequest.class), any(Duration.class), anyInt(), anyBoolean());

        assertThatThrownBy(() -> adapter.transcribe(
                dummyRequest(), defaultConfig()))
                .isInstanceOf(SpeechToTextException.class)
                .satisfies(ex -> assertThat(
                        ((SpeechToTextException) ex).errorCode())
                        .isEqualTo(SpeechToTextException.ErrorCode
                                .PROVIDER_RATE_LIMITED));
    }

    @Test
    void fileTooLargeThrowsCorrectErrorCode() throws Exception {
        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(413);
        doReturn(mockResponse).when(transport).sendBounded(any(HttpRequest.class), any(Duration.class), anyInt(), anyBoolean());

        assertThatThrownBy(() -> adapter.transcribe(
                dummyRequest(), defaultConfig()))
                .isInstanceOf(SpeechToTextException.class)
                .satisfies(ex -> assertThat(
                        ((SpeechToTextException) ex).errorCode())
                        .isEqualTo(SpeechToTextException.ErrorCode
                                .AUDIO_TOO_LARGE));
    }

    @Test
    void serverErrorThrowsTranscriptionFailed() throws Exception {
        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(500);
        doReturn(mockResponse).when(transport).sendBounded(any(HttpRequest.class), any(Duration.class), anyInt(), anyBoolean());

        assertThatThrownBy(() -> adapter.transcribe(
                dummyRequest(), defaultConfig()))
                .isInstanceOf(SpeechToTextException.class)
                .satisfies(ex -> assertThat(
                        ((SpeechToTextException) ex).errorCode())
                        .isEqualTo(SpeechToTextException.ErrorCode
                                .TRANSCRIPTION_FAILED));
        verify(mockResponse, org.mockito.Mockito.never()).body();
    }

    @Test
    void ioExceptionThrowsProviderUnavailable() throws Exception {
        doThrow(new IOException("Connection refused"))
                .when(transport).sendBounded(any(HttpRequest.class), any(Duration.class), anyInt(), anyBoolean());

        assertThatThrownBy(() -> adapter.transcribe(
                dummyRequest(), defaultConfig()))
                .isInstanceOf(SpeechToTextException.class)
                .satisfies(ex -> assertThat(
                        ((SpeechToTextException) ex).errorCode())
                        .isEqualTo(SpeechToTextException.ErrorCode
                                .PROVIDER_UNAVAILABLE));
    }

    @Test
    void noCredentialThrowsProviderUnavailable() {
        ProviderConnection noCredConn = new ProviderConnection(
                ProviderType.OPENAI_COMPATIBLE, 0,
                "https://api.openai.com", null,
                AuthStrategy.BEARER_TOKEN, true,
                List.of(), List.of(), Map.of(), null);

        SpeechToTextRequest request = new SpeechToTextRequest(
                new byte[]{1, 2, 3}, "audio.webm", "audio/webm",
                null, noCredConn);

        assertThatThrownBy(() -> adapter.transcribe(
                request, defaultConfig()))
                .isInstanceOf(SpeechToTextException.class)
                .hasMessageContaining("no credential");
    }

    @Test
    void cloudProviderSendsAllowPrivateFalse() throws Exception {
        String responseBody = """
                {"text": "Hello", "language": "en", "duration": 1.0}""";
        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn(responseBody);
        doReturn(mockResponse).when(transport).sendBounded(
                any(HttpRequest.class), any(Duration.class), anyInt(), eq(false));

        adapter.transcribe(dummyRequest(), defaultConfig());

        verify(transport).sendBounded(
                any(HttpRequest.class), any(Duration.class), anyInt(), eq(false));
    }

    @Test
    void localProviderSendsAllowPrivateTrue() throws Exception {
        String responseBody = """
                {"text": "Hello", "language": "en", "duration": 1.0}""";
        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn(responseBody);
        doReturn(mockResponse).when(transport).sendBounded(
                any(HttpRequest.class), any(Duration.class), anyInt(), eq(true));

        ProviderConnection localConn = new ProviderConnection(
                ProviderType.LOCAL, 0,
                "http://localhost:9000", "sk-test",
                AuthStrategy.BEARER_TOKEN, true,
                List.of(), List.of(), Map.of(), null);
        SpeechToTextRequest localRequest = new SpeechToTextRequest(
                new byte[]{1, 2, 3}, "audio.webm", "audio/webm",
                null, localConn);

        adapter.transcribe(localRequest, defaultConfig());

        verify(transport).sendBounded(
                any(HttpRequest.class), any(Duration.class), anyInt(), eq(true));
    }
}
