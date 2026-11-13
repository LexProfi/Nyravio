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
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Nested;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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
    private HttpClient httpClient;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private SearxngSearchAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new SearxngSearchAdapter(objectMapper, httpClient);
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
        doReturn(mockResponse).when(httpClient).send(any(), any());

        WebSearchRequest request = new WebSearchRequest(
                "test query", 5, "", "http://searxng.local", 10, 300);

        List<WebSearchResult> results = adapter.search(request);

        assertThat(results).hasSize(2);
        assertThat(results.get(0).title()).isEqualTo("First");
        assertThat(results.get(1).url()).isEqualTo("https://second.com");
    }

    @Test
    @SuppressWarnings("unchecked")
    void httpErrorReturnsEmptyList() throws Exception {
        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(500);
        doReturn(mockResponse).when(httpClient).send(any(), any());

        WebSearchRequest request = new WebSearchRequest(
                "test", 5, "", "http://searxng.local", 10, 300);

        List<WebSearchResult> results = adapter.search(request);

        assertThat(results).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void noResultsKeyReturnsEmptyList() throws Exception {
        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn("{}");
        doReturn(mockResponse).when(httpClient).send(any(), any());

        WebSearchRequest request = new WebSearchRequest(
                "test", 5, "", "http://searxng.local", 10, 300);

        List<WebSearchResult> results = adapter.search(request);

        assertThat(results).isEmpty();
    }

    @Test
    void missingBaseUrlReturnsEmptyList() {
        WebSearchRequest request = new WebSearchRequest(
                "test", 5, "", null, 10, 300);

        List<WebSearchResult> results = adapter.search(request);

        assertThat(results).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void queryIsUrlEncoded() throws Exception {
        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn("{\"results\":[]}");
        doReturn(mockResponse).when(httpClient).send(any(), any());

        WebSearchRequest request = new WebSearchRequest(
                "hello world", 5, "", "http://searxng.local", 10, 300);

        adapter.search(request);

        ArgumentCaptor<HttpRequest> captor =
                ArgumentCaptor.forClass(HttpRequest.class);
        verify(httpClient).send(captor.capture(), any());
        String uri = captor.getValue().uri().toString();
        assertThat(uri).contains("q=hello+world");
        assertThat(uri).contains("format=json");
        assertThat(uri).contains("pageno=1");
    }

    @Test
    @SuppressWarnings("unchecked")
    void resultsLimitedToMaxResults() throws Exception {
        String responseBody = """
                {"results":[{"title":"A","url":"a","content":"a"},\
                {"title":"B","url":"b","content":"b"},\
                {"title":"C","url":"c","content":"c"}]}""";

        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn(responseBody);
        doReturn(mockResponse).when(httpClient).send(any(), any());

        WebSearchRequest request = new WebSearchRequest(
                "test", 2, "", "http://searxng.local", 10, 300);

        List<WebSearchResult> results = adapter.search(request);

        assertThat(results).hasSize(2);
    }

    @Nested
    class IsAllowedUrl {

        @Test
        void rejectsLocalhost() {
            assertThat(SearxngSearchAdapter.isAllowedUrl("http://localhost:8080/search")).isFalse();
        }

        @Test
        void rejectsLoopback127() {
            assertThat(SearxngSearchAdapter.isAllowedUrl("http://127.0.0.1:8080")).isFalse();
        }

        @Test
        void rejects10Network() {
            assertThat(SearxngSearchAdapter.isAllowedUrl("http://10.0.0.5:8080")).isFalse();
        }

        @Test
        void rejects172PrivateRange() {
            assertThat(SearxngSearchAdapter.isAllowedUrl("http://172.16.0.1:8080")).isFalse();
            assertThat(SearxngSearchAdapter.isAllowedUrl("http://172.31.255.255")).isFalse();
        }

        @Test
        void rejects192_168() {
            assertThat(SearxngSearchAdapter.isAllowedUrl("http://192.168.1.1")).isFalse();
        }

        @Test
        void rejectsAwsMetadata() {
            assertThat(SearxngSearchAdapter.isAllowedUrl("http://169.254.169.254/latest")).isFalse();
        }

        @Test
        void rejectsGoogleMetadata() {
            assertThat(SearxngSearchAdapter.isAllowedUrl("http://metadata.google.internal")).isFalse();
        }

        @Test
        void rejectsFileScheme() {
            assertThat(SearxngSearchAdapter.isAllowedUrl("file:///etc/shadow")).isFalse();
        }

        @Test
        void rejectsMalformedUri() {
            assertThat(SearxngSearchAdapter.isAllowedUrl("garbage")).isFalse();
        }

        @Test
        void allowsExternalHttps() {
            assertThat(SearxngSearchAdapter.isAllowedUrl("https://searx.example.com/search")).isTrue();
        }

        @Test
        void allows172OutsidePrivateRange() {
            assertThat(SearxngSearchAdapter.isAllowedUrl("http://172.15.0.1/search")).isTrue();
            assertThat(SearxngSearchAdapter.isAllowedUrl("http://172.32.0.1/search")).isTrue();
        }
    }
}
