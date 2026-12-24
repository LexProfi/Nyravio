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
import ai.evacortex.nyravio.llm.ToolExecutionLedger;
import ai.evacortex.nyravio.memory.MemoryOperationPolicy;
import ai.evacortex.nyravio.memory.MemoryOperationResult;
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
            "Delete only on explicit request. Only forgotten confirms removal now. "
            + "If needs_clarification, ask which fact.";

    static final String PARAMETERS_SCHEMA = """
            {"type":"object","properties":{"description":{"type":"string","minLength":1,\
            "description":"Exact statement from the current automatic memory block or supported ref from this run. A topic alone cannot delete a fact."}},\
            "required":["description"]}""";

    private static final ToolDefinition DEFINITION =
            new ToolDefinition(TOOL_NAME, DESCRIPTION, PARAMETERS_SCHEMA);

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
        try {
            // Policy gate
            MemoryOperationPolicy.PolicyDecision policy =
                    operationPolicy.checkAutoExtraction(
                            context.tenantId(), context.conversationId());
            if (!policy.allowed()) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Failure(
                                call.toolCallId(), call.name(),
                                "memory:policy_denied"));
            }

            JsonNode args = objectMapper.readTree(call.arguments());

            JsonNode descNode = args.get("description");
            if (descNode == null || !descNode.isString() || descNode.asString().isBlank()) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Failure(
                                call.toolCallId(), call.name(),
                                "Missing required parameter: description"));
            }

            String operationId = ToolExecutionLedger.computeReservationId(
                    context.tenantId(), context.userId(),
                    context.executionId(), call.toolCallId());

            String description = descNode.asString().strip();
            ai.evacortex.nyravio.memory.MemoryReference reference;
            try {
                reference = context.memoryReference(description);
            } catch (IllegalArgumentException expired) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Failure(call.toolCallId(), call.name(), "memory:stale_reference"));
            }
            MemoryOperationResult result = memoryService.forgetByDescription(
                    context.tenantId(), context.userId(), context.projectId(), description,
                    operationId, context.conversationId(), reference, context.dispatchedVersions());

            return CompletableFuture.completedFuture(
                    mapResult(call, result));
        } catch (Exception ex) {
            log.error("Failed to execute forget tool", ex);
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Failure(
                            call.toolCallId(), call.name(),
                            "Internal error processing forget request"));
        }
    }

    private ToolCallResult mapResult(AccumulatedToolCall call,
                                      MemoryOperationResult result) {
        return switch (result) {
            case MemoryOperationResult.Forgotten f ->
                    new ToolCallResult.Success(call.toolCallId(), call.name(),
                            "forgotten");
            case MemoryOperationResult.AlreadyForgotten af ->
                    new ToolCallResult.Success(call.toolCallId(), call.name(),
                            "already_forgotten");
            case MemoryOperationResult.NoMatches nm ->
                    new ToolCallResult.Success(call.toolCallId(), call.name(),
                            "no_matches");
            case MemoryOperationResult.NeedsClarification nc ->
                    new ToolCallResult.Success(call.toolCallId(), call.name(), "needs_clarification");
            case MemoryOperationResult.PolicyDenied pd ->
                    new ToolCallResult.Failure(call.toolCallId(), call.name(),
                            "memory:policy_denied");
            case MemoryOperationResult.InvalidInput ii ->
                    new ToolCallResult.Failure(call.toolCallId(), call.name(),
                            "memory:invalid_input");
            case MemoryOperationResult.NotFound nf ->
                    new ToolCallResult.Failure(call.toolCallId(), call.name(), "memory:stale_reference");
            default -> new ToolCallResult.Failure(call.toolCallId(), call.name(), "memory:unavailable");
        };
    }
}
