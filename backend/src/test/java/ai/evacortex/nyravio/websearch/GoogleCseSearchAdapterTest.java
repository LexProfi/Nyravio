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
class GoogleCseSearchAdapterTest {

    @Mock
    private SsrfSafeTransport transport;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private GoogleCseSearchAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new GoogleCseSearchAdapter(objectMapper, transport);
    }

    @Test
    void providerNameIsGoogleCse() {
        assertThat(adapter.providerName()).isEqualTo("google_cse");
    }

    @Test
    @SuppressWarnings("unchecked")
    void successfulSearchParsesItemsArray() throws Exception {
        String responseBody = """
                {"items":[{"title":"Google Result",\
                "link":"https://google.example.com",\
                "snippet":"Google snippet text"}]}""";

        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn(responseBody);
        when(transport.sendBounded(any(), any(), anyInt())).thenReturn(mockResponse);

        WebSearchRequest request = new WebSearchRequest(
                "test", 5, "mykey:mycx", null, 10, 300);

        List<WebSearchResult> results = adapter.search(request).hits();

        assertThat(results).hasSize(1);
        assertThat(results.getFirst().title()).isEqualTo("Google Result");
        assertThat(results.getFirst().url())
                .isEqualTo("https://google.example.com");
        assertThat(results.getFirst().content())
                .isEqualTo("Google snippet text");
    }

    @Test
    @SuppressWarnings("unchecked")
    void maxResultsCappedAt10() throws Exception {
        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn("{\"items\":[]}");
        when(transport.sendBounded(any(), any(), anyInt())).thenReturn(mockResponse);

        WebSearchRequest request = new WebSearchRequest(
                "test", 25, "mykey:mycx", null, 10, 300);

        adapter.search(request);

        ArgumentCaptor<HttpRequest> captor =
                ArgumentCaptor.forClass(HttpRequest.class);
        verify(transport).sendBounded(captor.capture(), any(Duration.class), anyInt());
        String uri = captor.getValue().uri().toString();
        assertThat(uri).contains("num=10");
    }

    @Test
    void parseCredentialSplitsKeyCx() {
        String[] parts = GoogleCseSearchAdapter.parseCredential(
                "api-key:search-engine-id");
        assertThat(parts).isNotNull();
        assertThat(parts[0]).isEqualTo("api-key");
        assertThat(parts[1]).isEqualTo("search-engine-id");
    }

    @Test
    void parseCredentialHandlesColonInCx() {
        String[] parts = GoogleCseSearchAdapter.parseCredential(
                "key:cx:with:colons");
        assertThat(parts).isNotNull();
        assertThat(parts[0]).isEqualTo("key");
        assertThat(parts[1]).isEqualTo("cx:with:colons");
    }

    @Test
    void parseCredentialRejectsInvalid() {
        assertThat(GoogleCseSearchAdapter.parseCredential(null)).isNull();
        assertThat(GoogleCseSearchAdapter.parseCredential("")).isNull();
        assertThat(GoogleCseSearchAdapter.parseCredential("nocolon"))
                .isNull();
        assertThat(GoogleCseSearchAdapter.parseCredential(":nocx"))
                .isNull();
        assertThat(GoogleCseSearchAdapter.parseCredential("nokey:"))
                .isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void httpErrorReportsFailure() throws Exception {
        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(400);
        when(transport.sendBounded(any(), any(), anyInt())).thenReturn(mockResponse);

        WebSearchRequest request = new WebSearchRequest(
                "test", 5, "key:cx", null, 10, 300);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> adapter.search(request))
                .isInstanceOf(SearchFailure.class);
    }

    @Test
    void invalidCredentialReportsFailure() {
        WebSearchRequest request = new WebSearchRequest(
                "test", 5, "no-colon", null, 10, 300);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> adapter.search(request))
                .isInstanceOf(SearchFailure.class);
    }
}
