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
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.net.OutboundEndpointValidator;
import ai.evacortex.nyravio.net.SsrfSafeTransport;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class SearchHttpContractTest {
    record Exchange(String method, String path, String query, String auth, String token, String body) {}

    @Test
    void sendsProviderSpecificAuthenticationAndEncodedQueries() throws Exception {
        var json = new ObjectMapper();
        var requests = new java.util.concurrent.CopyOnWriteArrayList<Exchange>();
        var receiver = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        receiver.createContext("/", exchange -> {
            var headers = exchange.getRequestHeaders();
            var uri = exchange.getRequestURI();
            requests.add(new Exchange(exchange.getRequestMethod(), uri.getPath(), uri.getRawQuery(),
                    headers.getFirst("Authorization"), headers.getFirst("X-Subscription-Token"),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            String hit = """
                    {"title":"Ice","url":"https://example.org","content":"summary"}""";
            String body = switch (uri.getPath()) {
                case "/customsearch/v1" -> "{\"items\":[" + hit.replace("url", "link").replace("content", "snippet") + "]}";
                case "/res/v1/web/search" -> "{\"web\":{\"results\":[" + hit.replace("content", "description") + "]}}";
                default -> "{\"results\":[" + hit + "],\"unresponsive_engines\":[[\"other\",\"timeout\"]]}";
            };
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var out = exchange.getResponseBody()) { out.write(bytes); }
        });
        receiver.start();
        try (var client = HttpClient.newHttpClient()) {
            var transport = mock(SsrfSafeTransport.class);
            var hosts = new ArrayList<String>();
            when(transport.sendBounded(any(), any(), anyInt())).thenAnswer(invocation -> {
                HttpRequest original = invocation.getArgument(0);
                hosts.add(original.uri().getHost());
                var local = HttpRequest.newBuilder(original, (key, value) -> true)
                        .uri(URI.create("http://127.0.0.1:" + receiver.getAddress().getPort()
                                + original.uri().getRawPath() + (original.uri().getRawQuery() == null
                                ? "" : "?" + original.uri().getRawQuery()))).build();
                return client.send(local, HttpResponse.BodyHandlers.ofString());
            });
            var validator = mock(OutboundEndpointValidator.class);
            for (WebSearchProviderAdapter adapter : List.of(new TavilySearchAdapter(json, validator, transport),
                    new BraveSearchAdapter(json, transport), new GoogleCseSearchAdapter(json, transport),
                    new SearxngSearchAdapter(json, validator, transport))) {
                String provider = adapter.providerName();
                var request = new WebSearchRequest("Лёд & +", 20, provider.equals("google_cse") ? "test:cx" : "test",
                        provider.equals("searxng") ? "https://search.example" : null, 3, 100);
                assertThat(adapter.search(request).hits()).containsExactly(new WebSearchResult("Ice", "https://example.org", "summary"));
            }
            assertThat(hosts).containsExactly("api.tavily.com", "api.search.brave.com", "www.googleapis.com", "search.example");
            assertThat(requests).hasSize(4);
            var first = requests.getFirst();
            assertThat(first.method()).isEqualTo("POST");
            assertThat(first.path()).isEqualTo("/search");
            assertThat(first.auth()).isEqualTo("Bearer test");
            assertThat(json.readTree(first.body()).path("query").asString()).isEqualTo("Лёд & +");
            assertThat(json.readTree(first.body()).path("max_results").asInt()).isEqualTo(20);
            for (var request : requests.subList(1, 4)) {
                assertThat(request.method()).isEqualTo("GET");
                assertThat(request.auth()).isNull();
                assertThat(request.query()).contains("q=%D0%9B%D1%91%D0%B4+%26+%2B");
            }
            assertThat(requests.get(1).token()).isEqualTo("test");
            assertThat(requests.get(1).query()).contains("count=20");
            assertThat(requests.get(2).query()).contains("key=test", "cx=cx", "num=10");
            assertThat(requests.get(3).query()).contains("format=json", "pageno=1").doesNotContain("test");
            assertThat(requests.get(3).token()).isNull();
        } finally {
            receiver.stop(0);
        }
    }
}
