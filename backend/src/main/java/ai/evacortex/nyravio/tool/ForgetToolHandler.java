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
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class ForgetToolHandler implements BuiltInToolHandler {

    private static final Logger log = LoggerFactory.getLogger(ForgetToolHandler.class);

    static final String TOOL_NAME = "forget";

    static final String DESCRIPTION =
            "Remove a previously stored personal fact about the user";

    static final String PARAMETERS_SCHEMA = """
            {"type":"object","properties":{"description":{"type":"string",\
            "description":"Description of the information to forget"}},\
            "required":["description"]}""";

    private static final ToolDefinition DEFINITION =
            new ToolDefinition(TOOL_NAME, DESCRIPTION, PARAMETERS_SCHEMA);

    private final PersonalMemoryService memoryService;
    private final MemoryModuleConfigResolver configResolver;
    private final ObjectMapper objectMapper;

    public ForgetToolHandler(PersonalMemoryService memoryService,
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
                            "Memory management is currently disabled"));
        }

        try {
            JsonNode args = objectMapper.readTree(call.arguments());

            JsonNode descNode = args.get("description");
            if (descNode == null || descNode.isNull() || descNode.asString().isBlank()) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Failure(
                                call.toolCallId(), call.name(),
                                "Missing required parameter: description"));
            }

            int forgottenCount = memoryService.forgetByDescription(
                    context.tenantId(), context.userId(),
                    context.projectId(), descNode.asString());

            String result;
            if (forgottenCount == 0) {
                result = "{\"status\":\"no_matches\",\"forgotten\":0}";
            } else {
                result = "{\"status\":\"forgotten\",\"forgotten\":" + forgottenCount + "}";
            }

            return CompletableFuture.completedFuture(
                    new ToolCallResult.Success(
                            call.toolCallId(), call.name(), result));
        } catch (Exception ex) {
            log.error("Failed to execute forget tool", ex);
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Failure(
                            call.toolCallId(), call.name(),
                            "Internal error processing forget request"));
        }
    }
}
