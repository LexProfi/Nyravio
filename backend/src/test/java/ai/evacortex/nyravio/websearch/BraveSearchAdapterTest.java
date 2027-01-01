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
package ai.evacortex.nyravio.websearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.net.SsrfSafeTransport;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class BraveSearchAdapterTest {

    @Mock
    private SsrfSafeTransport transport;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private BraveSearchAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new BraveSearchAdapter(objectMapper, transport);
    }

    @Test
    void providerNameIsBrave() {
        assertThat(adapter.providerName()).isEqualTo("brave");
    }

    @Test
    @SuppressWarnings("unchecked")
    void successfulSearchParsesNestedWebResults() throws Exception {
        String responseBody = """
                {"web":{"results":[{"title":"Brave Result",\
                "url":"https://brave.example.com",\
                "description":"Brave description"}]}}""";

        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn(responseBody);
        when(transport.sendBounded(any(), any(), anyInt())).thenReturn(mockResponse);

        WebSearchRequest request = new WebSearchRequest(
                "test", 5, "brave-token", null, 10, 300);

        List<WebSearchResult> results = adapter.search(request).hits();

        assertThat(results).hasSize(1);
        assertThat(results.getFirst().title()).isEqualTo("Brave Result");
        assertThat(results.getFirst().url())
                .isEqualTo("https://brave.example.com");
        assertThat(results.getFirst().content())
                .isEqualTo("Brave description");
    }

    @Test
    @SuppressWarnings("unchecked")
    void httpErrorReportsFailure() throws Exception {
        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(403);
        when(transport.sendBounded(any(), any(), anyInt())).thenReturn(mockResponse);

        WebSearchRequest request = new WebSearchRequest(
                "test", 5, "token", null, 10, 300);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> adapter.search(request))
                .isInstanceOf(SearchFailure.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void emptyWebResultsReturnsEmptyList() throws Exception {
        String responseBody = """
                {"web":{"results":[]}}""";

        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn(responseBody);
        when(transport.sendBounded(any(), any(), anyInt())).thenReturn(mockResponse);

        WebSearchRequest request = new WebSearchRequest(
                "test", 5, "token", null, 10, 300);

        List<WebSearchResult> results = adapter.search(request).hits();

        assertThat(results).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void missingWebKeyReportsFailure() throws Exception {
        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn("{}");
        when(transport.sendBounded(any(), any(), anyInt())).thenReturn(mockResponse);

        WebSearchRequest request = new WebSearchRequest(
                "test", 5, "token", null, 10, 300);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> adapter.search(request))
                .isInstanceOf(SearchFailure.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void subscriptionTokenSentAsHeader() throws Exception {
        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn("{\"web\":{\"results\":[]}}");
        when(transport.sendBounded(any(), any(), anyInt())).thenReturn(mockResponse);

        WebSearchRequest request = new WebSearchRequest(
                "test", 5, "my-brave-token", null, 10, 300);

        adapter.search(request);

        ArgumentCaptor<HttpRequest> captor =
                ArgumentCaptor.forClass(HttpRequest.class);
        verify(transport).sendBounded(captor.capture(), any(Duration.class), anyInt());
        HttpRequest captured = captor.getValue();
        assertThat(captured.headers()
                .firstValue("X-Subscription-Token"))
                .hasValue("my-brave-token");
    }
}
