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

import ai.evacortex.nyravio.llm.ExecutionControl;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

public class McpClient {

    private static final Logger log =
            LoggerFactory.getLogger(McpClient.class);

    private static final String CLIENT_NAME = "nyravio";
    private static final String CLIENT_VERSION = "1.0.0";
    private static final String METHOD_INITIALIZE = "initialize";
    private static final List<String> LEGACY_VERSIONS =
            List.of("2025-11-25", "2025-06-18", "2025-03-26");
    private static final String METHOD_INITIALIZED =
            "notifications/initialized";
    private static final String METHOD_TOOLS_LIST = "tools/list";
    private static final String METHOD_TOOLS_CALL = "tools/call";
    private static final int MAX_PAGINATION_PAGES = 100;
    private static final int MAX_DISCOVERED_TOOLS = 512;
    private static final int MAX_DISCOVERY_METADATA_BYTES = 2 * 1024 * 1024;
    private static final int MAX_TOOL_NAME_CHARS = 128;
    private static final int MAX_TOOL_DESCRIPTION_CHARS = 8192;
    private static final int MAX_TOOL_SCHEMA_CHARS = 65536;
    private static final String UNKNOWN_VALUE = "unknown";
    private static final String DEFAULT_CONTENT_TYPE = "text";
    private static final String FIELD_PROTOCOL_VERSION =
            "protocolVersion";
    private static final String FIELD_CAPABILITIES = "capabilities";
    private static final String FIELD_CLIENT_INFO = "clientInfo";
    private static final String FIELD_SERVER_INFO = "serverInfo";
    private static final String FIELD_NAME = "name";
    private static final String FIELD_VERSION = "version";
    private static final String FIELD_CURSOR = "cursor";
    private static final String FIELD_NEXT_CURSOR = "nextCursor";
    private static final String FIELD_TOOLS = "tools";
    private static final String FIELD_DESCRIPTION = "description";
    private static final String FIELD_INPUT_SCHEMA = "inputSchema";
    private static final String FIELD_ARGUMENTS = "arguments";
    private static final String FIELD_IS_ERROR = "isError";
    private static final String FIELD_CONTENT = "content";
    private static final String FIELD_TYPE = "type";
    private static final String FIELD_TEXT = "text";

    private static final ExecutorService VIRTUAL_EXECUTOR =
            Executors.newVirtualThreadPerTaskExecutor();

    /** Exposed for orderly shutdown via {@code StaticExecutorShutdownHook}. */
    public static ExecutorService staticExecutor() { return VIRTUAL_EXECUTOR; }

    /** Delegates to package-private {@code McpTransport.staticExecutor()}. */
    public static ExecutorService transportStaticExecutor() { return McpTransport.staticExecutor(); }

    /** Delegates to package-private {@code McpTransport.staticWatchdog()}. */
    public static java.util.concurrent.ScheduledExecutorService transportStaticWatchdog() {
        return McpTransport.staticWatchdog();
    }

    private final McpTransport transport;
    private final ObjectMapper objectMapper;
    private final Duration initTimeout;
    private final Duration discoveryTimeout;
    private final Duration callTimeout;
    private final ReentrantLock initLock = new ReentrantLock();
    private final AtomicInteger activeOperations = new AtomicInteger();

    public boolean hasActiveOperations() {
        return activeOperations.get() > 0;
    }

    private <T> CompletableFuture<T> tracked(CompletableFuture<T> action) {
        activeOperations.incrementAndGet();
        return action.whenComplete((result, error) -> activeOperations.decrementAndGet());
    }

    private volatile boolean initialized;
    private volatile boolean toolsFetched;
    private volatile long toolsExpireAtNanos;
    private static final long MAX_DISCOVERY_TTL_MILLIS = 300_000;
    private volatile List<McpJsonRpc.ToolInfo> cachedTools =
            Collections.emptyList();
    private volatile String serverName;
    private volatile String serverVersion;

