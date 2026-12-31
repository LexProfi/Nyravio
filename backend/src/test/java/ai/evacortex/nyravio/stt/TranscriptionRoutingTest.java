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
import ai.evacortex.nyravio.admin.AdminConfigService;
import ai.evacortex.nyravio.llm.*;
import ai.evacortex.nyravio.net.SsrfSafeTransport;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class TranscriptionRoutingTest {
    private HttpServer receiver(AtomicInteger count) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/audio/transcriptions", exchange -> {
            count.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            byte[] response = "{\"text\":\"Hello\",\"languages\":[{\"code\":\"en\"}]}".getBytes();
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        return server;
    }

    private ProviderConnection connection(int id, HttpServer server, boolean enabled) {
        return new ProviderConnection(ProviderType.LOCAL, id,
                "http://127.0.0.1:" + server.getAddress().getPort(), null, AuthStrategy.NONE,
                enabled, List.of(), List.of(), Map.of(), null);
    }

    @Test
    void recordingCannotFollowCatalogueReorderingOrReplacement() throws Exception {
        var intended = new AtomicInteger();
        var other = new AtomicInteger();
        var a = receiver(intended);
        var b = receiver(other);
        try (var transport = new SsrfSafeTransport()) {
            var catalogue = mock(ProviderCatalogueService.class);
            var first = connection(7, a, true);
            var second = connection(9, b, true);
            var resolver = new SttConnectionResolver(catalogue);
            var json = new ObjectMapper();
            var admin = mock(AdminConfigService.class);
            var config = json.createObjectNode().put("enabled", true).put("providerConnectionId", "7")
                    .put("whisperEndpoint", first.baseUrl()).put("whisperModel", "gpt-transcribe");
            when(admin.read("speech_to_text")).thenReturn(Optional.of(config));
            var service = new SpeechToTextService(List.of(new WhisperSpeechToTextAdapter(json, transport)), resolver, admin);
            var audio = new org.springframework.mock.web.MockMultipartFile("audio", "a.webm", "audio/webm", new byte[]{1});
            when(catalogue.getCatalogue()).thenReturn(List.of(first, second));
            String destination = service.settings().destination("tenant");
            for (var pair : List.of(List.of(first, second), List.of(second, first))) {
                when(catalogue.getCatalogue()).thenReturn(pair);
                assertThat(service.transcribe(audio, null, destination, "tenant").detectedLanguage()).isEqualTo("en");
            }
            for (var pair : List.of(List.of(second), List.of(connection(7, a, false), second),
                    List.of(connection(7, b, true)), List.of(first, first))) {
                when(catalogue.getCatalogue()).thenReturn(pair);
                assertThat(service.available(service.settings())).isFalse();
                assertThatThrownBy(() -> service.transcribe(audio, null, destination, "tenant"))
                        .isInstanceOf(SpeechToTextException.class);
            }
            when(catalogue.getCatalogue()).thenReturn(List.of(first, second));
            config.put("providerConnectionId", "");
            assertThat(service.available(service.settings())).isFalse();
            config.put("providerConnectionId", "9").put("whisperEndpoint", second.baseUrl());
            assertThat(service.available(service.settings())).isTrue();
            assertThatThrownBy(() -> service.transcribe(audio, null, destination, "tenant"))
                    .isInstanceOf(SpeechToTextException.class);
            assertThatThrownBy(() -> service.transcribe(audio, null, service.settings().destination("other"), "tenant"))
                    .isInstanceOf(SpeechToTextException.class);
            assertThat(intended.get()).isEqualTo(2);
            assertThat(other.get()).isZero();
        } finally {
            a.stop(0);
            b.stop(0);
        }
    }
}
