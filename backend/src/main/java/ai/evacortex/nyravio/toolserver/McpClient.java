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

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.locks.ReentrantLock;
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
    private static final String METHOD_INITIALIZED =
            "notifications/initialized";
    private static final String METHOD_TOOLS_LIST = "tools/list";
    private static final String METHOD_TOOLS_CALL = "tools/call";
    private static final int MAX_PAGINATION_PAGES = 100;

    private static final ExecutorService VIRTUAL_EXECUTOR =
            Executors.newVirtualThreadPerTaskExecutor();

    private final McpTransport transport;
    private final ObjectMapper objectMapper;
    private final Duration initTimeout;
    private final Duration discoveryTimeout;
    private final Duration callTimeout;
    private final ReentrantLock initLock = new ReentrantLock();

    private volatile boolean initialized;
    private volatile boolean toolsFetched;
    private volatile List<McpJsonRpc.ToolInfo> cachedTools =
            Collections.emptyList();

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

        return CompletableFuture.supplyAsync(() -> {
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
        }, VIRTUAL_EXECUTOR);
    }

    public CompletableFuture<List<McpJsonRpc.ToolInfo>> listTools() {
        return ensureInitialized().thenCompose(v -> {
            if (toolsFetched) {
                return CompletableFuture.completedFuture(cachedTools);
            }
            return doListTools();
        });
    }

    public CompletableFuture<McpJsonRpc.ToolCallResult> callTool(
            String name, JsonNode arguments) {
        return ensureInitialized()
                .thenCompose(v -> doCallTool(name, arguments));
    }

    public List<McpJsonRpc.ToolInfo> getCachedTools() {
        return cachedTools;
    }

    public boolean isInitialized() {
        return initialized;
    }

    public void close() {
        toolsFetched = false;
        cachedTools = Collections.emptyList();
        initialized = false;
        transport.close();
    }

    void refreshTools() {
        toolsFetched = false;
        cachedTools = Collections.emptyList();
    }

    private CompletableFuture<Void> ensureInitialized() {
        if (initialized) {
            return CompletableFuture.completedFuture(null);
        }
        return initialize();
    }

    private void doInitialize() {
        ObjectNode params = objectMapper.createObjectNode();
        params.put("protocolVersion",
                McpJsonRpc.MCP_PROTOCOL_VERSION);
        params.set("capabilities",
                objectMapper.createObjectNode());

        ObjectNode clientInfo = objectMapper.createObjectNode();
        clientInfo.put("name", CLIENT_NAME);
        clientInfo.put("version", CLIENT_VERSION);
        params.set("clientInfo", clientInfo);

        JsonNode result = transport.sendRequest(
                METHOD_INITIALIZE, params, initTimeout).join();

        JsonNode serverInfo = result.get("serverInfo");
        if (serverInfo != null) {
            log.info("MCP server initialized: {} v{}",
                    serverInfo.path("name").asString("unknown"),
                    serverInfo.path("version").asString("unknown"));
        }

        transport.sendNotification(METHOD_INITIALIZED,
                objectMapper.createObjectNode());

        initialized = true;
    }

    private CompletableFuture<List<McpJsonRpc.ToolInfo>>
            doListTools() {
        return fetchAllTools(null, 0).thenApply(tools -> {
            List<McpJsonRpc.ToolInfo> immutable =
                    Collections.unmodifiableList(tools);
            cachedTools = immutable;
            toolsFetched = true;
            return immutable;
        });
    }

    private CompletableFuture<List<McpJsonRpc.ToolInfo>>
            fetchAllTools(String cursor, int page) {
        if (page >= MAX_PAGINATION_PAGES) {
            log.warn("Tool list pagination exceeded {} pages, "
                    + "truncating", MAX_PAGINATION_PAGES);
            return CompletableFuture.completedFuture(
                    Collections.emptyList());
        }

        ObjectNode params = objectMapper.createObjectNode();
        if (cursor != null) {
            params.put("cursor", cursor);
        }

        return transport.sendRequest(
                METHOD_TOOLS_LIST, params, discoveryTimeout)
                .thenCompose(result -> {
                    List<McpJsonRpc.ToolInfo> tools =
                            parseToolList(result);
                    JsonNode nextCursor =
                            result.get("nextCursor");
                    if (nextCursor != null && !nextCursor.isNull()
                            && !nextCursor.asString("").isEmpty()) {
                        return fetchAllTools(
                                nextCursor.asString(), page + 1)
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
        JsonNode toolsNode = result.get("tools");
        if (toolsNode == null || !toolsNode.isArray()) {
            return Collections.emptyList();
        }

        List<McpJsonRpc.ToolInfo> tools = new ArrayList<>();
        for (JsonNode toolNode : toolsNode) {
            String name = toolNode.path("name").asString(null);
            if (name == null || name.isEmpty()) {
                continue;
            }
            String description =
                    toolNode.path("description").asString("");
            JsonNode inputSchema = toolNode.get("inputSchema");
            tools.add(new McpJsonRpc.ToolInfo(
                    name, description, inputSchema));
        }
        return tools;
    }

    private CompletableFuture<McpJsonRpc.ToolCallResult>
            doCallTool(String name, JsonNode arguments) {
        ObjectNode params = objectMapper.createObjectNode();
        params.put("name", name);
        if (arguments != null && !arguments.isNull()) {
            params.set("arguments", arguments);
        } else {
            params.set("arguments",
                    objectMapper.createObjectNode());
        }

        return transport.sendRequest(
                METHOD_TOOLS_CALL, params, callTimeout)
                .thenApply(this::parseToolCallResult);
    }

    private McpJsonRpc.ToolCallResult parseToolCallResult(
            JsonNode result) {
        boolean isError = result.path("isError").asBoolean(false);

        List<McpJsonRpc.ToolCallContent> contentList =
                new ArrayList<>();
        JsonNode contentNode = result.get("content");
        if (contentNode != null && contentNode.isArray()) {
            for (JsonNode item : contentNode) {
                String type =
                        item.path("type").asString("text");
                String text = item.path("text").asString("");
                contentList.add(
                        new McpJsonRpc.ToolCallContent(type, text));
            }
        }

        return new McpJsonRpc.ToolCallResult(
                Collections.unmodifiableList(contentList), isError);
    }
}