    McpClient(McpTransport transport, ObjectMapper objectMapper,
              Duration initTimeout, Duration discoveryTimeout,
              Duration callTimeout) {
        this.transport = transport;
        this.objectMapper = objectMapper;
        this.initTimeout = initTimeout;
        this.discoveryTimeout = discoveryTimeout;
        this.callTimeout = callTimeout;
    }

    public CompletableFuture<Void> initialize() {
        if (initialized) {
            return CompletableFuture.completedFuture(null);
        }

        return tracked(CompletableFuture.supplyAsync(() -> {
            initLock.lock();
            try {
                if (initialized) {
                    return null;
                }
                doInitialize();
                return null;
            } finally {
                initLock.unlock();
            }
        }, VIRTUAL_EXECUTOR));
    }

    public CompletableFuture<List<McpJsonRpc.ToolInfo>> listTools() {
        return tracked(ensureInitialized().thenCompose(v -> {
            if (toolsFetched && System.nanoTime() - toolsExpireAtNanos < 0) {
                return CompletableFuture.completedFuture(cachedTools);
            }
            return doListTools();
        }));
    }

    public CompletableFuture<McpJsonRpc.ToolCallResult> callTool(
            String name, JsonNode arguments) {
        return tracked(ensureInitialized()
                .thenCompose(v -> prepareToolCall(name)
                        .thenCompose(ignored -> doCallTool(name, arguments))));
    }

    public CompletableFuture<McpJsonRpc.ToolCallResult> callTool(
            String name, JsonNode arguments, ExecutionControl control) {
        if (control == null) {
            return callTool(name, arguments);
        }
        if (!control.isActive()) {
            return CompletableFuture.failedFuture(
                    new McpTransportException("MCP tool execution cancelled"));
        }
        return tracked(ensureInitialized().thenCompose(v -> {
            if (!control.isActive()) {
                return CompletableFuture.failedFuture(
                        new McpTransportException("MCP tool execution cancelled"));
            }
            return prepareToolCall(name)
                    .thenCompose(ignored -> {
                        if (!control.isActive()) {
                            return CompletableFuture.failedFuture(
                                    new McpTransportException("MCP tool execution cancelled"));
                        }
                        return doCallTool(name, arguments, control);
                    });
        }));
    }

    public List<McpJsonRpc.ToolInfo> getCachedTools() {
        return cachedTools;
    }

    public boolean isInitialized() {
        return initialized;
    }

    public String getServerName() {
        return serverName;
    }

    public String getServerVersion() {
        return serverVersion;
    }

    public void close() {
        initialized = false;
        toolsFetched = false;
        cachedTools = Collections.emptyList();
        toolsExpireAtNanos = 0;
        long deadline = System.nanoTime()
                + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        while (activeOperations.get() > 0
                && System.nanoTime() - deadline < 0) {
            Thread.onSpinWait();
        }
        if (activeOperations.get() > 0) {
            log.warn("Closing MCP client with {} in-flight operations",
                    activeOperations.get());
        }
        transport.close();
    }

    void refreshTools() {
        toolsFetched = false;
        cachedTools = Collections.emptyList();
        toolsExpireAtNanos = 0;
    }

    private CompletableFuture<Void> ensureInitialized() {
        if (initialized) {
            return CompletableFuture.completedFuture(null);
        }
        return initialize();
    }

