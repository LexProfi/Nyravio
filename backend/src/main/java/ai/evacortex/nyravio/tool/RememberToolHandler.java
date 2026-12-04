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
package ai.evacortex.nyravio.tool;

import ai.evacortex.nyravio.llm.AccumulatedToolCall;
import ai.evacortex.nyravio.llm.ToolCallResult;
import ai.evacortex.nyravio.llm.ToolDefinition;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import ai.evacortex.nyravio.memory.MemoryModuleConfig;
import ai.evacortex.nyravio.memory.MemoryModuleConfigResolver;
import ai.evacortex.nyravio.memory.PersonalMemoryService;
import ai.evacortex.nyravio.memory.UserFact;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class RememberToolHandler implements BuiltInToolHandler {

    private static final Logger log = LoggerFactory.getLogger(RememberToolHandler.class);

    static final String TOOL_NAME = "remember";

    static final String DESCRIPTION =
            "Store a personal fact about the user for future conversations";

    static final String PARAMETERS_SCHEMA = """
            {"type":"object","properties":{"fact":{"type":"string",\
            "description":"A declarative sentence about the user"},\
            "category":{"type":"string","enum":["identity","profession",\
            "project","preference","relationship","location",\
            "technical_skill","communication_style","uncategorized"]}},\
            "required":["fact"]}""";

    private static final ToolDefinition DEFINITION =
            new ToolDefinition(TOOL_NAME, DESCRIPTION, PARAMETERS_SCHEMA);

    private final PersonalMemoryService memoryService;
    private final MemoryModuleConfigResolver configResolver;
    private final ObjectMapper objectMapper;

    public RememberToolHandler(PersonalMemoryService memoryService,
                               MemoryModuleConfigResolver configResolver,
                               ObjectMapper objectMapper) {
        this.memoryService = memoryService;
        this.configResolver = configResolver;
        this.objectMapper = objectMapper;
    }

    @Override
    public String toolName() {
        return TOOL_NAME;
    }

    @Override
    public ToolDefinition toolDefinition() {
        return DEFINITION;
    }

    @Override
    public ToolExecutionType executionType() {
        return ToolExecutionType.SIDE_EFFECT;
    }

    @Override
    public CompletableFuture<ToolCallResult> execute(
            AccumulatedToolCall call,
            ToolDispatchContext context) {
        MemoryModuleConfig config = configResolver.resolve(context.tenantId());
        if (!config.enabled() || !config.toolExposureEnabled()) {
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Failure(
                            call.toolCallId(), call.name(),
                            "Memory storage is currently disabled"));
        }

        try {
            JsonNode args = objectMapper.readTree(call.arguments());

            JsonNode factNode = args.get("fact");
            if (factNode == null || factNode.isNull() || factNode.asString().isBlank()) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Failure(
                                call.toolCallId(), call.name(),
                                "Missing required parameter: fact"));
            }

            String fact = factNode.asString();
            JsonNode categoryNode = args.get("category");
            String category = categoryNode != null && !categoryNode.isNull()
                    ? categoryNode.asString() : null;

            UserFact stored = memoryService.storeFact(
                    context.tenantId(), context.userId(), fact, category,
                    context.conversationId(), context.projectId(), null);

            if (stored == null) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Failure(
                                call.toolCallId(), call.name(),
                                "Memory storage limit reached or invalid content"));
            }

            String result = "{\"status\":\"stored\",\"id\":\""
                    + stored.getId() + "\",\"fact\":\""
                    + escapeJson(stored.getContent()) + "\",\"category\":\""
                    + stored.getCategory() + "\"}";
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Success(
                            call.toolCallId(), call.name(), result));
        } catch (Exception ex) {
            log.error("Failed to execute remember tool", ex);
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Failure(
                            call.toolCallId(), call.name(),
                            "Internal error processing remember request"));
        }
    }

    private static String escapeJson(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }
}
