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
package ai.evacortex.nyravio.imagegen;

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
import ai.evacortex.nyravio.llm.ConnectionTimeouts;
import ai.evacortex.nyravio.llm.ProviderConnection;
import ai.evacortex.nyravio.llm.ProviderType;
import ai.evacortex.nyravio.net.SsrfSafeTransport;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class OpenAiImageAdapterTest {

    @Mock
    private SsrfSafeTransport transport;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private OpenAiImageAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new OpenAiImageAdapter(objectMapper, transport);
    }

    @Test
    void providerNameIsOpenai() {
        assertThat(adapter.providerName()).isEqualTo("openai");
    }

    @Test
    void supportsDallE3() {
        assertThat(adapter.supports("dall-e-3")).isTrue();
    }

    @Test
    void supportsDallE2() {
        assertThat(adapter.supports("dall-e-2")).isTrue();
    }

    @Test
    void doesNotSupportUnknownModel() {
        assertThat(adapter.supports("stable-diffusion")).isFalse();
        assertThat(adapter.supports(null)).isFalse();
    }

    @Test
    void supportedSizesContainsExpected() {
        assertThat(adapter.supportedSizes())
                .containsExactly("1024x1024", "1024x1792", "1792x1024");
    }

    @Test
    @SuppressWarnings("unchecked")
    void parsesSuccessfulResponse() throws Exception {
        byte[] pngBytes = createMinimalPng();
        String b64 = Base64.getEncoder().encodeToString(pngBytes);

        String responseBody = """
                {"created": 1234, "data": [{"b64_json": "%s", \
                "revised_prompt": "A revised prompt"}]}"""
                .formatted(b64);

        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn(responseBody);
        doReturn(mockResponse).when(transport).sendBounded(any(HttpRequest.class), any(Duration.class), anyInt(), anyBoolean());

        ProviderConnection conn = connection();
        ImageGenerationRequest request = new ImageGenerationRequest(
                "test prompt", "1024x1024", "standard",
                "natural", 1, "dall-e-3");

        ImageGenerationResult result = adapter.generate(request, conn);

        assertThat(result.images()).hasSize(1);
        GeneratedImageData image = result.images().getFirst();
        assertThat(image.data()).isNotEmpty();
        assertThat(image.mimeType()).isEqualTo("image/png");
        assertThat(image.revisedPrompt()).isEqualTo("A revised prompt");
        assertThat(image.width()).isEqualTo(1024);
        assertThat(image.height()).isEqualTo(1024);
    }

    @Test
    @SuppressWarnings("unchecked")
    void throwsOnApiError() throws Exception {
        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(429);
        doReturn(mockResponse).when(transport).sendBounded(any(HttpRequest.class), any(Duration.class), anyInt(), anyBoolean());

        ProviderConnection conn = connection();
        ImageGenerationRequest request = new ImageGenerationRequest(
                "test", "1024x1024", "standard",
                "natural", 1, "dall-e-3");

        assertThatThrownBy(() -> adapter.generate(request, conn))
                .isInstanceOf(ImageGenerationException.class)
                .hasMessageContaining("HTTP 429")
                .hasMessageNotContaining("Rate limit exceeded");
    }

    @Test
    @SuppressWarnings("unchecked")
    void throwsOnEmptyDataArray() throws Exception {
        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn(
                "{\"created\": 1234, \"data\": []}");
        doReturn(mockResponse).when(transport).sendBounded(any(HttpRequest.class), any(Duration.class), anyInt(), anyBoolean());

        ProviderConnection conn = connection();
        ImageGenerationRequest request = new ImageGenerationRequest(
                "test", "1024x1024", "standard",
                "natural", 1, "dall-e-3");

        assertThatThrownBy(() -> adapter.generate(request, conn))
                .isInstanceOf(ImageGenerationException.class)
                .hasMessageContaining("no image data");
    }

    @Test
    void throwsOnNetworkError() throws Exception {
        doThrow(new java.io.IOException("connection refused"))
                .when(transport).sendBounded(any(HttpRequest.class), any(Duration.class), anyInt(), anyBoolean());

        ProviderConnection conn = connection();
        ImageGenerationRequest request = new ImageGenerationRequest(
                "test", "1024x1024", "standard",
                "natural", 1, "dall-e-3");

        assertThatThrownBy(() -> adapter.generate(request, conn))
                .isInstanceOf(ImageGenerationException.class)
                .hasMessageContaining("provider communication error")
                .hasMessageNotContaining("connection refused");
    }

    @Test
    void rejectsMcpOauthAuthenticationForImageProviders() {
        ProviderConnection invalid = new ProviderConnection(
                ProviderType.OPENAI_COMPATIBLE, 0,
                "https://api.openai.com", "oauth-token",
                AuthStrategy.MCP_OAUTH, true,
                List.of(), List.of(), Map.of(),
                new ConnectionTimeouts(5L, 60L, null));
        ImageGenerationRequest request = new ImageGenerationRequest(
                "test", "1024x1024", "standard", "natural", 1, "dall-e-3");
        assertThatThrownBy(() -> adapter.generate(request, invalid))
                .isInstanceOf(ImageGenerationException.class)
                .hasMessageContaining("MCP OAuth");
        org.mockito.Mockito.verifyNoInteractions(transport);
    }

    @Test
    void throwsWhenCredentialMissing() {
        ProviderConnection conn = new ProviderConnection(
                ProviderType.OPENAI_COMPATIBLE, 0,
                "https://api.openai.com", null,
                AuthStrategy.BEARER_TOKEN, true,
                List.of(), List.of(), Map.of(),
                new ConnectionTimeouts(5L, 60L, null));

        ImageGenerationRequest request = new ImageGenerationRequest(
                "test", "1024x1024", "standard",
                "natural", 1, "dall-e-3");

        assertThatThrownBy(() -> adapter.generate(request, conn))
                .isInstanceOf(ImageGenerationException.class)
                .hasMessageContaining("no credential configured");
    }

    @Test
    @SuppressWarnings("unchecked")
    void detectsMimeTypeForJpeg() throws Exception {
        byte[] jpegBytes = new byte[]{
                (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0};
        String b64 = Base64.getEncoder().encodeToString(jpegBytes);

        String responseBody = """
                {"created": 1234, "data": [{"b64_json": "%s"}]}"""
                .formatted(b64);

        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn(responseBody);
        doReturn(mockResponse).when(transport).sendBounded(any(HttpRequest.class), any(Duration.class), anyInt(), anyBoolean());

        ImageGenerationRequest request = new ImageGenerationRequest(
                "test", "1024x1024", "standard",
                "natural", 1, "dall-e-3");
        ImageGenerationResult result =
                adapter.generate(request, connection());

        assertThat(result.images().getFirst().mimeType())
                .isEqualTo("image/jpeg");
    }

    @Test
    @SuppressWarnings("unchecked")
    void detectsMimeTypeForWebp() throws Exception {
        byte[] webpBytes = new byte[]{
                0x52, 0x49, 0x46, 0x46,
                0x00, 0x00, 0x00, 0x00,
                0x57, 0x45, 0x42, 0x50};
        String b64 = Base64.getEncoder().encodeToString(webpBytes);

        String responseBody = """
                {"created": 1234, "data": [{"b64_json": "%s"}]}"""
                .formatted(b64);

        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn(responseBody);
        doReturn(mockResponse).when(transport).sendBounded(any(HttpRequest.class), any(Duration.class), anyInt(), anyBoolean());

        ImageGenerationRequest request = new ImageGenerationRequest(
                "test", "1024x1024", "standard",
                "natural", 1, "dall-e-3");
        ImageGenerationResult result =
                adapter.generate(request, connection());

        assertThat(result.images().getFirst().mimeType())
                .isEqualTo("image/webp");
    }

    @Test
    @SuppressWarnings("unchecked")
    void cloudProviderSendsAllowPrivateFalse() throws Exception {
        byte[] pngBytes = createMinimalPng();
        String b64 = Base64.getEncoder().encodeToString(pngBytes);
        String responseBody = """
                {"created": 1234, "data": [{"b64_json": "%s"}]}"""
                .formatted(b64);
        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn(responseBody);
        doReturn(mockResponse).when(transport).sendBounded(
                any(HttpRequest.class), any(Duration.class), anyInt(), eq(false));

        ProviderConnection cloudConn = new ProviderConnection(
                ProviderType.OPENAI_COMPATIBLE, 0,
                "https://api.openai.com", "sk-test",
                AuthStrategy.BEARER_TOKEN, true,
                List.of(), List.of(), Map.of(),
                new ConnectionTimeouts(5L, 60L, null));

        adapter.generate(new ImageGenerationRequest(
                "test", "1024x1024", "standard", "natural", 1, "dall-e-3"),
                cloudConn);

        verify(transport).sendBounded(
                any(HttpRequest.class), any(Duration.class), anyInt(), eq(false));
    }

    @Test
    @SuppressWarnings("unchecked")
    void localProviderSendsAllowPrivateTrue() throws Exception {
        byte[] pngBytes = createMinimalPng();
        String b64 = Base64.getEncoder().encodeToString(pngBytes);
        String responseBody = """
                {"created": 1234, "data": [{"b64_json": "%s"}]}"""
                .formatted(b64);
        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn(responseBody);
        doReturn(mockResponse).when(transport).sendBounded(
                any(HttpRequest.class), any(Duration.class), anyInt(), eq(true));

        ProviderConnection localConn = new ProviderConnection(
                ProviderType.LOCAL, 0,
                "http://localhost:7860", "sk-test",
                AuthStrategy.BEARER_TOKEN, true,
                List.of(), List.of(), Map.of(),
                new ConnectionTimeouts(5L, 60L, null));

        adapter.generate(new ImageGenerationRequest(
                "test", "1024x1024", "standard", "natural", 1, "dall-e-3"),
                localConn);

        verify(transport).sendBounded(
                any(HttpRequest.class), any(Duration.class), anyInt(), eq(true));
    }

    private static ProviderConnection connection() {
        return new ProviderConnection(
                ProviderType.OPENAI_COMPATIBLE, 0,
                "https://api.openai.com", "sk-test",
                AuthStrategy.BEARER_TOKEN, true,
                List.of(), List.of(), Map.of(),
                new ConnectionTimeouts(5L, 60L, null));
    }

    private static byte[] createMinimalPng() {
        return new byte[]{
                (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
                0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
                0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
                0x08, 0x02, 0x00, 0x00, 0x00
        };
    }
}
