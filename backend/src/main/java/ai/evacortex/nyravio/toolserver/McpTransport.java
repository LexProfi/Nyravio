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

import ai.evacortex.nyravio.llm.AuthStrategy;
import ai.evacortex.nyravio.llm.ExecutionControl;
import ai.evacortex.nyravio.net.BoundedBodyHandler;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class McpTransport {

    private static final Logger log =
            LoggerFactory.getLogger(McpTransport.class);

    private static final String CONTENT_TYPE = "Content-Type";
    private static final String ACCEPT = "Accept";
    private static final String APPLICATION_JSON = "application/json";
    private static final String TEXT_EVENT_STREAM = "text/event-stream";
    private static final String AUTHORIZATION = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final String DATA_PREFIX = "data: ";
    private static final long MAX_RESPONSE_BYTES = 2L * 1024 * 1024;
    private static final String DEFAULT_CUSTOM_HEADER = "X-Api-Key";
    private static final int UNKNOWN_ERROR_CODE = -1;

    private static final ExecutorService VIRTUAL_EXECUTOR =
            Executors.newVirtualThreadPerTaskExecutor();
    private static final ScheduledExecutorService RESPONSE_WATCHDOG =
            Executors.newSingleThreadScheduledExecutor(r ->
                    Thread.ofPlatform().daemon(true)
                            .name("mcp-response-deadline").unstarted(r));

    /** Exposed for orderly shutdown via {@code StaticExecutorShutdownHook}. */
    public static ExecutorService staticExecutor() { return VIRTUAL_EXECUTOR; }

    /** Exposed for orderly shutdown via {@code StaticExecutorShutdownHook}. */
    public static ScheduledExecutorService staticWatchdog() { return RESPONSE_WATCHDOG; }


    private final HttpClient httpClient;
    private final McpPinnedHttpClient pinnedClient;
    private final String endpoint;
    private final ToolServerAuth auth;
    private final ObjectMapper objectMapper;
    private final Duration callTimeout;
    private final boolean allowPrivateNetworks;

    private volatile String sessionId;
    private volatile boolean modernProtocol;
    private volatile String legacyProtocolVersion;
    private volatile Map<String, List<McpHeaderPolicy.Mapping>> toolHeaderMappings =
            Map.of();

    McpTransport(HttpClient httpClient, String endpoint,
                 ToolServerAuth auth, ObjectMapper objectMapper,
                 Duration callTimeout) {
        this(httpClient, endpoint, auth, objectMapper, callTimeout, true);
    }

    McpTransport(HttpClient httpClient, String endpoint,
                 ToolServerAuth auth, ObjectMapper objectMapper,
                 Duration callTimeout, boolean allowPrivateNetworks) {
        this.allowPrivateNetworks = allowPrivateNetworks;
        this.httpClient = httpClient;
        this.pinnedClient = null;
        this.endpoint = endpoint;
        this.auth = auth;
        this.objectMapper = objectMapper;
        this.callTimeout = callTimeout;
    }

    McpTransport(McpPinnedHttpClient pinnedClient, String endpoint,
                 ToolServerAuth auth, ObjectMapper objectMapper,
                 Duration callTimeout, boolean allowPrivateNetworks) {
        this.pinnedClient = java.util.Objects.requireNonNull(pinnedClient);
        this.httpClient = null;
        this.endpoint = endpoint;
        this.auth = auth;
        this.objectMapper = objectMapper;
        this.callTimeout = callTimeout;
        this.allowPrivateNetworks = allowPrivateNetworks;
    }

    CompletableFuture<JsonNode> sendRequest(String method,
                                            JsonNode params) {
        return sendRequest(method, params, callTimeout);
    }

    CompletableFuture<JsonNode> sendRequest(String method,
                                            JsonNode params,
                                            Duration timeout) {
        return CompletableFuture.supplyAsync(() -> {
            String requestId = UUID.randomUUID().toString();
            ObjectNode body = buildRequestBody(
                    method, params, requestId);
            try {
                HttpResponse<InputStream> response =
                        executePost(body, timeout);
                return handleResponse(response, requestId, method, timeout);
            } catch (McpTransportException e) {
                throw e;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new McpTransportException(
                        "Transport interrupted for method '"
                                + method + "'", e);
            } catch (Exception e) {
                throw new McpTransportException(
                        "Transport error for method '"
                                + method + "'", e);
            }
        }, VIRTUAL_EXECUTOR);
    }

    /**
     * Cancellable tool-call transport. JDK sendAsync cancellation aborts the
     * pending HTTP exchange; the active body stream is closed separately.
     */
    CompletableFuture<JsonNode> sendRequest(
            String method, JsonNode params, Duration timeout,
            ExecutionControl control) {
        if (control == null) {
            return sendRequest(method, params, timeout);
        }
        if (pinnedClient != null) {
            return CompletableFuture.supplyAsync(() -> {
                String requestId = UUID.randomUUID().toString();
                ObjectNode body = buildRequestBody(method, params, requestId);
                try {
                    // AUD-R16-01: Single-pass serialization — buildPost serializes
                    // once, sendJson reuses the pre-serialized body.
                    PreparedPost prepared = buildPost(body, timeout);
                    HttpResponse<InputStream> response = pinnedClient.sendJson(
                            prepared.request(), prepared.serializedBody(),
                            timeout, control);
                    return handleResponse(response, requestId, method, timeout);
                } catch (Exception failure) {
                    throw failure instanceof RuntimeException re ? re
                            : new McpTransportException("Pinned MCP call failed", failure);
                }
            }, VIRTUAL_EXECUTOR);
        }
        try {
            String requestId = UUID.randomUUID().toString();
            PreparedPost prepared = buildPost(
                    buildRequestBody(method, params, requestId), timeout);
            AtomicReference<InputStream> activeBody = new AtomicReference<>();
            CompletableFuture<HttpResponse<InputStream>> network =
                    control.startIfActive(() ->
                            httpClient.sendAsync(prepared.request(),
                                    HttpResponse.BodyHandlers.ofInputStream()));
            CompletableFuture<JsonNode> parsed = network.thenApplyAsync(response -> {
                activeBody.set(response.body());
                if (!control.isActive()) {
                    closeQuietly(activeBody.getAndSet(null));
                    throw new McpTransportException(
                            "MCP execution cancelled before response processing");
                }
                return handleResponse(response, requestId, method, timeout);
            }, VIRTUAL_EXECUTOR);
            control.onCancel(() -> {
                network.cancel(true);
                closeQuietly(activeBody.getAndSet(null));
                parsed.cancel(true);
            });
            return parsed;
        } catch (Exception e) {
            return CompletableFuture.failedFuture(
                    new McpTransportException("MCP operation could not start", e));
        }
    }

    private static void closeQuietly(InputStream body) {
        if (body != null) {
            try {
                body.close();
            } catch (IOException ignored) {
                // Cancellation remains best-effort for transport cleanup.
            }
        }
    }

    void sendNotification(String method, JsonNode params) {
        ObjectNode body = objectMapper.createObjectNode();
        body.put(McpJsonRpc.FIELD_JSONRPC, McpJsonRpc.VERSION);
        body.put(McpJsonRpc.FIELD_METHOD, method);
        if (params != null) {
            body.set(McpJsonRpc.FIELD_PARAMS, params);
        }
        try {
            HttpResponse<InputStream> response =
                    executePost(body, callTimeout);
            try (InputStream data = response.body()) {
                // Notifications may receive 202 Accepted. Redirects and
                // every non-2xx response are failures, not acknowledgements.
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    throw new McpTransportException(
                            "MCP server rejected notification HTTP "
                                    + response.statusCode());
                }
            }
        } catch (McpTransportException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new McpTransportException(
                    "Notification interrupted '"
                            + method + "'", e);
        } catch (Exception e) {
            throw new McpTransportException(
                    "Failed to send MCP notification '"
                            + method + "'", e);
        }
    }

    void close() {
        if (pinnedClient != null) {
            try {
                pinnedClient.close();
            } catch (IOException failure) {
                log.warn("MCP HTTP client failed to close");
            }
        } else {
            httpClient.close();
        }
    }

    void updateSessionId(String newSessionId) {
        this.sessionId = newSessionId;
    }

    String getSessionId() {
        return sessionId;
    }

    void setModernProtocol(boolean modern) {
        modernProtocol = modern;
        sessionId = null;
        // A new negotiation must never reuse an earlier era's headers or
        // schema-to-header mappings, even after a failed initialization.
        legacyProtocolVersion = null;
        toolHeaderMappings = Map.of();
    }

    void updateToolHeaderMappings(List<McpJsonRpc.ToolInfo> tools) {
        Map<String, List<McpHeaderPolicy.Mapping>> next = new HashMap<>();
        for (McpJsonRpc.ToolInfo tool : tools) {
            List<McpHeaderPolicy.Mapping> mappings =
                    McpHeaderPolicy.mappings(tool.inputSchema());
            if (mappings == null) {
                throw new IllegalArgumentException("Unsafe MCP tool header schema");
            }
            next.put(tool.name(), mappings);
        }
        toolHeaderMappings = Map.copyOf(next);
    }

    void setLegacyProtocolVersion(String selected) {
        if (!List.of("2025-03-26", "2025-06-18", "2025-11-25").contains(selected)) {
            throw new IllegalArgumentException("Unsupported MCP legacy protocol");
        }
        this.legacyProtocolVersion = selected;
    }

    boolean isModernProtocol() {
        return modernProtocol;
    }

    private ObjectNode buildRequestBody(String method,
                                        JsonNode params,
                                        String requestId) {
        ObjectNode body = objectMapper.createObjectNode();
        body.put(McpJsonRpc.FIELD_JSONRPC, McpJsonRpc.VERSION);
        body.put(McpJsonRpc.FIELD_METHOD, method);
        body.put(McpJsonRpc.FIELD_ID, requestId);
        if (modernProtocol) {
            ObjectNode modernParams = params != null && params.isObject()
                    ? (ObjectNode) params.deepCopy()
                    : objectMapper.createObjectNode();
            ObjectNode meta = objectMapper.createObjectNode();
            meta.put("io.modelcontextprotocol/protocolVersion", "2026-07-28");
            ObjectNode clientInfo = objectMapper.createObjectNode();
            clientInfo.put("name", "nyravio");
            clientInfo.put("version", "1.0.0");
            meta.set("io.modelcontextprotocol/clientInfo", clientInfo);
            meta.set("io.modelcontextprotocol/clientCapabilities",
                    objectMapper.createObjectNode());
            modernParams.set("_meta", meta);
            body.set(McpJsonRpc.FIELD_PARAMS, modernParams);
        } else if (params != null) {
            body.set(McpJsonRpc.FIELD_PARAMS, params);
        }
        return body;
    }

    private HttpResponse<InputStream> executePost(
            JsonNode body,
            Duration timeout) throws IOException, InterruptedException {
        PreparedPost prepared = buildPost(body, timeout);
        if (pinnedClient != null) {
            // AUD-R16-01: Use pre-serialized body — single-pass serialization.
            return pinnedClient.sendJson(
                    prepared.request(), prepared.serializedBody(), timeout, null);
        }
        return httpClient.send(prepared.request(), HttpResponse.BodyHandlers.ofInputStream());
    }

    // AUD-R16-01: Single-pass serialization record. The serialized body is
    // shared between the HttpRequest body publisher (standard client path)
    // and the pinned client's sendJson() (pinned path), eliminating the
    // previous double serialization where buildPost and McpPinnedHttpClient
    // each called objectMapper.writeValueAsString on the same JsonNode.
    private record PreparedPost(HttpRequest request, String serializedBody) {}

    private PreparedPost buildPost(JsonNode body, Duration timeout)
            throws IOException {
        // Revalidate resolution for every outgoing request, not only client creation.
        URI destination = McpEndpointPolicy.validate(endpoint, allowPrivateNetworks);
        String serializedBody = objectMapper.writeValueAsString(body);
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(destination)
                .POST(HttpRequest.BodyPublishers.ofString(serializedBody))
                .header(CONTENT_TYPE, APPLICATION_JSON)
                .header(ACCEPT, APPLICATION_JSON
                        + ", " + TEXT_EVENT_STREAM)
                .timeout(timeout);

        applyAuth(builder);
        if (modernProtocol) {
            String method = body.path(McpJsonRpc.FIELD_METHOD).asString("");
            builder.header("MCP-Protocol-Version", "2026-07-28");
            builder.header("Mcp-Method", method);
            if ("tools/call".equals(method)) {
                JsonNode params = body.path(McpJsonRpc.FIELD_PARAMS);
                String toolName = params.path("name").asString("");
                if (toolName.isBlank()) {
                    throw new IllegalArgumentException("MCP tool name required");
                }
                builder.header("Mcp-Name", McpHeaderPolicy.encode(toolName));
                for (var entry : McpHeaderPolicy.headers(
                        toolHeaderMappings.get(toolName),
                        params.path("arguments")).entrySet()) {
                    builder.header(entry.getKey(), entry.getValue());
                }
            } else if ("prompts/get".equals(method)
                    || "resources/read".equals(method)) {
                String principal = body.path(McpJsonRpc.FIELD_PARAMS)
                        .path("prompts/get".equals(method) ? "name" : "uri")
                        .asString("");
                if (principal.isBlank()) {
                    throw new IllegalArgumentException("MCP resource name required");
                }
                builder.header("Mcp-Name", McpHeaderPolicy.encode(principal));
            }
        } else {
            if (legacyProtocolVersion != null) {
                builder.header("MCP-Protocol-Version", legacyProtocolVersion);
            }
            applySessionId(builder);
        }

        return new PreparedPost(builder.build(), serializedBody);
    }

    private void applyAuth(HttpRequest.Builder builder) {
        if (auth == null || auth.strategy() == null
                || auth.strategy() == AuthStrategy.NONE) {
            return;
        }
        if (auth.credential() == null || auth.credential().isBlank()) {
            throw new IllegalStateException("MCP connection credential is missing");
        }
        switch (auth.strategy()) {
            case BEARER_TOKEN, CLOUD_KEY_VERSIONED ->
                    builder.header(AUTHORIZATION,
                            BEARER_PREFIX + auth.credential());
            case MCP_OAUTH -> throw new IllegalStateException(
                    "MCP OAuth must be resolved to a resource-bound bearer token");
            case CUSTOM_HEADER -> {
                String header = auth.headerName() != null
                        ? auth.headerName()
                        : DEFAULT_CUSTOM_HEADER;
                // A user-defined authorization header cannot override the
                // transport's trusted destination and MCP protocol metadata.
                if (header.isBlank()
                        || header.regionMatches(true, 0, "Mcp-Param-", 0, 10)
                        || java.util.Set.of("host", "content-length",
                                "content-type", "accept", "connection",
                                "transfer-encoding", "proxy-authorization",
                                "proxy-connection", "trailer", "te", "upgrade",
                                "expect", "cookie", "forwarded", "x-forwarded-for",
                                "x-forwarded-host", "x-forwarded-proto",
                                "mcp-protocol-version", "mcp-method", "mcp-name",
                                "mcp-session-id").contains(
                                        header.toLowerCase(java.util.Locale.ROOT))) {
                    throw new IllegalArgumentException("Reserved MCP authentication header");
                }
                builder.header(header, auth.credential());
            }
            default -> { }
        }
    }

    private void applySessionId(HttpRequest.Builder builder) {
        String sid = sessionId;
        if (sid != null) {
            builder.header(McpJsonRpc.HEADER_SESSION_ID, sid);
        }
    }

    private JsonNode handleResponse(
            HttpResponse<InputStream> response,
            String requestId,
            String method,
            Duration timeout) {
        InputStream body = response.body();
        // JDK BodyHandlers.ofInputStream completes at headers. Enforce a
        // second deadline over body consumption, including SSE streams.
        long millis = Math.max(1, timeout.toMillis());
        ScheduledFuture<?> watchdog = RESPONSE_WATCHDOG.schedule(() -> {
            try {
                if (body != null) {
                    body.close();
                }
            } catch (IOException ignored) {
                // The parser will report the failing or closed stream.
            }
        }, millis, TimeUnit.MILLISECONDS);
        try {
            return decodeResponse(response, requestId, method);
        } finally {
            watchdog.cancel(false);
        }
    }

    private JsonNode decodeResponse(
            HttpResponse<InputStream> response,
            String requestId,
            String method) {
        int status = response.statusCode();
        // JSON-RPC requests require HTTP 200 with a correlated response.
        // Do not treat 3xx redirects or 202/204 empty acknowledgements
        // as completed tool calls, even when their bodies contain JSON.
        if (status != 200) {
            Integer protocolCode = null;
            try (InputStream errorStream = bounded(response.body())) {
                // Inspect only the standard JSON-RPC error *code*. Never
                // reflect the remote message or echoing error body.
                byte[] errorBytes = errorStream.readNBytes(4097);
                if (errorBytes.length <= 4096) {
                    JsonNode error = objectMapper.readTree(errorBytes);
                    if (error != null && "2.0".equals(
                            error.path("jsonrpc").asString(""))
                            && error.path("error").path("code").isIntegralNumber()) {
                        protocolCode = error.path("error").path("code").asInt();
                    }
                }
            } catch (Exception malformed) {
                // Generic HTTP failures are not trusted JSON-RPC envelopes.
            }
            throw new McpTransportException(
                    "MCP server returned HTTP " + status
                            + (protocolCode == null ? ""
                            : " JSON-RPC error " + protocolCode),
                    status, protocolCode);
        }

        // MIME types are case-insensitive. Only JSON or SSE can carry
        // a JSON-RPC response; never accept an HTML/text error page that
        // happens to contain parseable JSON as a tool success.
        String contentType = response.headers()
                .firstValue(CONTENT_TYPE).orElse("");
        String mediaType = contentType.split(";", 2)[0].trim();
        JsonNode result;
        if (TEXT_EVENT_STREAM.equalsIgnoreCase(mediaType)) {
            result = parseSseResponse(response.body(), requestId);
        } else if (APPLICATION_JSON.equalsIgnoreCase(mediaType)) {
            result = parseJsonResponse(response.body(), requestId);
        } else {
            closeQuietly(response.body());
            throw new McpTransportException(
                    "Unsupported MCP response content type");
        }
        // In session-based MCP, only a successfully correlated initialize
        // response can establish the session. All subsequent headers are
        // ignored; accepting them would permit silent session replacement.
        if (!modernProtocol && "initialize".equals(method)) {
            extractSessionId(response);
        }
        return result;
    }

    private void extractSessionId(
            HttpResponse<InputStream> response) {
        response.headers()
                .firstValue(McpJsonRpc.HEADER_SESSION_ID)
                .ifPresent(sid -> {
                    if (sid.isEmpty() || sid.length() > 256
                            || !sid.chars().allMatch(c -> c >= 0x21 && c <= 0x7e)) {
                        throw new McpTransportException(
                                "Invalid legacy MCP session identifier");
                    }
                    sessionId = sid;
                });
    }

    private JsonNode parseJsonResponse(InputStream body, String requestId) {
        try (InputStream limited = bounded(body)) {
            JsonNode root = objectMapper.readTree(limited);
            verifyRpcEnvelope(root, requestId);
            return extractResult(root);
        } catch (McpTransportException e) {
            throw e;
        } catch (Exception e) {
            throw new McpTransportException(
                    "Failed to parse JSON response", e);
        }
    }

    private JsonNode parseSseResponse(InputStream body,
                                      String requestId) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(bounded(body),
                        StandardCharsets.UTF_8))) {
            String line;
            StringBuilder data = new StringBuilder();
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty()) {
                    JsonNode matched = parseSseEvent(data, requestId);
                    if (matched != null) {
                        return matched;
                    }
                    data.setLength(0);
                    continue;
                }
                if (line.startsWith("data:")) {
                    // Each SSE data field is separated by a newline.
                    // The optional single space after the colon is omitted.
                    if (!data.isEmpty()) {
                        data.append('\n');
                    }
                    String payload = line.substring("data:".length());
                    data.append(payload.startsWith(" ")
                            ? payload.substring(1) : payload);
                }
            }
            JsonNode last = parseSseEvent(data, requestId);
            if (last != null) {
                return last;
            }
            throw new McpTransportException(
                    "No matching JSON-RPC response in SSE stream "
                            + "for request " + requestId);
        } catch (McpTransportException e) {
            throw e;
        } catch (Exception e) {
            throw new McpTransportException(
                    "Failed to parse SSE response", e);
        }
    }

    private JsonNode parseSseEvent(StringBuilder data, String requestId)
            throws java.io.IOException {
        if (data.isEmpty()) {
            return null;
        }
        JsonNode event = objectMapper.readTree(data.toString());
        JsonNode eventId = event.get(McpJsonRpc.FIELD_ID);
        if (eventId == null || !requestId.equals(eventId.asString())) {
            // Notifications and progress events are not the response.
            return null;
        }
        verifyRpcEnvelope(event, requestId);
        return extractResult(event);
    }

    private void verifyRpcEnvelope(JsonNode root, String requestId) {
        if (root == null || !root.isObject()
                || !McpJsonRpc.VERSION.equals(
                        root.path(McpJsonRpc.FIELD_JSONRPC).asString(""))
                || !requestId.equals(
                        root.path(McpJsonRpc.FIELD_ID).asString(""))) {
            throw new McpTransportException(
                    "Invalid or mismatched MCP JSON-RPC response");
        }
        // An absent result is not a successful null result. Reject invalid
        // response envelopes before the side-effect ledger records success.
        JsonNode result = root.get(McpJsonRpc.FIELD_RESULT);
        JsonNode error = root.get(McpJsonRpc.FIELD_ERROR);
        if ((result == null) == (error == null)) {
            throw new McpTransportException(
                    "Invalid MCP JSON-RPC result/error envelope");
        }
        if (error != null && (!error.isObject()
                || !error.path(McpJsonRpc.FIELD_CODE).isIntegralNumber()
                || !error.path("message").isString())) {
            throw new McpTransportException(
                    "Invalid MCP JSON-RPC error envelope");
        }
    }

    /** Applies the byte bound before JSON parsing or SSE line buffering. */
    private static InputStream bounded(InputStream stream) {
        return BoundedBodyHandler.bounded(stream, MAX_RESPONSE_BYTES);
    }

    private JsonNode extractResult(JsonNode rpcResponse) {
        JsonNode error = rpcResponse.get(McpJsonRpc.FIELD_ERROR);
        if (error != null && !error.isNull()) {
            int code = error.path(McpJsonRpc.FIELD_CODE)
                    .asInt(UNKNOWN_ERROR_CODE);
            // Third-party diagnostic strings can contain echoed secrets.
            // Retain the standard error code without reflecting server text.
            throw new McpTransportException(
                    "JSON-RPC error " + code, null, code);
        }
        JsonNode result = rpcResponse.get(McpJsonRpc.FIELD_RESULT);
        if (result == null || result.isNull()) {
            return objectMapper.createObjectNode();
        }
        return result;
    }

}
