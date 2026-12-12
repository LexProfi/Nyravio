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
package ai.evacortex.nyravio.toolserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.llm.AuthStrategy;
import ai.evacortex.nyravio.llm.ExecutionControl;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Flow;
import java.util.concurrent.ScheduledExecutorService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.invocation.InvocationOnMock;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class McpTransportTest {

    private HttpClient httpClient;
    private ObjectMapper objectMapper;
    private ScheduledExecutorService testWatchdog;

    @BeforeEach
    void setUp() {
        httpClient = mock(HttpClient.class);
        objectMapper = new ObjectMapper();
        testWatchdog = Executors.newSingleThreadScheduledExecutor();
    }

    private McpTransport createTransport(ToolServerAuth auth) {
        return new McpTransport(
                httpClient,
                "http://localhost:9090/mcp",
                auth,
                objectMapper,
                Duration.ofSeconds(30),
                Runnable::run,
                testWatchdog);
    }

    @SuppressWarnings("unchecked")
    private HttpResponse<InputStream> mockResponse(
            int statusCode, String contentType, String body) {
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(statusCode);
        when(response.body()).thenReturn(new ByteArrayInputStream(
                body.getBytes(StandardCharsets.UTF_8)));

        HttpHeaders headers = mock(HttpHeaders.class);
        when(headers.firstValue("Content-Type"))
                .thenReturn(Optional.of(contentType));
        when(headers.firstValue(McpJsonRpc.HEADER_SESSION_ID))
                .thenReturn(Optional.empty());
        when(response.headers()).thenReturn(headers);

        return response;
    }

    @SuppressWarnings("unchecked")
    private void setupHttpClient(HttpResponse<InputStream> response)
            throws Exception {
        when(httpClient.send(any(HttpRequest.class),
                any(HttpResponse.BodyHandler.class)))
                .thenAnswer(inv -> withRequestId(response, inv.getArgument(0)));
    }

    /**
     * Test fixtures use a placeholder ID. Wire the actual dynamically
     * generated JSON-RPC request ID to preserve protocol correlation.
     */
    @SuppressWarnings("unchecked")
    private HttpResponse<InputStream> withRequestId(
            HttpResponse<InputStream> original, HttpRequest request)
            throws Exception {
        String raw = new String(original.body().readAllBytes(),
                StandardCharsets.UTF_8);
        JsonNode sent = objectMapper.readTree(extractRequestBody(request));
        JsonNode requestId = sent.get("id");
        if (requestId != null) {
            String placeholder = "\"id\":\"1\"";
            String correlated = "\"id\":\"" + requestId.asString() + "\"";
            raw = raw.replace(placeholder, correlated);
        }
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        doReturn(original.statusCode()).when(response).statusCode();
        doReturn(original.headers()).when(response).headers();
        doReturn(new ByteArrayInputStream(raw.getBytes(StandardCharsets.UTF_8)))
                .when(response).body();
        return response;
    }

    @Test
    void missingMcpBearerCredentialFailsBeforeNetworkRequest() {
        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.BEARER_TOKEN, null, null));
        assertThatThrownBy(() -> transport.sendRequest(
                "tools/list", objectMapper.createObjectNode()).join())
                .hasRootCauseInstanceOf(IllegalStateException.class);
        org.mockito.Mockito.verifyNoInteractions(httpClient);
    }

    @Test
    void customAuthCannotOverrideProtocolVersionHeader() {
        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.CUSTOM_HEADER,
                        "attacker-token", "MCP-Protocol-Version"));
        assertThatThrownBy(() -> transport.sendRequest(
                "tools/list", objectMapper.createObjectNode()).join())
                .hasRootCauseInstanceOf(IllegalArgumentException.class);
        org.mockito.Mockito.verifyNoInteractions(httpClient);
    }

    @Test
    void structuredModernHttp400RetainsOnlyJsonRpcCode() throws Exception {
        McpTransport transport = createTransport(new ToolServerAuth(
                AuthStrategy.NONE, null, null));
        setupHttpClient(mockResponse(400, "application/json",
                "{\"jsonrpc\":\"2.0\",\"id\":\"1\","
                        + "\"error\":{\"code\":-32020,\"message\":\"secret-password\"}}"));
        assertThatThrownBy(() -> transport.sendRequest(
                "server/discover", objectMapper.createObjectNode()).join())
                .hasMessageContaining("JSON-RPC error -32020")
                .hasMessageNotContaining("secret-password");
    }

    @Test
    void remoteHttpErrorBodyIsNotIncludedInException() throws Exception {
        McpTransport transport = createTransport(new ToolServerAuth(
                AuthStrategy.NONE, null, null));
        setupHttpClient(mockResponse(403, "application/json",
                "ACCESS_DENIED secret-replayed-by-untrusted-server"));
        assertThatThrownBy(() -> transport.sendRequest(
                "tools/list", objectMapper.createObjectNode()).join())
                .hasRootCauseInstanceOf(McpTransportException.class)
                .hasMessageNotContaining("secret-replayed-by-untrusted-server");
    }

    @Test
    void reservedHopByHopAuthHeaderNeverGoesOnWire() {
        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.CUSTOM_HEADER,
                        "token", "Connection"));
        assertThatThrownBy(() -> transport.sendRequest(
                "tools/list", objectMapper.createObjectNode()).join())
                .hasRootCauseInstanceOf(IllegalArgumentException.class);
        org.mockito.Mockito.verifyNoInteractions(httpClient);
    }

    @Test
    void rejectedInitializedNotificationFailsClosed() throws Exception {
        McpTransport transport = createTransport(new ToolServerAuth(
                AuthStrategy.NONE, null, null));
        setupHttpClient(mockResponse(401, "text/plain", "unauthorized"));
        assertThatThrownBy(() -> transport.sendNotification(
                "notifications/initialized", objectMapper.createObjectNode()))
                .isInstanceOf(McpTransportException.class)
                .hasMessageContaining("HTTP 401");
    }

    @Test
    void modernToolCallMirrorsSchemaAnnotatedArgumentsIntoHeaders() throws Exception {
        McpTransport transport = createTransport(new ToolServerAuth(
                AuthStrategy.NONE, null, null));
        transport.setModernProtocol(true);
        var schema = objectMapper.createObjectNode().put("type", "object");
        schema.putObject("properties").putObject("region")
                .put("type", "string").put("x-mcp-header", "Region");
        transport.updateToolHeaderMappings(java.util.List.of(
                new McpJsonRpc.ToolInfo("check_stock", "Stock", schema)));
        setupHttpClient(mockResponse(200, "application/json",
                "{\"jsonrpc\":\"2.0\",\"id\":\"1\",\"result\":{}}"));
        var params = objectMapper.createObjectNode();
        params.put("name", "check_stock");
        params.putObject("arguments").put("region", " us-west1 ");
        transport.sendRequest("tools/call", params).join();
        ArgumentCaptor<HttpRequest> capture =
                ArgumentCaptor.forClass(HttpRequest.class);
        org.mockito.Mockito.verify(httpClient).send(capture.capture(),
                any(HttpResponse.BodyHandler.class));
        assertThat(capture.getValue().headers()
                .firstValue("Mcp-Param-Region"))
                .contains(McpHeaderPolicy.encode(" us-west1 "));
        assertThat(capture.getValue().headers().firstValue("Mcp-Name"))
                .contains("check_stock");
    }

    @Test
    void modernRequestsCarryStatelessHeadersAndPerCallMetadata() throws Exception {
        McpTransport transport = createTransport(new ToolServerAuth(
                AuthStrategy.NONE, null, null));
        transport.setModernProtocol(true);
        HttpResponse<InputStream> result = mockResponse(200, "application/json",
                "{\"jsonrpc\":\"2.0\",\"id\":\"1\",\"result\":{}}");
        setupHttpClient(result);
        var args = objectMapper.createObjectNode();
        args.put("name", "safe-tool");
        args.set("arguments", objectMapper.createObjectNode());
        transport.sendRequest("tools/call", args).join();

        ArgumentCaptor<HttpRequest> request =
                ArgumentCaptor.forClass(HttpRequest.class);
        org.mockito.Mockito.verify(httpClient).send(request.capture(),
                any(HttpResponse.BodyHandler.class));
        var sent = request.getValue();
        assertThat(sent.headers().firstValue("MCP-Protocol-Version"))
                .contains("2026-07-28");
        assertThat(sent.headers().firstValue("Mcp-Method"))
                .contains("tools/call");
        assertThat(sent.headers().firstValue("Mcp-Name"))
                .contains("safe-tool");
        JsonNode json = objectMapper.readTree(extractRequestBody(sent));
        assertThat(json.path("params").path("_meta")
                .path("io.modelcontextprotocol/protocolVersion").asString())
                .isEqualTo("2026-07-28");
    }

    @Test
    void negotiatedLegacyVersionIsSentOnFollowupToolRequests() throws Exception {
        McpTransport transport = createTransport(new ToolServerAuth(
                AuthStrategy.NONE, null, null));
        transport.setLegacyProtocolVersion("2025-06-18");
        HttpResponse<InputStream> result = mockResponse(200, "application/json",
                "{\"jsonrpc\":\"2.0\",\"id\":\"1\",\"result\":{}}");
        setupHttpClient(result);
        transport.sendRequest("tools/list", objectMapper.createObjectNode()).join();

        ArgumentCaptor<HttpRequest> request =
                ArgumentCaptor.forClass(HttpRequest.class);
        org.mockito.Mockito.verify(httpClient).send(request.capture(),
                any(HttpResponse.BodyHandler.class));
        assertThat(request.getValue().headers().firstValue("MCP-Protocol-Version"))
                .contains("2025-06-18");
        assertThat(request.getValue().headers().firstValue("Mcp-Method")).isEmpty();
    }

    @Test
    void renegotiationClearsLegacyVersionAndSessionHeaders() throws Exception {
        McpTransport transport = createTransport(new ToolServerAuth(
                AuthStrategy.NONE, null, null));
        transport.setLegacyProtocolVersion("2025-06-18");
        transport.updateSessionId("old-legacy-session");
        transport.setModernProtocol(true);
        transport.setModernProtocol(false);

        setupHttpClient(mockResponse(200, "application/json",
                "{\"jsonrpc\":\"2.0\",\"id\":\"1\",\"result\":{}}"));
        transport.sendRequest("tools/list", objectMapper.createObjectNode()).join();

        ArgumentCaptor<HttpRequest> request =
                ArgumentCaptor.forClass(HttpRequest.class);
        org.mockito.Mockito.verify(httpClient).send(request.capture(),
                any(HttpResponse.BodyHandler.class));
        assertThat(request.getValue().headers()
                .firstValue("MCP-Protocol-Version")).isEmpty();
        assertThat(request.getValue().headers()
                .firstValue(McpJsonRpc.HEADER_SESSION_ID)).isEmpty();
        assertThat(transport.getSessionId()).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void cancellationAbortsInFlightMcpHttpRequest() {
        CompletableFuture<HttpResponse<InputStream>> network =
                new CompletableFuture<>();
        when(httpClient.sendAsync(any(HttpRequest.class),
                any(HttpResponse.BodyHandler.class))).thenReturn(network);
        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));
        ExecutionControl control =
                new ExecutionControl(Instant.now().plusSeconds(60));

        CompletableFuture<JsonNode> result = transport.sendRequest(
                "tools/call", objectMapper.createObjectNode(),
                Duration.ofSeconds(30), control);
        control.cancel();

        assertThat(network.isCancelled()).isTrue();
        assertThat(result.isCancelled() || result.isCompletedExceptionally())
                .isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void cancelledExecutionCannotStartNewNetworkRequest() {
        ExecutionControl control =
                new ExecutionControl(Instant.now().plusSeconds(60));
        control.cancel();
        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));

        assertThatThrownBy(() -> transport.sendRequest(
                "tools/call", objectMapper.createObjectNode(),
                Duration.ofSeconds(30), control).join())
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(McpTransportException.class);
        org.mockito.Mockito.verify(httpClient, org.mockito.Mockito.never())
                .sendAsync(any(HttpRequest.class),
                        any(HttpResponse.BodyHandler.class));
    }

    @Test
    void sendRequestWithJsonResponse() throws Exception {
        String json = "{\"jsonrpc\":\"2.0\",\"result\":{\"status\":\"ok\"},\"id\":\"1\"}";
        HttpResponse<InputStream> response =
                mockResponse(200, "application/json", json);
        setupHttpClient(response);

        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));

        JsonNode result = transport.sendRequest(
                "test/method", null).join();

        assertThat(result.get("status").asString()).isEqualTo("ok");
    }

    @SuppressWarnings("unchecked")
    private HttpResponse<InputStream> buildSseResponse(
            InvocationOnMock invocation, String resultJson) throws Exception {
        HttpRequest req = invocation.getArgument(0);
        String body = extractRequestBody(req);
        JsonNode parsed = objectMapper.readTree(body);
        String requestId = parsed.get("id").asString();

        String sseBody = "data: {\"jsonrpc\":\"2.0\",\"result\":"
                + resultJson + ",\"id\":\"" + requestId + "\"}\n\n";

        HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(new ByteArrayInputStream(
                sseBody.getBytes(StandardCharsets.UTF_8)));

        HttpHeaders headers = mock(HttpHeaders.class);
        when(headers.firstValue("Content-Type"))
                .thenReturn(Optional.of("text/event-stream"));
        when(headers.firstValue(McpJsonRpc.HEADER_SESSION_ID))
                .thenReturn(Optional.empty());
        when(response.headers()).thenReturn(headers);
        return response;
    }

    private String extractRequestBody(HttpRequest req) {
        return req.bodyPublisher()
                .map(pub -> {
                    var cf = new java.util.concurrent.CompletableFuture
                            <String>();
                    pub.subscribe(new Flow.Subscriber<>() {
                        private final java.util.List<byte[]> chunks =
                                new java.util.ArrayList<>();

                        @Override
                        public void onSubscribe(
                                Flow.Subscription s) {
                            s.request(Long.MAX_VALUE);
                        }

                        @Override
                        public void onNext(
                                java.nio.ByteBuffer item) {
                            byte[] arr = new byte[item.remaining()];
                            item.get(arr);
                            chunks.add(arr);
                        }

                        @Override
                        public void onError(Throwable t) {
                            cf.completeExceptionally(t);
                        }

                        @Override
                        public void onComplete() {
                            int total = chunks.stream()
                                    .mapToInt(a -> a.length).sum();
                            byte[] all = new byte[total];
                            int pos = 0;
                            for (byte[] c : chunks) {
                                System.arraycopy(
                                        c, 0, all, pos, c.length);
                                pos += c.length;
                            }
                            cf.complete(new String(
                                    all, StandardCharsets.UTF_8));
                        }
                    });
                    return cf.join();
                })
                .orElse("");
    }

    @Test
    @SuppressWarnings("unchecked")
    void sendRequestWithSseResponse() throws Exception {
        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));

        when(httpClient.send(any(HttpRequest.class),
                any(HttpResponse.BodyHandler.class)))
                .thenAnswer(inv ->
                        buildSseResponse(inv, "{\"value\":42}"));

        JsonNode result = transport.sendRequest(
                "test/method", null).join();

        assertThat(result.get("value").asInt()).isEqualTo(42);
    }

    @Test
    @SuppressWarnings("unchecked")
    void sendRequestAppliesBearerAuth() throws Exception {
        String json = "{\"jsonrpc\":\"2.0\",\"result\":{},\"id\":\"1\"}";
        HttpResponse<InputStream> response =
                mockResponse(200, "application/json", json);

        ArgumentCaptor<HttpRequest> captor =
                ArgumentCaptor.forClass(HttpRequest.class);
        when(httpClient.send(captor.capture(),
                any(HttpResponse.BodyHandler.class)))
                .thenAnswer(inv -> withRequestId(response, inv.getArgument(0)));

        McpTransport transport = createTransport(
                new ToolServerAuth(
                        AuthStrategy.BEARER_TOKEN, "my-token", null));

        transport.sendRequest("test/method", null).join();

        HttpRequest captured = captor.getValue();
        Optional<String> authHeader =
                captured.headers().firstValue("Authorization");
        assertThat(authHeader).isPresent();
        assertThat(authHeader.get()).isEqualTo("Bearer my-token");
    }

    @Test
    @SuppressWarnings("unchecked")
    void sendRequestAppliesCustomHeaderAuth() throws Exception {
        String json = "{\"jsonrpc\":\"2.0\",\"result\":{},\"id\":\"1\"}";
        HttpResponse<InputStream> response =
                mockResponse(200, "application/json", json);

        ArgumentCaptor<HttpRequest> captor =
                ArgumentCaptor.forClass(HttpRequest.class);
        when(httpClient.send(captor.capture(),
                any(HttpResponse.BodyHandler.class)))
                .thenAnswer(inv -> withRequestId(response, inv.getArgument(0)));

        McpTransport transport = createTransport(
                new ToolServerAuth(
                        AuthStrategy.CUSTOM_HEADER,
                        "api-key-123",
                        "X-Custom-Key"));

        transport.sendRequest("test/method", null).join();

        HttpRequest captured = captor.getValue();
        Optional<String> customHeader =
                captured.headers().firstValue("X-Custom-Key");
        assertThat(customHeader).isPresent();
        assertThat(customHeader.get()).isEqualTo("api-key-123");
    }

    @Test
    @SuppressWarnings("unchecked")
    void sendRequestAppliesNoAuth() throws Exception {
        String json = "{\"jsonrpc\":\"2.0\",\"result\":{},\"id\":\"1\"}";
        HttpResponse<InputStream> response =
                mockResponse(200, "application/json", json);

        ArgumentCaptor<HttpRequest> captor =
                ArgumentCaptor.forClass(HttpRequest.class);
        when(httpClient.send(captor.capture(),
                any(HttpResponse.BodyHandler.class)))
                .thenAnswer(inv -> withRequestId(response, inv.getArgument(0)));

        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));

        transport.sendRequest("test/method", null).join();

        HttpRequest captured = captor.getValue();
        Optional<String> authHeader =
                captured.headers().firstValue("Authorization");
        assertThat(authHeader).isEmpty();
    }

    @Test
    void jsonRpcResponseFromAnotherRequestIsRejected() throws Exception {
        String wrong = "{\"jsonrpc\":\"2.0\",\"result\":{},\"id\":\"not-this-request\"}";
        setupHttpClient(mockResponse(200, "application/json", wrong));
        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));

        assertThatThrownBy(() ->
                transport.sendRequest("tools/list", null).join())
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(McpTransportException.class)
                .hasMessageContaining("mismatched");
    }

    @Test
    void oversizedMcpResponseIsRejectedBeforeJsonParsing() throws Exception {
        String huge = "{\"jsonrpc\":\"2.0\",\"result\":{\"payload\":\""
                + "x".repeat(2 * 1024 * 1024) + "\"},\"id\":\"1\"}";
        setupHttpClient(mockResponse(200, "application/json", huge));
        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));

        assertThatThrownBy(() ->
                transport.sendRequest("tools/list", null).join())
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(McpTransportException.class)
                .rootCause().hasMessageContaining("Response exceeds size limit");
    }

    @Test
    @SuppressWarnings("unchecked")
    void multilineSseResponseSupportsEventFrames() throws Exception {
        when(httpClient.send(any(HttpRequest.class),
                any(HttpResponse.BodyHandler.class)))
                .thenAnswer(inv -> {
                    HttpRequest req = inv.getArgument(0);
                    String id = objectMapper.readTree(
                            extractRequestBody(req)).path("id").asString();
                    String body = "event: message\n"
                            + "data: {\"jsonrpc\":\"2.0\",\n"
                            + "data: \"id\":\"" + id + "\",\"result\":{\"ok\":true}}\n\n";
                    return mockResponse(200, "text/event-stream", body);
                });
        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));

        assertThat(transport.sendRequest("tools/list", null)
                .join().path("ok").asBoolean()).isTrue();
    }

    @Test
    void redirectWithValidJsonRpcBodyCannotBeTreatedAsSuccess() throws Exception {
        String json = "{\"jsonrpc\":\"2.0\",\"result\":{\"ok\":true},\"id\":\"1\"}";
        setupHttpClient(mockResponse(302, "application/json", json));
        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));

        assertThatThrownBy(() -> transport.sendRequest("tools/call", null).join())
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(McpTransportException.class)
                .hasMessageContaining("HTTP 302");
    }

    @Test
    void acceptedButUncompletedRpcResponseIsNotSuccess() throws Exception {
        String json = "{\"jsonrpc\":\"2.0\",\"result\":{\"ok\":true},\"id\":\"1\"}";
        setupHttpClient(mockResponse(202, "application/json", json));
        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));

        assertThatThrownBy(() -> transport.sendRequest("tools/call", null).join())
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(McpTransportException.class)
                .hasMessageContaining("HTTP 202");
    }

    @Test
    void notificationRejectsHttpRedirect() throws Exception {
        setupHttpClient(mockResponse(301, "application/json", ""));
        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));

        assertThatThrownBy(() -> transport.sendNotification(
                "notifications/initialized", null))
                .isInstanceOf(McpTransportException.class)
                .hasMessageContaining("HTTP 301");
    }

    @Test
    void validJsonRpcBodyWithTextPlainMediaTypeIsRejected() throws Exception {
        String json = "{\"jsonrpc\":\"2.0\",\"result\":{\"ok\":true},\"id\":\"1\"}";
        setupHttpClient(mockResponse(200, "text/plain", json));
        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));

        assertThatThrownBy(() -> transport.sendRequest("tools/call", null).join())
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(McpTransportException.class)
                .hasMessageContaining("content type");
    }

    @Test
    void eventStreamMediaTypeIsCaseInsensitiveAndSupportsParameters() throws Exception {
        String sse = "data: {\"jsonrpc\":\"2.0\",\"result\":{\"ok\":true},\"id\":\"1\"}\n\n";
        setupHttpClient(mockResponse(200, "TEXT/EVENT-STREAM; charset=UTF-8", sse));
        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));

        assertThat(transport.sendRequest("tools/list", null)
                .join().path("ok").asBoolean()).isTrue();
    }

    @Test
    void sendRequestHttpErrorThrows() throws Exception {
        String errorBody = "Internal Server Error";
        HttpResponse<InputStream> response =
                mockResponse(500, "application/json", errorBody);
        setupHttpClient(response);

        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));

        assertThatThrownBy(() ->
                transport.sendRequest("test/method", null).join())
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(McpTransportException.class)
                .hasMessageContaining("HTTP 500");
    }

    @Test
    void sendRequestJsonRpcErrorThrows() throws Exception {
        String json = "{\"jsonrpc\":\"2.0\",\"error\":{\"code\":-32601,\"message\":\"Method not found\"},\"id\":\"1\"}";
        HttpResponse<InputStream> response =
                mockResponse(200, "application/json", json);
        setupHttpClient(response);

        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));

        assertThatThrownBy(() ->
                transport.sendRequest("test/method", null).join())
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(McpTransportException.class)
                .hasMessageContaining("JSON-RPC error -32601");
    }

    @Test
    void sendNotificationPropagatesTransportErrors() throws Exception {
        when(httpClient.send(any(HttpRequest.class),
                any(HttpResponse.BodyHandler.class)))
                .thenThrow(new RuntimeException("connection refused"));

        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));

        assertThatThrownBy(() -> transport.sendNotification(
                "notifications/test", null))
                .isInstanceOf(McpTransportException.class)
                .hasMessageContaining("Failed to send MCP notification");
    }

    @Test
    void sessionIdTrackedFromResponse() throws Exception {
        String json = "{\"jsonrpc\":\"2.0\",\"result\":{},\"id\":\"1\"}";

        @SuppressWarnings("unchecked")
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(new ByteArrayInputStream(
                json.getBytes(StandardCharsets.UTF_8)));

        HttpHeaders headers = mock(HttpHeaders.class);
        when(headers.firstValue("Content-Type"))
                .thenReturn(Optional.of("application/json"));
        when(headers.firstValue(McpJsonRpc.HEADER_SESSION_ID))
                .thenReturn(Optional.of("sess-abc-123"));
        when(response.headers()).thenReturn(headers);

        setupHttpClient(response);

        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));

        transport.sendRequest("initialize", null).join();

        assertThat(transport.getSessionId()).isEqualTo("sess-abc-123");
    }


    @Test
    void nonInitializeResponseCannotReplaceLegacySession() throws Exception {
        String json = "{\"jsonrpc\":\"2.0\",\"result\":{},\"id\":\"1\"}";
        @SuppressWarnings("unchecked")
        HttpResponse<InputStream> response = mockResponse(
                200, "application/json", json);
        HttpHeaders headers = mock(HttpHeaders.class);
        when(headers.firstValue("Content-Type"))
                .thenReturn(Optional.of("application/json"));
        when(headers.firstValue(McpJsonRpc.HEADER_SESSION_ID))
                .thenReturn(Optional.of("sess-forged"));
        when(response.headers()).thenReturn(headers);
        setupHttpClient(response);

        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));
        transport.updateSessionId("sess-initialized");
        transport.sendRequest("tools/list", null).join();

        assertThat(transport.getSessionId()).isEqualTo("sess-initialized");
    }

    @Test
    void malformedInitializeResultCannotInstallSession() throws Exception {
        String invalid = "{\"jsonrpc\":\"2.0\",\"id\":\"1\"}";
        @SuppressWarnings("unchecked")
        HttpResponse<InputStream> response = mockResponse(
                200, "application/json", invalid);
        HttpHeaders headers = mock(HttpHeaders.class);
        when(headers.firstValue("Content-Type"))
                .thenReturn(Optional.of("application/json"));
        when(headers.firstValue(McpJsonRpc.HEADER_SESSION_ID))
                .thenReturn(Optional.of("sess-unverified"));
        when(response.headers()).thenReturn(headers);
        setupHttpClient(response);

        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));
        assertThatThrownBy(() -> transport.sendRequest("initialize", null).join())
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(McpTransportException.class);
        assertThat(transport.getSessionId()).isNull();
    }

    @Test
    void modernResponseNeverAdoptsLegacySessionHeader() throws Exception {
        String json = "{\"jsonrpc\":\"2.0\",\"result\":{},\"id\":\"1\"}";
        @SuppressWarnings("unchecked")
        HttpResponse<InputStream> response = mockResponse(
                200, "application/json", json);
        HttpHeaders headers = mock(HttpHeaders.class);
        when(headers.firstValue("Content-Type"))
                .thenReturn(Optional.of("application/json"));
        when(headers.firstValue(McpJsonRpc.HEADER_SESSION_ID))
                .thenReturn(Optional.of("sess-untrusted"));
        when(response.headers()).thenReturn(headers);
        setupHttpClient(response);

        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));
        transport.setModernProtocol(true);
        transport.sendRequest("initialize", null).join();

        assertThat(transport.getSessionId()).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void sessionIdSentInSubsequentRequests() throws Exception {
        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));

        transport.updateSessionId("sess-xyz");

        String json = "{\"jsonrpc\":\"2.0\",\"result\":{},\"id\":\"1\"}";
        HttpResponse<InputStream> response =
                mockResponse(200, "application/json", json);

        ArgumentCaptor<HttpRequest> captor =
                ArgumentCaptor.forClass(HttpRequest.class);
        when(httpClient.send(captor.capture(),
                any(HttpResponse.BodyHandler.class)))
                .thenAnswer(inv -> withRequestId(response, inv.getArgument(0)));

        transport.sendRequest("test/method", null).join();

        HttpRequest captured = captor.getValue();
        Optional<String> sessionHeader =
                captured.headers().firstValue(
                        McpJsonRpc.HEADER_SESSION_ID);
        assertThat(sessionHeader).isPresent();
        assertThat(sessionHeader.get()).isEqualTo("sess-xyz");
    }

    @Test
    void missingJsonRpcResultAndErrorIsRejected() throws Exception {
        String missing = "{\"jsonrpc\":\"2.0\",\"id\":\"1\"}";
        setupHttpClient(mockResponse(200, "application/json", missing));
        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));

        assertThatThrownBy(() -> transport.sendRequest("tools/call", null).join())
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(McpTransportException.class)
                .hasMessageContaining("result/error envelope");
    }

    @Test
    void jsonRpcResultAndErrorTogetherAreRejected() throws Exception {
        String both = "{\"jsonrpc\":\"2.0\",\"result\":{},"
                + "\"error\":{\"code\":-32603,\"message\":\"failure\"},\"id\":\"1\"}";
        setupHttpClient(mockResponse(200, "application/json", both));
        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));

        assertThatThrownBy(() -> transport.sendRequest("tools/call", null).join())
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(McpTransportException.class)
                .hasMessageContaining("result/error envelope");
    }

    @Test
    void malformedJsonRpcErrorIsRejected() throws Exception {
        String malformed = "{\"jsonrpc\":\"2.0\","
                + "\"error\":{\"message\":\"failed\"},\"id\":\"1\"}";
        setupHttpClient(mockResponse(200, "application/json", malformed));
        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));

        assertThatThrownBy(() -> transport.sendRequest("tools/call", null).join())
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(McpTransportException.class)
                .hasMessageContaining("error envelope");
    }

    @Test
    void sseResponseWithoutResultIsRejected() throws Exception {
        String missing = "data: {\"jsonrpc\":\"2.0\",\"id\":\"1\"}\n\n";
        setupHttpClient(mockResponse(200, "text/event-stream", missing));
        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));

        assertThatThrownBy(() -> transport.sendRequest("tools/call", null).join())
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(McpTransportException.class)
                .hasMessageContaining("result/error envelope");
    }

    @Test
    void sendRequestEmptyResultReturnsEmptyObject() throws Exception {
        String json = "{\"jsonrpc\":\"2.0\",\"result\":null,\"id\":\"1\"}";
        HttpResponse<InputStream> response =
                mockResponse(200, "application/json", json);
        setupHttpClient(response);

        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));

        JsonNode result = transport.sendRequest(
                "test/method", null).join();

        assertThat(result.isObject()).isTrue();
        assertThat(result.isEmpty()).isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void sseResponseMatchesRequestId() throws Exception {
        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));

        when(httpClient.send(any(HttpRequest.class),
                any(HttpResponse.BodyHandler.class)))
                .thenAnswer(inv -> {
                    HttpRequest req = inv.getArgument(0);
                    String body = extractRequestBody(req);
                    JsonNode parsed = objectMapper.readTree(body);
                    String reqId = parsed.get("id").asString();

                    String sseBody =
                            "data: {\"jsonrpc\":\"2.0\",\"result\":"
                            + "{\"wrong\":true},\"id\":\"other-id\"}\n"
                            + "\n"
                            + "data: {\"jsonrpc\":\"2.0\",\"result\":"
                            + "{\"correct\":true},\"id\":\""
                            + reqId + "\"}\n\n";

                    HttpResponse<InputStream> resp =
                            mock(HttpResponse.class);
                    when(resp.statusCode()).thenReturn(200);
                    when(resp.body()).thenReturn(
                            new ByteArrayInputStream(sseBody.getBytes(
                                    StandardCharsets.UTF_8)));

                    HttpHeaders headers = mock(HttpHeaders.class);
                    when(headers.firstValue("Content-Type"))
                            .thenReturn(Optional.of(
                                    "text/event-stream"));
                    when(headers.firstValue(
                            McpJsonRpc.HEADER_SESSION_ID))
                            .thenReturn(Optional.empty());
                    when(resp.headers()).thenReturn(headers);
                    return resp;
                });

        JsonNode result = transport.sendRequest(
                "test/method", null).join();

        assertThat(result.isObject()).isTrue();
        assertThat(result.get("correct").asBoolean()).isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void sseResponseNoMatchThrows() throws Exception {
        McpTransport transport = createTransport(
                new ToolServerAuth(AuthStrategy.NONE, null, null));

        String sseBody =
                "data: {\"jsonrpc\":\"2.0\",\"result\":{},\"id\":\"wrong-id\"}\n\n";

        HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(new ByteArrayInputStream(
                sseBody.getBytes(StandardCharsets.UTF_8)));

        HttpHeaders headers = mock(HttpHeaders.class);
        when(headers.firstValue("Content-Type"))
                .thenReturn(Optional.of("text/event-stream"));
        when(headers.firstValue(McpJsonRpc.HEADER_SESSION_ID))
                .thenReturn(Optional.empty());
        when(response.headers()).thenReturn(headers);

        when(httpClient.send(any(HttpRequest.class),
                any(HttpResponse.BodyHandler.class)))
                .thenAnswer(inv -> withRequestId(response, inv.getArgument(0)));

        assertThatThrownBy(() ->
                transport.sendRequest("test/method", null).join())
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(McpTransportException.class)
                .hasMessageContaining("No matching JSON-RPC response");
    }
}