    private void doInitialize() {
        // Probe the 2026 stateless era before falling back to legacy MCP.
        // This must be a distinct protocol adapter: changing the version
        // string in initialize would not negotiate the modern lifecycle.
        transport.setModernProtocol(true);
        JsonNode discovery = null;
        try {
            discovery = transport.sendRequest(
                    "server/discover", objectMapper.createObjectNode(),
                    initTimeout).join();
        } catch (RuntimeException unsupported) {
            // An older server may answer server/discover with JSON-RPC
            // Method not found (-32601), either in HTTP 200 or HTTP 404.
            // Modern-only errors (-32020/-32021/-32022), authentication,
            // server failure and transport timeouts must NOT downgrade.
            // Classify trusted numeric codes, never exception message text.
            McpTransportException protocolFailure = null;
            Throwable cause = unsupported;
            for (int depth = 0; cause != null && depth < 8;
                    cause = cause.getCause(), depth++) {
                if (cause instanceof McpTransportException detected) {
                    protocolFailure = detected;
                    break;
                }
            }
            Integer status = protocolFailure == null
                    ? null : protocolFailure.httpStatus();
            Integer code = protocolFailure == null
                    ? null : protocolFailure.jsonRpcCode();
            // Authentication and server-error HTTP statuses are never
            // protocol-era evidence, even if their JSON body happens to
            // contain the generic method-not-found code.
            boolean eligibleLegacyStatus = status == null
                    || List.of(200, 400, 404, 405, 415).contains(status);
            boolean legacyMethodNotFound = code != null && code == -32601
                    && eligibleLegacyStatus;
            boolean legacyHttpRejection = code == null && status != null
                    && List.of(400, 404, 405, 415).contains(status);
            if (!legacyMethodNotFound && !legacyHttpRejection) {
                throw new McpTransportException(
                        "MCP modern discovery failed; refusing protocol downgrade",
                        unsupported);
            }
        }
        if (discovery != null) {
            if (!"complete".equals(discovery.path("resultType").asString(""))
                    || !discovery.path("capabilities").isObject()
                    || !discovery.path("ttlMs").isIntegralNumber()
                    || discovery.path("ttlMs").asLong(-1) < 0
                    || !List.of("private", "public").contains(
                            discovery.path("cacheScope").asString(""))) {
                throw new McpTransportException(
                        "Modern MCP server/discover response lacks required fields");
            }
            JsonNode versions = discovery.path("supportedVersions");
            if (!versions.isArray() || versions.isEmpty()) {
                throw new McpTransportException(
                        "Modern MCP discovery omitted supportedVersions");
            }
            boolean legacyAdvertised = false;
            for (JsonNode version : versions) {
                String candidate = version.asString("");
                if ("2026-07-28".equals(candidate)) {
                    JsonNode info = discovery.path("_meta")
                            .path("io.modelcontextprotocol/serverInfo");
                    serverName = info.path(FIELD_NAME)
                            .asString(UNKNOWN_VALUE);
                    serverVersion = info.path(FIELD_VERSION)
                            .asString(UNKNOWN_VALUE);
                    initialized = true;
                    log.info("Modern MCP server discovered: {} v{}",
                            serverName, serverVersion);
                    return;
                }
                legacyAdvertised |= LEGACY_VERSIONS.contains(candidate);
            }
            if (!legacyAdvertised) {
                throw new McpTransportException(
                        "MCP server advertised no supported protocol version");
            }
        }
        transport.setModernProtocol(false);

        // Prefer recent legacy versions and negotiate down for older hosts.
        JsonNode result = null;
        RuntimeException rejected = null;
        String negotiated = null;
        for (String candidate : LEGACY_VERSIONS) {
            // Each rejected initialize attempt is a separate handshake.
            // Never forward a session minted by a rejected version attempt.
            transport.updateSessionId(null);
            ObjectNode params = objectMapper.createObjectNode();
            params.put(FIELD_PROTOCOL_VERSION, candidate);
            params.set(FIELD_CAPABILITIES, objectMapper.createObjectNode());
            ObjectNode clientInfo = objectMapper.createObjectNode();
            clientInfo.put(FIELD_NAME, CLIENT_NAME);
            clientInfo.put(FIELD_VERSION, CLIENT_VERSION);
            params.set(FIELD_CLIENT_INFO, clientInfo);
            try {
                JsonNode attempt = transport.sendRequest(
                        METHOD_INITIALIZE, params, initTimeout).join();
                String selected = attempt.path(FIELD_PROTOCOL_VERSION).asString("");
                if (!attempt.path(FIELD_SERVER_INFO).isObject()
                        || attempt.path(FIELD_SERVER_INFO).path(FIELD_NAME)
                                .asString("").isBlank()
                        || attempt.path(FIELD_SERVER_INFO).path(FIELD_VERSION)
                                .asString("").isBlank()
                        || !attempt.path(FIELD_CAPABILITIES).isObject()) {
                    throw new IllegalStateException(
                            "MCP legacy initialize response lacks mandatory server metadata");
                }
                if (!LEGACY_VERSIONS.contains(selected)) {
                    throw new IllegalStateException(
                            "MCP server selected unsupported legacy protocol");
                }
                result = attempt;
                negotiated = selected;
                break;
            } catch (RuntimeException failedVersion) {
                rejected = failedVersion;
            }
        }
        if (result == null) {
            throw new McpTransportException(
                    "MCP legacy protocol negotiation failed", rejected);
        }
        transport.setLegacyProtocolVersion(negotiated);

        JsonNode serverInfo = result.get(FIELD_SERVER_INFO);
        if (serverInfo != null) {
            serverName = serverInfo.path(FIELD_NAME)
                    .asString(UNKNOWN_VALUE);
            serverVersion = serverInfo.path(FIELD_VERSION)
                    .asString(UNKNOWN_VALUE);
            log.info("MCP server initialized: {} v{}",
                    serverName, serverVersion);
        }

        transport.sendNotification(METHOD_INITIALIZED,
                objectMapper.createObjectNode());

        initialized = true;
    }

