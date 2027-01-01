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
    void supportsFlare() {
        assertThat(adapter.supports("gpt-image-2.6-flare")).isTrue();
    }

    @Test
    void supportsSunburst() {
        assertThat(adapter.supports("gpt-image-2.6-sunburst")).isTrue();
    }

    @Test
    void doesNotSupportUnknownModel() {
        assertThat(adapter.supports("stable-diffusion")).isFalse();
        assertThat(adapter.supports(null)).isFalse();
    }

    @Test
    void supportedSizesContainsExpected() {
        assertThat(adapter.supportedSizes())
                .containsExactly("1024x1024", "1024x1536", "1536x1024");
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
                "test prompt", "1024x1024", "medium",
                null, 1, "gpt-image-2.6-flare");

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
    void keepsValidSiblingsWithoutRepeatingGeneration() throws Exception {
        var png = Base64.getEncoder().encodeToString(createMinimalPng());
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn("""
                {"data":[{"b64_json":"%s"},{"b64_json":"!"},{"b64_json":"%s"}],"usage":{"total_tokens":41}}
                """.formatted(png, png));
        doReturn(response).when(transport).sendBounded(any(), any(), anyInt(), anyBoolean());
        var result = adapter.generate(new ImageGenerationRequest("test", "1024x1024", "medium",
                null, 3, "gpt-image-2.6-flare"), connection());
        assertThat(result.images()).hasSize(2);
        assertThat(result.returnedCount()).isEqualTo(3);
        assertThat(result.totalTokens()).isEqualTo(41);
        org.mockito.Mockito.verify(transport).sendBounded(any(), any(), anyInt(), anyBoolean());
    }

    @Test
    @SuppressWarnings("unchecked")
    void throwsOnApiError() throws Exception {
        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(429);
        doReturn(mockResponse).when(transport).sendBounded(any(HttpRequest.class), any(Duration.class), anyInt(), anyBoolean());

        ProviderConnection conn = connection();
        ImageGenerationRequest request = new ImageGenerationRequest(
                "test", "1024x1024", "medium",
                null, 1, "gpt-image-2.6-flare");

        assertThatThrownBy(() -> adapter.generate(request, conn))
                .isInstanceOf(ImageGenerationException.class)
                .hasMessageContaining("quota or rate limit")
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
                "test", "1024x1024", "medium",
                null, 1, "gpt-image-2.6-flare");

        assertThatThrownBy(() -> adapter.generate(request, conn))
                .isInstanceOf(ImageGenerationException.class)
                .hasMessageContaining("Invalid or unsupported");
    }

    @Test
    void throwsOnNetworkError() throws Exception {
        doThrow(new java.io.IOException("connection refused"))
                .when(transport).sendBounded(any(HttpRequest.class), any(Duration.class), anyInt(), anyBoolean());

        ProviderConnection conn = connection();
        ImageGenerationRequest request = new ImageGenerationRequest(
                "test", "1024x1024", "medium",
                null, 1, "gpt-image-2.6-flare");

        assertThatThrownBy(() -> adapter.generate(request, conn))
                .isInstanceOf(ImageGenerationException.class)
                .hasMessageContaining("UNKNOWN:")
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
                "test", "1024x1024", "medium", null, 1, "gpt-image-2.6-flare");
        assertThatThrownBy(() -> adapter.generate(request, invalid))
                .isInstanceOf(ImageGenerationException.class)
                .hasMessageContaining("Invalid image");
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
                "test", "1024x1024", "medium",
                null, 1, "gpt-image-2.6-flare");

        assertThatThrownBy(() -> adapter.generate(request, conn))
                .isInstanceOf(ImageGenerationException.class)
                .hasMessageContaining("Invalid image");
    }

    @Test
    void rejectsTruncatedAndMismatchedFormats() throws Exception {
        var png = createMinimalPng();
        var jpeg = raster("jpeg");
        assertThat(RasterValidation.decode(jpeg, "jpeg", null).mimeType()).isEqualTo("image/jpeg");
        for (byte[] bad : List.of(java.util.Arrays.copyOf(png, png.length - 1), jpeg,
                "<html>bad response</html>".getBytes(), "RIFFxxxxWEBPxxxxxxxxxxxx".getBytes())) {
            assertThatThrownBy(() -> RasterValidation.decode(bad, "png", null))
                    .isInstanceOf(ImageGenerationException.class);
        }
        assertThatThrownBy(() -> RasterValidation.decode(java.util.Arrays.copyOf(jpeg, jpeg.length - 1), "jpeg", null))
                .isInstanceOf(ImageGenerationException.class);
    }

    @Test
    void rejectsRetiredAndUnknownOfficialModelsBeforeDispatch() {
        for (var model : List.of("dall-e-3", "dall-e-2", "gpt-image-1", "unknown")) {
            assertThatThrownBy(() -> adapter.generate(new ImageGenerationRequest("test", "1024x1024",
                    "auto", null, 1, model), connection())).isInstanceOf(ImageGenerationException.class);
        }
        org.mockito.Mockito.verifyNoInteractions(transport);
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
                "test", "1024x1024", "medium", null, 1, "gpt-image-2.6-flare"),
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
                "test", "1024x1024", "medium", null, 1, "gpt-image-2.6-flare"),
                localConn);

        verify(transport).sendBounded(
                any(HttpRequest.class), any(Duration.class), anyInt(), eq(true));
    }

    private static String paddedPng(int size) throws Exception {
        byte[] original = createMinimalPng();
        var buffer = java.nio.ByteBuffer.allocate(size);
        int length = size - original.length - 12;
        buffer.put(original, 0, 33).putInt(length).putInt(0x6e795241);
        var crc = new java.util.zip.CRC32();
        crc.update(buffer.array(), 37, length + 4);
        buffer.position(41 + length).putInt((int) crc.getValue()).put(original, 33, original.length - 33);
        return Base64.getEncoder().encodeToString(buffer.array());
    }

    @Test
    @SuppressWarnings("unchecked")
    void accountsForBase64AndJsonOverheadWithoutSplittingRequests() throws Exception {
        var request = new ImageGenerationRequest("test", "1024x1024", "auto", null, 2, "gpt-image-2.6-sunburst");
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        int mib = 1024 * 1024;
        String pair = """
                {"data":[{"b64_json":"%s"},{"b64_json":"%s"}]}
                """;
        when(response.body()).thenReturn(pair.formatted(paddedPng(8 * mib), paddedPng(4 * mib - 256)),
                pair.formatted(paddedPng(8 * mib + 1), ""));
        doReturn(response).when(transport).sendBounded(any(), any(), eq(16 * mib), anyBoolean());
        assertThat(adapter.generate(request, connection()).images()).hasSize(2);
        assertThatThrownBy(() -> adapter.generate(request, connection())).hasMessageContaining("local file limit");
        var raw = new java.io.ByteArrayInputStream(new byte[16 * mib + 1]);
        var stream = ai.evacortex.nyravio.net.BoundedBodyHandler.bounded(raw, 16 * mib);
        assertThatThrownBy(() -> stream.transferTo(java.io.OutputStream.nullOutputStream()))
                .isInstanceOf(ai.evacortex.nyravio.net.BoundedBodyHandler.ResponseTooLargeException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void acceptsTenJpegsInOneRequestAndClassifiesWireOverflowLocally() throws Exception {
        var request = new ImageGenerationRequest("sea", "1024x1024", "auto", null, 10,
                "gpt-image-2.6-flare", 60, "jpeg", null);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        var entry = "{\"b64_json\":\"" + Base64.getEncoder().encodeToString(raster("jpeg")) + "\"}";
        when(response.body()).thenReturn("{\"data\":[" + String.join(",", java.util.Collections.nCopies(10, entry)) + "]}");
        var overflow = ai.evacortex.nyravio.net.BoundedBodyHandler.bounded(
                new java.io.ByteArrayInputStream(new byte[2]), 1);
        doReturn(response).doAnswer(invocation -> overflow.readAllBytes()).when(transport)
                .sendBounded(any(), any(), eq(16 * 1024 * 1024), anyBoolean());
        assertThat(adapter.generate(request, connection()).images()).hasSize(10);
        assertThatThrownBy(() -> adapter.generate(request, connection())).hasMessageContaining("local download limit");
        org.mockito.Mockito.verify(transport, org.mockito.Mockito.times(2))
                .sendBounded(any(), any(), anyInt(), anyBoolean());
    }

    @Test
    void localValidationRefusesBeforeDispatch() {
        var request = new ImageGenerationRequest("test", "1024x1024", "max", null, 1, "gpt-image-2");
        assertThatThrownBy(() -> adapter.generate(request, connection()))
                .isInstanceOf(ImageGenerationException.Refused.class);
        org.mockito.Mockito.verifyNoInteractions(transport);
    }

    private static ProviderConnection connection() {
        return new ProviderConnection(
                ProviderType.OPENAI_COMPATIBLE, 0,
                "https://api.openai.com", "sk-test",
                AuthStrategy.BEARER_TOKEN, true,
                List.of(), List.of(), Map.of(),
                new ConnectionTimeouts(5L, 60L, null));
    }

    private static byte[] createMinimalPng() throws Exception { return raster("png"); }

    static byte[] raster(String format) throws Exception {
        var out = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(1024, 1024, 1), format, out);
        return out.toByteArray();
    }

    @Test
    void onlyBoundReceiverGetsOneModernRequestPerCall() throws Exception {
        var address = new java.net.InetSocketAddress("127.0.0.1", 0);
        var selected = com.sun.net.httpserver.HttpServer.create(address, 0);
        var other = com.sun.net.httpserver.HttpServer.create(address, 0);
        var calls = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var unexpected = new java.util.concurrent.atomic.AtomicInteger();
        var reply = new java.util.concurrent.atomic.AtomicReference<>(
                "{\"data\":[{\"b64_json\":\"" + Base64.getEncoder().encodeToString(raster("png"))
                        + "\"}],\"usage\":{\"input_tokens\":0}}");
        selected.createContext("/v1/images/generations", exchange -> {
            try (exchange) {
                calls.add(new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                byte[] bytes = reply.get().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        other.createContext("/", exchange -> { unexpected.incrementAndGet(); exchange.close(); });
        selected.start();
        other.start();
        try (var client = java.net.http.HttpClient.newHttpClient()) {
            when(transport.sendBounded(any(), any(), anyInt(), eq(true))).thenAnswer(call ->
                    client.send(call.getArgument(0), HttpResponse.BodyHandlers.ofString()));
            var catalogue = mock(ai.evacortex.nyravio.llm.ProviderCatalogueService.class);
            var resolver = new ImageProviderConnectionResolver(catalogue);
            var target = receiver(4, selected, "/v1/");
            var alternative = receiver(3, other, "");
            var config = new ImageGenerationConfig(true,"openai",1,1,true,List.of(),1,List.of("1024x1024"),
                    "1024x1024","auto","",60,30,"4",target.baseUrl(),"manual","png");
            var request = new ImageGenerationRequest("Northern lights","1024x1024","auto",null,1,"manual");
            for (var order : List.of(List.of(alternative,target),List.of(target,alternative))) {
                when(catalogue.getCatalogue()).thenReturn(order);
                var result = adapter.generate(request,resolver.resolve(config).orElseThrow());
                assertThat(result.inputTokens()).isZero();
                assertThat(result.totalTokens()).isNull();
            }
            for (var suffix : List.of("", "/", "/v1")) adapter.generate(request,receiver(4,selected,suffix));
            assertThat(calls).hasSize(5).allSatisfy(body -> assertThat(body)
                    .contains("\"output_format\":\"png\"", "\"n\":1", "\"model\":\"manual\"")
                    .doesNotContain("style","response_format"));
            when(catalogue.getCatalogue()).thenReturn(List.of(alternative));
            assertThat(resolver.resolve(config)).isEmpty();
            when(catalogue.getCatalogue()).thenReturn(List.of(receiver(4,other,"/v1/")));
            assertThat(resolver.resolve(config)).isEmpty();
            var wrongSize = new ImageGenerationRequest("test", "1024x1536", "auto", null, 1, "manual");
            assertThatThrownBy(() -> adapter.generate(wrongSize,target)).isInstanceOf(ImageGenerationException.class);
            for (var body : List.of("{\"data\":[{},{}]}", "{\"data\":[{\"b64_json\":\"!!\"}]}",
                    "{\"data\":[{\"b64_json\":\"PGh0bWw+\"}]}", "<html>")) {
                reply.set(body);
                assertThatThrownBy(() -> adapter.generate(request,target)).isInstanceOf(ImageGenerationException.class);
            }
            assertThat(calls).hasSize(10);
            assertThat(unexpected.get()).isZero();
        } finally {
            selected.stop(0);
            other.stop(0);
        }
    }

    private ProviderConnection receiver(int id, com.sun.net.httpserver.HttpServer server, String suffix) {
        return new ProviderConnection(ProviderType.LOCAL,id,"http://127.0.0.1:"+server.getAddress().getPort()+suffix,
                null,AuthStrategy.NONE,true,List.of(),List.of(),Map.of(),new ConnectionTimeouts(5L,60L,null));
    }
}
