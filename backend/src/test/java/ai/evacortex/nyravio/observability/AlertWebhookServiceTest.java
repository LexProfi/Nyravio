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
package ai.evacortex.nyravio.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.net.OutboundEndpointValidator;
import ai.evacortex.nyravio.net.SsrfSafeTransport;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AlertWebhookServiceTest {

    private static OutboundEndpointValidator permissiveValidator() {
        OutboundEndpointValidator v = mock(OutboundEndpointValidator.class);
        when(v.isSafe(anyString())).thenReturn(true);
        when(v.validate(anyString())).thenAnswer(inv -> URI.create(inv.getArgument(0)));
        return v;
    }

    @Test
    void fireSkipsWhenNoUrlConfigured() {
        AlertingProperties props = new AlertingProperties(null, 300, 5);
        SsrfSafeTransport mockTransport = mock(SsrfSafeTransport.class);
        AlertWebhookService service = new AlertWebhookService(
                props, mockTransport, permissiveValidator());

        assertThatCode(() -> service.fire("test.event", Map.of("key", "value")))
                .doesNotThrowAnyException();
    }

    @Test
    void fireSkipsWhenUrlIsBlank() {
        AlertingProperties props = new AlertingProperties("", 300, 5);
        SsrfSafeTransport mockTransport = mock(SsrfSafeTransport.class);
        AlertWebhookService service = new AlertWebhookService(
                props, mockTransport, permissiveValidator());

        assertThatCode(() -> service.fire("test.event", Map.of()))
                .doesNotThrowAnyException();
    }

    @Test
    void fireHandlesUnreachableUrlGracefully() throws Exception {
        AlertingProperties props = new AlertingProperties(
                "http://localhost:1/nonexistent", 300, 5);
        SsrfSafeTransport mockTransport = mock(SsrfSafeTransport.class);
        when(mockTransport.sendBounded(any(HttpRequest.class),
                any(Duration.class), anyInt()))
                .thenThrow(new IOException("connection refused"));
        AlertWebhookService service = new AlertWebhookService(
                props, mockTransport, permissiveValidator());

        assertThatCode(() -> service.fire("test.event", Map.of("detail", "value")))
                .doesNotThrowAnyException();
    }

    @Test
    void fireRespectsDeduplicationCooldown() throws Exception {
        AlertingProperties props = new AlertingProperties(
                "http://localhost:1/hook", 300, 5);
        SsrfSafeTransport mockTransport = mock(SsrfSafeTransport.class);
        when(mockTransport.sendBounded(any(HttpRequest.class),
                any(Duration.class), anyInt()))
                .thenThrow(new IOException("test"));

        AlertWebhookService service = new AlertWebhookService(
                props, mockTransport, permissiveValidator());

        service.fire("dedup.test", Map.of());
        service.fire("dedup.test", Map.of());

        verify(mockTransport, timeout(2000).times(1))
                .sendBounded(any(HttpRequest.class), any(Duration.class), anyInt());
    }

    @Test
    void fireDifferentEventsNotDeduplicated() throws Exception {
        AlertingProperties props = new AlertingProperties(
                "http://localhost:1/hook", 300, 5);
        SsrfSafeTransport mockTransport = mock(SsrfSafeTransport.class);
        when(mockTransport.sendBounded(any(HttpRequest.class),
                any(Duration.class), anyInt()))
                .thenThrow(new IOException("test"));

        AlertWebhookService service = new AlertWebhookService(
                props, mockTransport, permissiveValidator());

        service.fire("event.a", Map.of());
        service.fire("event.b", Map.of());

        verify(mockTransport, timeout(2000).times(2))
                .sendBounded(any(HttpRequest.class), any(Duration.class), anyInt());
    }

    @Test
    void fireHandlesNullDetails() throws Exception {
        AlertingProperties props = new AlertingProperties(
                "http://localhost:1/nonexistent", 300, 5);
        SsrfSafeTransport mockTransport = mock(SsrfSafeTransport.class);
        when(mockTransport.sendBounded(any(HttpRequest.class),
                any(Duration.class), anyInt()))
                .thenThrow(new IOException("connection refused"));
        AlertWebhookService service = new AlertWebhookService(
                props, mockTransport, permissiveValidator());

        assertThatCode(() -> service.fire("test.event", null))
                .doesNotThrowAnyException();
    }

    @Test
    void fireSkipsHttpWhenNoUrlConfigured() throws Exception {
        AlertingProperties props = new AlertingProperties(null, 300, 5);
        SsrfSafeTransport mockTransport = mock(SsrfSafeTransport.class);
        AlertWebhookService service = new AlertWebhookService(
                props, mockTransport, permissiveValidator());

        service.fire("test.event", Map.of());

        verify(mockTransport, never())
                .sendBounded(any(HttpRequest.class), any(Duration.class), anyInt());
    }

    @Test
    void escapeJsonHandlesSpecialCharacters() {
        assertThat(AlertWebhookService.escapeJson(null)).isEmpty();
        assertThat(AlertWebhookService.escapeJson("simple")).isEqualTo("simple");
        assertThat(AlertWebhookService.escapeJson("has\"quote")).isEqualTo("has\\\"quote");
        assertThat(AlertWebhookService.escapeJson("back\\slash")).isEqualTo("back\\\\slash");
        assertThat(AlertWebhookService.escapeJson("new\nline")).isEqualTo("new\\nline");
        assertThat(AlertWebhookService.escapeJson("return\rcarriage")).isEqualTo("return\\rcarriage");
        assertThat(AlertWebhookService.escapeJson("tab\there")).isEqualTo("tab\\there");
    }

    @Test
    void escapeJsonHandlesControlCharacters() {
        assertThat(AlertWebhookService.escapeJson("\u0000")).isEqualTo("\\u0000");
        assertThat(AlertWebhookService.escapeJson("\u001f")).isEqualTo("\\u001f");
        assertThat(AlertWebhookService.escapeJson("\b")).isEqualTo("\\b");
        assertThat(AlertWebhookService.escapeJson("\f")).isEqualTo("\\f");
        assertThat(AlertWebhookService.escapeJson(" ")).isEqualTo(" ");
    }
}