    private CompletableFuture<List<McpJsonRpc.ToolInfo>>
            doListTools() {
        java.util.concurrent.atomic.AtomicLong ttl =
                new java.util.concurrent.atomic.AtomicLong(MAX_DISCOVERY_TTL_MILLIS);
        java.util.concurrent.atomic.AtomicReference<String> cacheScope =
                new java.util.concurrent.atomic.AtomicReference<>();
        return fetchAllTools(null, 0, new java.util.concurrent.atomic.AtomicInteger(),
                new java.util.concurrent.atomic.AtomicInteger(), ttl, cacheScope)
                .thenApply(tools -> {
            if (tools.size() > MAX_DISCOVERED_TOOLS) {
                throw new McpTransportException("MCP tool discovery exceeds tool limit");
            }
            List<McpJsonRpc.ToolInfo> immutable =
                    Collections.unmodifiableList(tools);
            if (immutable.stream().map(McpJsonRpc.ToolInfo::name)
                    .distinct().count() != immutable.size()) {
                throw new McpTransportException(
                        "Duplicate tool names in MCP discovery response");
            }
            transport.updateToolHeaderMappings(immutable);
            cachedTools = immutable;
            toolsExpireAtNanos = System.nanoTime()
                    + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(ttl.get());
            toolsFetched = ttl.get() > 0;
            return immutable;
        });
    }

