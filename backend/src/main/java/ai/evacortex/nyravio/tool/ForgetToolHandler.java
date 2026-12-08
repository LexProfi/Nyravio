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
import ai.evacortex.nyravio.memory.MemoryOperationResult;
import ai.evacortex.nyravio.memory.PersonalMemoryService;
import ai.evacortex.nyravio.memory.UserFact;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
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
            "required":["description"],"additionalProperties":false}""";

    private static final ToolDefinition DEFINITION =
            new ToolDefinition(TOOL_NAME, DESCRIPTION, PARAMETERS_SCHEMA);

    private final PersonalMemoryService memoryService;
    private final MemoryOperationPolicy operationPolicy;
    private final ObjectMapper objectMapper;

    private final Set<String> pendingClarificationExecutions =
            ConcurrentHashMap.newKeySet();
    private static final int MAX_PENDING_ENTRIES = 10_000;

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
                operationPolicy.checkAutoExtraction(
                        context.tenantId(), context.conversationId());
        if (!policy.allowed()) {
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Failure(
                            call.toolCallId(), call.name(), policy.reason()));
        }

        if (pendingClarificationExecutions.contains(context.executionId())) {
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Failure(
                            call.toolCallId(), call.name(),
                            "A previous forget call in this conversation returned "
                                    + "ambiguous matches. User confirmation is required "
                                    + "before retrying."));
        }

        try {
            JsonNode args = objectMapper.readTree(call.arguments());

            JsonNode idNode = args.get("id");
            boolean hasId = idNode != null && !idNode.isNull()
                    && !idNode.asString().isBlank();

            JsonNode descNode = args.get("description");
            boolean hasDesc = descNode != null && !descNode.isNull()
                    && !descNode.asString().isBlank();

            if (hasId) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Failure(
                                call.toolCallId(), call.name(),
                                "Forgetting by ID requires direct user authorization in memory settings"));
            }
            if (!hasDesc) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Failure(
                                call.toolCallId(), call.name(),
                                "Provide a description"));
            }

            return handleForgetByDescription(
                    call, context, descNode.asString());
        } catch (Exception ex) {
            log.error("Failed to execute forget tool", ex);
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
                    context.projectId(), description,
                    call.toolCallId(), context.conversationId(),
                    context.reservedAt(),
                    context.reservationId(),
                    context.identityExpiresAt());

            return switch (result) {
                case MemoryOperationResult.Forgotten f ->
                        CompletableFuture.completedFuture(
                                new ToolCallResult.Success(
                                        call.toolCallId(), call.name(),
                                        objectMapper.writeValueAsString(Map.of(
                                                "status", "forgotten",
                                                "forgotten", f.count()))));
                case MemoryOperationResult.NoMatches ignored ->
                        CompletableFuture.completedFuture(
                                new ToolCallResult.Success(
                                        call.toolCallId(), call.name(),
                                        "{\"status\":\"no_matches\",\"forgotten\":0}"));
                case MemoryOperationResult.NeedsClarification nc -> {
                    markClarificationPending(context.executionId());
                    yield CompletableFuture.completedFuture(
                            new ToolCallResult.Success(
                                    call.toolCallId(), call.name(),
                                    formatNeedsClarification(nc.candidates())));
                }
                default ->
                        CompletableFuture.completedFuture(
                                new ToolCallResult.Failure(
                                        call.toolCallId(), call.name(),
                                        "Unexpected result from forget operation"));
            };
        } catch (Exception ex) {
            log.error("Failed to forget by description", ex);
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Failure(
                            call.toolCallId(), call.name(),
                            "Internal error processing forget request"));
        }
    }

    private void markClarificationPending(String executionId) {
        if (pendingClarificationExecutions.size() > MAX_PENDING_ENTRIES) {
            int toRemove = MAX_PENDING_ENTRIES / 5;
            var iterator = pendingClarificationExecutions.iterator();
            for (int i = 0; i < toRemove && iterator.hasNext(); i++) {
                iterator.next();
                iterator.remove();
            }
        }
        pendingClarificationExecutions.add(executionId);
    }

    private String formatNeedsClarification(List<UserFact> candidates) {
        try {
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("status", "needs_clarification");
            response.put("requires_user_action", true);
            response.put("message",
                    "The target is not sufficiently certain. Present the matches to the user "
                            + "and ask them to confirm which fact to forget. Do NOT re-call "
                            + "this tool with a refined description without user confirmation.");
            response.put("match_count", candidates.size());
            List<Map<String, String>> matches = new ArrayList<>(candidates.size());
            for (UserFact fact : candidates) {
                Map<String, String> entry = new LinkedHashMap<>();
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
