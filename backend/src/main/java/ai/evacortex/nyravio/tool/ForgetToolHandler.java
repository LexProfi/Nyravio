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
import ai.evacortex.nyravio.memory.MemoryOperationPolicy;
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

    static final int DISAMBIGUATION_THRESHOLD = 3;

    private final PersonalMemoryService memoryService;
    private final MemoryOperationPolicy operationPolicy;
    private final ObjectMapper objectMapper;

    public ForgetToolHandler(PersonalMemoryService memoryService,
                             MemoryOperationPolicy operationPolicy,
                             ObjectMapper objectMapper) {
        this.memoryService = memoryService;
        this.operationPolicy = operationPolicy;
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
        MemoryOperationPolicy.PolicyResult policy =
                operationPolicy.checkToolOperation(
                        context.tenantId(), context.conversationId());
        if (!policy.allowed()) {
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Failure(
                            call.toolCallId(), call.name(), policy.reason()));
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

            int matchCount = memoryService.countMatchesByDescription(
                    context.tenantId(), context.userId(),
                    context.projectId(), descNode.asString());

            if (matchCount == 0) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Success(
                                call.toolCallId(), call.name(),
                                "{\"status\":\"no_matches\",\"forgotten\":0}"));
            }

            if (matchCount > DISAMBIGUATION_THRESHOLD) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Success(
                                call.toolCallId(), call.name(),
                                "{\"status\":\"needs_clarification\",\"matched\":"
                                        + matchCount
                                        + ",\"message\":\"Multiple facts match this description."
                                        + " Please be more specific.\"}"));
            }

            int forgottenCount = memoryService.forgetByDescription(
                    context.tenantId(), context.userId(),
                    context.projectId(), descNode.asString());

            String result = "{\"status\":\"forgotten\",\"forgotten\":" + forgottenCount + "}";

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