    private CompletableFuture<List<McpJsonRpc.ToolInfo>>
            fetchAllTools(String cursor, int page,
                          java.util.concurrent.atomic.AtomicInteger totalTools,
                          java.util.concurrent.atomic.AtomicInteger metadataBytes,
                          java.util.concurrent.atomic.AtomicLong ttlMillis,
                          java.util.concurrent.atomic.AtomicReference<String> cacheScope) {
        if (page >= MAX_PAGINATION_PAGES) {
            return CompletableFuture.failedFuture(
                    new McpTransportException(
                            "MCP tools/list exceeded pagination limit "
                                    + MAX_PAGINATION_PAGES));
        }

        ObjectNode params = objectMapper.createObjectNode();
        if (cursor != null) {
            params.put(FIELD_CURSOR, cursor);
        }

        return transport.sendRequest(
                METHOD_TOOLS_LIST, params, discoveryTimeout)
                .thenCompose(result -> {
                    String resultType = result.path("resultType").asString(null);
                    if (resultType != null && !"complete".equals(resultType)
                            || transport.isModernProtocol()
                            && (resultType == null
                                || !result.path("ttlMs").isIntegralNumber()
                                || result.path("ttlMs").asLong(-1) < 0
                                || !List.of("private", "public").contains(
                                        result.path("cacheScope").asString("")))) {
                        return CompletableFuture.failedFuture(
                                new McpTransportException(
                                        "Invalid or incomplete MCP tools/list result"));
                    }
                    if (transport.isModernProtocol()) {
                        String advertisedScope = result.path("cacheScope").asString("");
                        String firstScope = cacheScope.get();
                        if (firstScope != null && !firstScope.equals(advertisedScope)) {
                            return CompletableFuture.failedFuture(
                                    new McpTransportException(
                                            "Inconsistent MCP cache scope across discovery pages"));
                        }
                        cacheScope.compareAndSet(null, advertisedScope);
                    }
                    int pageBytes = result.toString().getBytes(
                            java.nio.charset.StandardCharsets.UTF_8).length;
                    if (pageBytes > MAX_DISCOVERY_METADATA_BYTES
                            || metadataBytes.addAndGet(pageBytes)
                                    > MAX_DISCOVERY_METADATA_BYTES) {
                        return CompletableFuture.failedFuture(
                                new McpTransportException(
                                        "MCP discovery metadata byte budget exceeded"));
                    }
                    List<McpJsonRpc.ToolInfo> tools =
                            parseToolList(result);
                    JsonNode advertisedTtl = result.get("ttlMs");
                    if (advertisedTtl != null && advertisedTtl.isNumber()) {
                        long validTtl = Math.max(0, advertisedTtl.asLong());
                        ttlMillis.accumulateAndGet(validTtl, Math::min);
                    }
                    if (totalTools.addAndGet(tools.size()) > MAX_DISCOVERED_TOOLS) {
                        return CompletableFuture.failedFuture(
                                new McpTransportException(
                                        "MCP discovery exceeds maximum tool count"));
                    }
                    JsonNode nextCursor =
                            result.get(FIELD_NEXT_CURSOR);
                    if (nextCursor != null && !nextCursor.isNull()
                            && !nextCursor.asString("").isEmpty()) {
                        return fetchAllTools(
                                nextCursor.asString(), page + 1,
                                totalTools, metadataBytes, ttlMillis, cacheScope)
                                .thenApply(more -> {
                                    List<McpJsonRpc.ToolInfo> all =
                                            new ArrayList<>(tools);
                                    all.addAll(more);
                                    return all;
                                });
                    }
                    return CompletableFuture.completedFuture(tools);
                });
    }

    private List<McpJsonRpc.ToolInfo> parseToolList(
            JsonNode result) {
        JsonNode toolsNode = result.get(FIELD_TOOLS);
        if (toolsNode == null || !toolsNode.isArray()) {
            // Empty catalogue is valid only when the server explicitly
            // returned "tools": []. Missing/malformed catalogue metadata
            // is a protocol error, not an authorization decision.
            throw new McpTransportException(
                    "MCP tools/list omitted required tools array");
        }

        List<McpJsonRpc.ToolInfo> tools = new ArrayList<>();
        for (JsonNode toolNode : toolsNode) {
            String name = toolNode.path(FIELD_NAME).asString(null);
            if (name == null || name.isBlank()
                    || name.length() > MAX_TOOL_NAME_CHARS) {
                continue;
            }
            String description =
                    toolNode.path(FIELD_DESCRIPTION).asString("");
            JsonNode inputSchema = toolNode.get(FIELD_INPUT_SCHEMA);
            if (description.length() > MAX_TOOL_DESCRIPTION_CHARS
                    || !McpSchemaPolicy.acceptable(inputSchema)
                    || inputSchema != null
                    && inputSchema.toString().length() > MAX_TOOL_SCHEMA_CHARS) {
                log.warn("Skipping MCP tool with oversized metadata");
                continue;
            }
            tools.add(new McpJsonRpc.ToolInfo(
                    name, description, inputSchema));
        }
        return tools;
    }

