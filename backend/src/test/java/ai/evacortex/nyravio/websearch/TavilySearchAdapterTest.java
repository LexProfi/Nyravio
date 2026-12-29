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
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.net.OutboundEndpointValidator;
import ai.evacortex.nyravio.net.SsrfSafeTransport;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class TavilySearchAdapterTest {

    @Mock
    private SsrfSafeTransport transport;

    private final ObjectMapper objectMapper = new ObjectMapper();
    @Mock
    private OutboundEndpointValidator endpointValidator;
    private TavilySearchAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new TavilySearchAdapter(objectMapper, transport, endpointValidator);
    }

    @Test
    void providerNameIsTavily() {
        assertThat(adapter.providerName()).isEqualTo("tavily");
    }

    @Test
    @SuppressWarnings("unchecked")
    void successfulSearchReturnsParsedResults() throws Exception {
        String responseBody = """
                {"results":[{"title":"Result One","url":"https://one.example.com",\
                "content":"Content of result one"},{"title":"Result Two",\
                "url":"https://two.example.com","content":"Content of result two"}]}""";

        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn(responseBody);
        doReturn(mockResponse).when(transport).sendBounded(any(HttpRequest.class), any(Duration.class), anyInt());

        WebSearchRequest request = new WebSearchRequest(
                "test query", 5, "api-key-123", null, 10, 300);

        List<WebSearchResult> results = adapter.search(request);

        org.mockito.Mockito.verify(endpointValidator).validate("https://api.tavily.com");
        assertThat(results).hasSize(2);
        assertThat(results.get(0).title()).isEqualTo("Result One");
        assertThat(results.get(0).url()).isEqualTo("https://one.example.com");
        assertThat(results.get(0).content()).isEqualTo("Content of result one");
        assertThat(results.get(1).title()).isEqualTo("Result Two");
    }

    @Test
    @SuppressWarnings("unchecked")
    void httpErrorReportsFailure() throws Exception {
        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(429);
        doReturn(mockResponse).when(transport).sendBounded(any(HttpRequest.class), any(Duration.class), anyInt());

        WebSearchRequest request = new WebSearchRequest(
                "test", 5, "key", null, 10, 300);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> adapter.search(request))
                .isInstanceOf(SearchFailure.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void malformedJsonReportsFailure() throws Exception {
        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn("{not valid json");
        doReturn(mockResponse).when(transport).sendBounded(any(HttpRequest.class), any(Duration.class), anyInt());

        WebSearchRequest request = new WebSearchRequest(
                "test", 5, "key", null, 10, 300);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> adapter.search(request))
                .isInstanceOf(SearchFailure.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void emptyResultsArrayReturnsEmptyList() throws Exception {
        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn("{\"results\":[]}");
        doReturn(mockResponse).when(transport).sendBounded(any(HttpRequest.class), any(Duration.class), anyInt());

        WebSearchRequest request = new WebSearchRequest(
                "test", 5, "key", null, 10, 300);

        List<WebSearchResult> results = adapter.search(request);

        assertThat(results).isEmpty();
    }

    @Test
    void mapsHttpErrorsWithoutPassingProviderDiagnosticsToTheCaller() {
        for (int status : new int[]{401, 403, 408, 429, 503}) {
            var kind = switch (status) {
                case 401, 403 -> SearchFailure.Kind.AUTHORIZATION;
                case 408 -> SearchFailure.Kind.TIMEOUT;
                case 429 -> SearchFailure.Kind.RATE_LIMIT;
                default -> SearchFailure.Kind.UNAVAILABLE;
            };
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> SearchFailure.checkStatus(status))
                    .isInstanceOfSatisfying(SearchFailure.class, error -> assertThat(error.kind()).isEqualTo(kind));
        }
    }

    @Test
    void timeoutReportsFailure() throws Exception {
        doThrow(new java.net.http.HttpTimeoutException("private url"))
                .when(transport).sendBounded(any(HttpRequest.class), any(Duration.class), anyInt());

        WebSearchRequest request = new WebSearchRequest(
                "test", 5, "key", null, 10, 300);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> adapter.search(request))
                .isInstanceOfSatisfying(SearchFailure.class, failure -> {
                    assertThat(failure.kind()).isEqualTo(SearchFailure.Kind.TIMEOUT);
                    assertThat(failure.getMessage()).doesNotContain("private");
                });
    }

    @Test
    @SuppressWarnings("unchecked")
    void contentTruncatedToMaxLength() throws Exception {
        String longContent = "A".repeat(500);
        String responseBody = """
                {"results":[{"title":"T","url":"https://u.com",\
                "content":"%s"}]}""".formatted(longContent);

        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn(responseBody);
        doReturn(mockResponse).when(transport).sendBounded(any(HttpRequest.class), any(Duration.class), anyInt());

        WebSearchRequest request = new WebSearchRequest(
                "test", 5, "key", null, 10, 100);

        List<WebSearchResult> results = adapter.search(request);

        assertThat(results).hasSize(1);
        assertThat(results.getFirst().content()).hasSize(100);
    }

    @Test
    void prohibitedEndpointIsRejectedBeforeTransport() {
        var guarded = new TavilySearchAdapter(objectMapper, transport, new OutboundEndpointValidator());
        var request = new WebSearchRequest("test", 5, "key", "http://127.0.0.1", 10, 300);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> guarded.search(request))
                .isInstanceOf(SearchFailure.class);
        org.mockito.Mockito.verifyNoInteractions(transport);
    }

    @Test
    void truncateHandlesEdgeCases() {
        assertThat(TavilySearchAdapter.truncate(null, 10)).isEmpty();
        assertThat(TavilySearchAdapter.truncate("hello", 0)).isEmpty();
        assertThat(TavilySearchAdapter.truncate("hello", 10))
                .isEqualTo("hello");
        assertThat(TavilySearchAdapter.truncate("hello world", 5))
                .isEqualTo("hello");
    }
}
