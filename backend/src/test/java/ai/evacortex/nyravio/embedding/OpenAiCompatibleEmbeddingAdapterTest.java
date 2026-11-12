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
package ai.evacortex.nyravio.embedding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class OpenAiCompatibleEmbeddingAdapterTest {

    private HttpServer server;
    private String baseUrl;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.start();
        baseUrl = "http://localhost:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void encode_singleText_returnVector() {
        stubEmbeddingResponse("""
                {"data":[{"index":0,"embedding":[0.1,0.2,0.3]}]}
                """);

        OpenAiCompatibleEmbeddingAdapter adapter = createAdapter(3);
        float[] result = adapter.encode("hello");

        assertThat(result).hasSize(3);
        assertThat(result[0]).isEqualTo(0.1f);
        assertThat(result[1]).isEqualTo(0.2f);
        assertThat(result[2]).isEqualTo(0.3f);
    }

    @Test
    void encodeBatch_multipleTexts_returnsOrderedResults() {
        stubEmbeddingResponse("""
                {"data":[
                    {"index":1,"embedding":[0.4,0.5,0.6]},
                    {"index":0,"embedding":[0.1,0.2,0.3]}
                ]}
                """);

        OpenAiCompatibleEmbeddingAdapter adapter = createAdapter(3);
        List<float[]> results = adapter.encodeBatch(List.of("first", "second"));

        assertThat(results).hasSize(2);
        assertThat(results.get(0)[0]).isEqualTo(0.1f);
        assertThat(results.get(1)[0]).isEqualTo(0.4f);
    }

    @Test
    void encodeBatch_emptyList_returnsEmpty() {
        OpenAiCompatibleEmbeddingAdapter adapter = createAdapter(3);
        List<float[]> results = adapter.encodeBatch(List.of());
        assertThat(results).isEmpty();
    }

    @Test
    void encodeBatch_dimensionMismatch_returnsNullEntry() {
        stubEmbeddingResponse("""
                {"data":[{"index":0,"embedding":[0.1,0.2]}]}
                """);

        // Adapter expects 3 dimensions but response has 2
        OpenAiCompatibleEmbeddingAdapter adapter = createAdapter(3);
        List<float[]> results = adapter.encodeBatch(List.of("text"));

        assertThat(results).hasSize(1);
        assertThat(results.get(0)).isNull();
    }

    @Test
    void encodeBatch_apiErrorResponse_throwsEmbeddingException() {
        stubEmbeddingResponse("""
                {"error":{"message":"Rate limit exceeded"}}
                """);

        OpenAiCompatibleEmbeddingAdapter adapter = createAdapter(3, 0);

        assertThatThrownBy(() -> adapter.encodeBatch(List.of("text")))
                .isInstanceOf(EmbeddingException.class)
                .hasMessageContaining("Embedding provider returned an error");
    }

    @Test
    void encodeBatch_missingDataArray_throwsEmbeddingException() {
        stubEmbeddingResponse("""
                {"usage":{"total_tokens":5}}
                """);

        OpenAiCompatibleEmbeddingAdapter adapter = createAdapter(3, 0);

        assertThatThrownBy(() -> adapter.encodeBatch(List.of("text")))
                .isInstanceOf(EmbeddingException.class)
                .hasMessageContaining("missing 'data' array");
    }

    @Test
    void encodeBatch_partialResults_nullsForMissingIndices() {
        // Response has index 0 and 2, but not 1
        stubEmbeddingResponse("""
                {"data":[
                    {"index":0,"embedding":[0.1,0.2,0.3]},
                    {"index":2,"embedding":[0.7,0.8,0.9]}
                ]}
                """);

        OpenAiCompatibleEmbeddingAdapter adapter = createAdapter(3);
        List<float[]> results = adapter.encodeBatch(List.of("a", "b", "c"));

        assertThat(results).hasSize(3);
        assertThat(results.get(0)).isNotNull();
        assertThat(results.get(1)).isNull();
        assertThat(results.get(2)).isNotNull();
    }

    @Test
    void encode_nullResultFromBatch_throwsEmbeddingException() {
        // Dimension mismatch causes null result
        stubEmbeddingResponse("""
                {"data":[{"index":0,"embedding":[0.1]}]}
                """);

        OpenAiCompatibleEmbeddingAdapter adapter = createAdapter(3);

        assertThatThrownBy(() -> adapter.encode("text"))
                .isInstanceOf(EmbeddingException.class)
                .hasMessageContaining("Encoding returned no result");
    }

    @Test
    void callWithRetry_retriesOnFailure() {
        AtomicInteger callCount = new AtomicInteger();
        server.createContext("/v1/embeddings", exchange -> {
            int count = callCount.incrementAndGet();
            if (count <= 1) {
                exchange.sendResponseHeaders(500, 0);
                exchange.getResponseBody().close();
            } else {
                String response = """
                        {"data":[{"index":0,"embedding":[0.1,0.2,0.3]}]}
                        """;
                byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(bytes);
                }
            }
        });

        // maxRetries=1 means 2 attempts total
        OpenAiCompatibleEmbeddingAdapter adapter = createAdapter(3, 1);
        float[] result = adapter.encode("test");

        assertThat(result).hasSize(3);
        assertThat(callCount.get()).isEqualTo(2);
    }

    @Test
    void callWithRetry_exhaustsRetries_throwsEmbeddingException() {
        server.createContext("/v1/embeddings", exchange -> {
            exchange.sendResponseHeaders(500, 0);
            exchange.getResponseBody().close();
        });

        OpenAiCompatibleEmbeddingAdapter adapter = createAdapter(3, 0);

        assertThatThrownBy(() -> adapter.encode("test"))
                .isInstanceOf(EmbeddingException.class)
                .hasMessageContaining("failed after 1 attempts");
    }

    @Test
    void dimensions_returnsConfiguredValue() {
        OpenAiCompatibleEmbeddingAdapter adapter = createAdapter(1536);
        assertThat(adapter.dimensions()).isEqualTo(1536);
    }

    @Test
    void encodeBatch_invalidIndex_skipped() {
        // Index 99 is out of range for a single-element batch
        stubEmbeddingResponse("""
                {"data":[{"index":99,"embedding":[0.1,0.2,0.3]}]}
                """);

        OpenAiCompatibleEmbeddingAdapter adapter = createAdapter(3);
        List<float[]> results = adapter.encodeBatch(List.of("text"));

        assertThat(results).hasSize(1);
        assertThat(results.get(0)).isNull();
    }

    @Test
    void encodeBatch_missingEmbeddingNode_skipped() {
        stubEmbeddingResponse("""
                {"data":[{"index":0}]}
                """);

        OpenAiCompatibleEmbeddingAdapter adapter = createAdapter(3);
        List<float[]> results = adapter.encodeBatch(List.of("text"));

        assertThat(results).hasSize(1);
        assertThat(results.get(0)).isNull();
    }

    @Test
    void encodeBatch_errorNodeWithoutMessage_usesToString() {
        stubEmbeddingResponse("""
                {"error":{"type":"server_error","code":500}}
                """);

        OpenAiCompatibleEmbeddingAdapter adapter = createAdapter(3, 0);

        assertThatThrownBy(() -> adapter.encodeBatch(List.of("text")))
                .isInstanceOf(EmbeddingException.class)
                .hasMessageContaining("Embedding provider returned an error");
    }

    private OpenAiCompatibleEmbeddingAdapter createAdapter(int dimensions) {
        return createAdapter(dimensions, 0);
    }

    private OpenAiCompatibleEmbeddingAdapter createAdapter(int dimensions, int maxRetries) {
        return new OpenAiCompatibleEmbeddingAdapter(
                baseUrl, "text-embedding-3-small", dimensions,
                10, maxRetries, objectMapper);
    }

    private void stubEmbeddingResponse(String responseJson) {
        server.createContext("/v1/embeddings", exchange -> {
            byte[] bytes = responseJson.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
    }
}