    private CompletableFuture<Void> prepareToolCall(String name) {
        // A discovered tool is the only authority for either protocol era.
        // Older MCP servers lack the modern header binding but are not
        // permitted to execute names the client has never discovered.
        return listTools().thenApply(tools -> {
            if (tools.stream().noneMatch(tool -> name.equals(tool.name()))) {
                throw new McpTransportException(
                        "MCP tool was not included in authorized discovery");
            }
            return null;
        });
    }

    private CompletableFuture<McpJsonRpc.ToolCallResult>
            doCallTool(String name, JsonNode arguments) {
        return doCallTool(name, arguments, null);
    }

    private CompletableFuture<McpJsonRpc.ToolCallResult>
            doCallTool(String name, JsonNode arguments,
                       ExecutionControl control) {
        ObjectNode params = objectMapper.createObjectNode();
        params.put(FIELD_NAME, name);
        if (arguments != null && !arguments.isNull()) {
            params.set(FIELD_ARGUMENTS, arguments);
        } else {
            params.set(FIELD_ARGUMENTS,
                    objectMapper.createObjectNode());
        }

        CompletableFuture<JsonNode> response = control == null
                ? transport.sendRequest(METHOD_TOOLS_CALL, params, callTimeout)
                : transport.sendRequest(METHOD_TOOLS_CALL, params,
                        callTimeout, control);
        return response.thenApply(this::parseToolCallResult);
    }

    private McpJsonRpc.ToolCallResult parseToolCallResult(
            JsonNode result) {
        if (transport.isModernProtocol()
                && !"complete".equals(result.path("resultType").asString(""))) {
            throw new McpTransportException(
                    "Invalid modern MCP tools/call result type");
        }
        // Modern MCP requires a content array. Older servers may omit it
        // when supplying legacy object-shaped structuredContent; official
        // SDK clients normalize that narrow legacy case to an empty list.
        // A completely empty/malformed result still fails closed.
        JsonNode structured = result.get("structuredContent");
        if (structured != null && !transport.isModernProtocol()
                && !structured.isObject()) {
            throw new McpTransportException(
                    "Legacy MCP structuredContent must be a JSON object");
        }
        JsonNode contentNode = result.get(FIELD_CONTENT);
        boolean legacyStructuredOnly = !transport.isModernProtocol()
                && contentNode == null && structured != null
                && structured.isObject();
        if ((contentNode == null && !legacyStructuredOnly)
                || contentNode != null && !contentNode.isArray()) {
            throw new McpTransportException(
                    "MCP tools/call result omitted required content array");
        }
        JsonNode errorFlag = result.get(FIELD_IS_ERROR);
        if (errorFlag != null && !errorFlag.isBoolean()) {
            throw new McpTransportException(
                    "MCP tools/call isError must be a boolean");
        }
        boolean isError = errorFlag != null && errorFlag.asBoolean();

        List<McpJsonRpc.ToolCallContent> contentList = new ArrayList<>();
        for (JsonNode item : contentNode == null
                ? objectMapper.createArrayNode() : contentNode) {
            if (!item.isObject() || !item.path(FIELD_TYPE).isString()) {
                throw new McpTransportException(
                        "MCP tools/call contains an invalid content block");
            }
            String type = item.path(FIELD_TYPE).asString();
            if ("text".equals(type) && !item.path(FIELD_TEXT).isString()) {
                throw new McpTransportException(
                        "MCP tools/call text block lacks a string value");
            }
            String text = item.path(FIELD_TEXT).asString("");
            contentList.add(
                    new McpJsonRpc.ToolCallContent(type, text, item.deepCopy()));
        }

        String resultType = result.path("resultType").asString(null);
        if (resultType != null && !"complete".equals(resultType)) {
            // MRTR input_required requires an interactive follow-up protocol.
            // It is not a successful tool operation. The enclosing ledger
            // conservatively records UNKNOWN after a remote call has started.
            throw new McpTransportException(
                    "MCP tool result requires unsupported multi-round-trip continuation");
        }
        return new McpJsonRpc.ToolCallResult(
                Collections.unmodifiableList(contentList), isError,
                structured != null ? structured.deepCopy() : null,
                resultType);
    }
}
