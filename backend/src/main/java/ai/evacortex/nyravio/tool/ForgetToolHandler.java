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
import ai.evacortex.nyravio.memory.ActorType;
import ai.evacortex.nyravio.memory.MemoryOperationPolicy;
import ai.evacortex.nyravio.memory.MemoryOperationResult;
import ai.evacortex.nyravio.memory.PersonalMemoryService;
import ai.evacortex.nyravio.memory.UserFact;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
            "description":"Description of the information to forget"},\
            "fact_id":{"type":"string",\
            "description":"Specific fact ID to forget (use after disambiguation)"}},\
            "required":[]}""";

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

            // Try fact_id first (direct forget after disambiguation).
            JsonNode factIdNode = args.get("fact_id");
            if (factIdNode != null && !factIdNode.isNull()
                    && !factIdNode.asString().isBlank()) {
                return handleForgetById(call, context, factIdNode.asString());
            }

            // Fall back to description-based forget with disambiguation.
            JsonNode descNode = args.get("description");
            if (descNode == null || descNode.isNull()
                    || descNode.asString().isBlank()) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Failure(
                                call.toolCallId(), call.name(),
                                "Missing required parameter: description or fact_id"));
            }

            return handleForgetByDescription(call, context, descNode.asString());
        } catch (Exception ex) {
            log.error("Failed to execute forget tool", ex);
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Failure(
                            call.toolCallId(), call.name(),
                            "Internal error processing forget request"));
        }
    }

    private CompletableFuture<ToolCallResult> handleForgetById(
            AccumulatedToolCall call, ToolDispatchContext context, String factId) {
        try {
            MemoryOperationResult result = memoryService.forgetByIdV2(
                    context.tenantId(), context.userId(), factId,
                    null, ActorType.ASSISTANT);

            String json = switch (result) {
                case MemoryOperationResult.Forgotten f ->
                        objectMapper.writeValueAsString(Map.of(
                                "status", "forgotten", "forgotten", f.count()));
                case MemoryOperationResult.NotFound ignored ->
                        "{\"status\":\"no_matches\",\"forgotten\":0}";
                default -> "{\"status\":\"error\",\"message\":\"unexpected result\"}";
            };
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Success(
                            call.toolCallId(), call.name(), json));
        } catch (Exception ex) {
            log.error("Failed to forget by id", ex);
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Failure(
                            call.toolCallId(), call.name(),
                            "Internal error processing forget request"));
        }
    }

    private CompletableFuture<ToolCallResult> handleForgetByDescription(
            AccumulatedToolCall call, ToolDispatchContext context,
            String description) {
        try {
            MemoryOperationResult result = memoryService.forgetByDescriptionV2(
                    context.tenantId(), context.userId(),
                    context.projectId(), description);

            String json = switch (result) {
                case MemoryOperationResult.Forgotten f ->
                        objectMapper.writeValueAsString(Map.of(
                                "status", "forgotten", "forgotten", f.count()));
                case MemoryOperationResult.NoMatches ignored ->
                        "{\"status\":\"no_matches\",\"forgotten\":0}";
                case MemoryOperationResult.NeedsClarification nc ->
                        formatNeedsClarification(nc.candidates());
                default -> "{\"status\":\"error\",\"message\":\"unexpected result\"}";
            };

            return CompletableFuture.completedFuture(
                    new ToolCallResult.Success(
                            call.toolCallId(), call.name(), json));
        } catch (Exception ex) {
            log.error("Failed to forget by description", ex);
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Failure(
                            call.toolCallId(), call.name(),
                            "Internal error processing forget request"));
        }
    }

    private String formatNeedsClarification(List<UserFact> candidates) {
        try {
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("status", "needs_clarification");
            response.put("message",
                    "Multiple facts match. Use fact_id to specify which to forget.");
            response.put("match_count", candidates.size());
            List<Map<String, String>> matches = new ArrayList<>(candidates.size());
            for (UserFact fact : candidates) {
                Map<String, String> entry = new LinkedHashMap<>();
                entry.put("id", fact.getId());
                entry.put("content", truncate(fact.getContent(), 120));
                entry.put("category", fact.getCategory());
                matches.add(entry);
            }
            response.put("matches", matches);
            return objectMapper.writeValueAsString(response);
        } catch (Exception e) {
            return "{\"status\":\"needs_clarification\",\"match_count\":"
                    + candidates.size() + "}";
        }
    }

    private static String truncate(String s, int maxLen) {
        if (s == null) return "";
        return s.length() <= maxLen ? s : s.substring(0, maxLen) + "...";
    }
}
