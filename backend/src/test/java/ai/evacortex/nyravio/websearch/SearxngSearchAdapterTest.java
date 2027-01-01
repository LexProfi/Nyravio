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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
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
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class SearxngSearchAdapterTest {

    @Mock
    private SsrfSafeTransport transport;

    @Mock
    private OutboundEndpointValidator endpointValidator;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private SearxngSearchAdapter adapter;

    @BeforeEach
    void setUp() {
        lenient().when(endpointValidator.isSafe(anyString())).thenReturn(true);
        adapter = new SearxngSearchAdapter(objectMapper, transport,
                endpointValidator);
    }

    @Test
    void providerNameIsSearxng() {
        assertThat(adapter.providerName()).isEqualTo("searxng");
    }

    @Test
    @SuppressWarnings("unchecked")
    void successfulSearchReturnsParsedResults() throws Exception {
        String responseBody = """
                {"results":[{"title":"First","url":"https://first.com",\
                "content":"First content"},{"title":"Second",\
                "url":"https://second.com","content":"Second content"}]}""";

        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn(responseBody);
        doReturn(mockResponse).when(transport).sendBounded(any(HttpRequest.class), any(Duration.class), anyInt());

        WebSearchRequest request = new WebSearchRequest(
                "test query", 5, "", "http://searxng.local", 10, 300);

        List<WebSearchResult> results = adapter.search(request).hits();

        assertThat(results).hasSize(2);
        assertThat(results.get(0).title()).isEqualTo("First");
        assertThat(results.get(1).url()).isEqualTo("https://second.com");
    }

    @Test
    @SuppressWarnings("unchecked")
    void httpErrorReportsFailure() throws Exception {
        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(500);
        doReturn(mockResponse).when(transport).sendBounded(any(HttpRequest.class), any(Duration.class), anyInt());

        WebSearchRequest request = new WebSearchRequest(
                "test", 5, "", "http://searxng.local", 10, 300);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> adapter.search(request))
                .isInstanceOf(SearchFailure.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void noResultsKeyReportsFailure() throws Exception {
        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn("{}");
        doReturn(mockResponse).when(transport).sendBounded(any(HttpRequest.class), any(Duration.class), anyInt());

        WebSearchRequest request = new WebSearchRequest(
                "test", 5, "", "http://searxng.local", 10, 300);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> adapter.search(request))
                .isInstanceOf(SearchFailure.class);
    }

    @Test
    void missingBaseUrlReportsFailure() {
        WebSearchRequest request = new WebSearchRequest(
                "test", 5, "", null, 10, 300);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> adapter.search(request))
                .isInstanceOf(SearchFailure.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void queryIsUrlEncoded() throws Exception {
        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn("{\"results\":[]}");
        doReturn(mockResponse).when(transport).sendBounded(any(HttpRequest.class), any(Duration.class), anyInt());

        WebSearchRequest request = new WebSearchRequest(
                "hello world", 5, "", "http://searxng.local", 10, 300);

        adapter.search(request);

        ArgumentCaptor<HttpRequest> captor =
                ArgumentCaptor.forClass(HttpRequest.class);
        verify(transport).sendBounded(captor.capture(), any(Duration.class), anyInt());
        String uri = captor.getValue().uri().toString();
        assertThat(uri).contains("q=hello+world");
        assertThat(uri).contains("format=json");
        assertThat(uri).contains("pageno=1");
    }

    @Test
    @SuppressWarnings("unchecked")
    void resultsLimitedToMaxResults() throws Exception {
        String responseBody = """
                {"results":[{"title":"A","url":"https://a.test","content":"a"},\
                {"title":"B","url":"https://b.test","content":"b"},\
                {"title":"C","url":"https://c.test","content":"c"}]}""";

        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn(responseBody);
        doReturn(mockResponse).when(transport).sendBounded(any(HttpRequest.class), any(Duration.class), anyInt());

        WebSearchRequest request = new WebSearchRequest(
                "test", 2, "", "http://searxng.local", 10, 300);

        List<WebSearchResult> results = adapter.search(request).hits();

        assertThat(results).hasSize(2);
    }


    @Test
    @SuppressWarnings("unchecked")
    void forbiddenDoesNotAssumeAuthenticationFailureAndEngineFailuresStayDistinct() throws Exception {
        HttpResponse<String> response = mock(HttpResponse.class);
        doReturn(response).when(transport).sendBounded(any(), any(), anyInt());
        var request = new WebSearchRequest("test", 5, "", "https://example.org", 10, 300);
        when(response.statusCode()).thenReturn(403, 200);
        when(response.body()).thenReturn("<html>login</html>", "{\"results\":[]}",
                "{\"results\":[],\"unresponsive_engines\":[[\"engine\",\"timeout\"]]}");
        expectFailure(request, SearchFailure.Kind.SEARXNG_FORBIDDEN);
        expectFailure(request, SearchFailure.Kind.INVALID_RESPONSE);
        assertThat(adapter.search(request).hits()).isEmpty();
        expectFailure(request, SearchFailure.Kind.UNAVAILABLE);
    }

    private void expectFailure(WebSearchRequest request, SearchFailure.Kind kind) {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> adapter.search(request))
                .isInstanceOfSatisfying(SearchFailure.class, failure -> assertThat(failure.kind()).isEqualTo(kind));
    }
}
