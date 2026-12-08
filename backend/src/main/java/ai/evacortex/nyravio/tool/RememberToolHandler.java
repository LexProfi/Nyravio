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
import ai.evacortex.nyravio.memory.FactRelation;
import ai.evacortex.nyravio.memory.MemoryGroundingService;
import ai.evacortex.nyravio.memory.MemoryGroundingService.GroundingResult;
import ai.evacortex.nyravio.memory.MemoryOperationPolicy;
import ai.evacortex.nyravio.memory.MemoryOperationResult;
import ai.evacortex.nyravio.memory.OriginAuthor;
import ai.evacortex.nyravio.memory.PersonalMemoryService;
import ai.evacortex.nyravio.memory.StoreFactCommand;
import java.util.LinkedHashMap;
import java.util.Map;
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
            "technical_skill","communication_style","uncategorized"]},\
            "origin_hint":{"type":"string","enum":["direct","inferred"],\
            "description":"Whether the user stated this directly or the assistant inferred it"},\
            "relation":{"type":"object","properties":{\
            "type":{"type":"string","enum":["independent","equivalent","supersedes"]},\
            "target":{"type":"string","description":"Content of the existing fact being referenced"}},\
            "required":["type"]}},\
            "required":["fact"]}""";

    private static final ToolDefinition DEFINITION =
            new ToolDefinition(TOOL_NAME, DESCRIPTION, PARAMETERS_SCHEMA);

    private final PersonalMemoryService memoryService;
    private final MemoryOperationPolicy operationPolicy;
    private final MemoryGroundingService groundingService;
    private final ObjectMapper objectMapper;

    public RememberToolHandler(PersonalMemoryService memoryService,
                               MemoryOperationPolicy operationPolicy,
                               MemoryGroundingService groundingService,
                               ObjectMapper objectMapper) {
        this.memoryService = memoryService;
        this.operationPolicy = operationPolicy;
        this.groundingService = groundingService;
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

            JsonNode originHintNode = args.get("origin_hint");
            String originHint = originHintNode != null && originHintNode.isString()
                    ? originHintNode.asString() : null;

            RelationParseResult relationResult = parseRelation(args.get("relation"));
            if (relationResult instanceof RelationParseResult.Invalid inv) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Failure(
                                call.toolCallId(), call.name(), inv.reason()));
            }
            FactRelation relation = relationResult instanceof RelationParseResult.Parsed p
                    ? p.relation() : null;

            GroundingResult grounding = groundingService.verifySource(
                    context.preparedUserMessageId(),
                    context.tenantId(),
                    context.userId(),
                    context.conversationId(),
                    fact);

            if (!grounding.valid()) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Failure(
                                call.toolCallId(), call.name(),
                                "Cannot ground fact: " + grounding.reason()));
            }

            String sourceMessageId = grounding.sourceMessageId();
            OriginAuthor origin = resolveOriginAuthor(
                    originHint, grounding.sourceMessageRole());
            String sourceRef = sourceMessageId != null
                    ? "msg:" + sourceMessageId : null;
            String sourceConversationId = sourceMessageId != null
                    ? context.conversationId() : null;

            MemoryOperationResult opResult = memoryService.storeFact(
                    new StoreFactCommand.ToolRemember(
                            context.tenantId(), context.userId(), fact, category,
                            context.conversationId(), context.projectId(), null,
                            origin, originHint, relation,
                            context.dispatchedMemoryFactIds(),
                            sourceRef, sourceMessageId,
                            sourceConversationId, call.toolCallId(),
                            grounding.sourceMessageRevision(),
                            context.reservedAt(),
                            context.reservationId(),
                            context.identityExpiresAt()));

            return switch (opResult) {
                case MemoryOperationResult.Stored s -> {
                    Map<String, String> result = new LinkedHashMap<>();
                    result.put("status", "stored");
                    result.put("id", s.fact().getId());
                    result.put("fact", s.fact().getContent());
                    result.put("category", s.fact().getCategory());
                    yield CompletableFuture.completedFuture(
                            new ToolCallResult.Success(
                                    call.toolCallId(), call.name(),
                                    objectMapper.writeValueAsString(result)));
                }
                case MemoryOperationResult.AlreadyApplied a -> {
                    Map<String, String> result = new LinkedHashMap<>();
                    result.put("status", "already_known");
                    if (a.existing() != null) {
                        result.put("id", a.existing().getId());
                        result.put("fact", a.existing().getContent());
                    }
                    yield CompletableFuture.completedFuture(
                            new ToolCallResult.Success(
                                    call.toolCallId(), call.name(),
                                    objectMapper.writeValueAsString(result)));
                }
                case MemoryOperationResult.Superseded sup -> {
                    Map<String, String> result = new LinkedHashMap<>();
                    result.put("status", "superseded");
                    result.put("predecessor_id", sup.predecessor().getId());
                    result.put("id", sup.successor().getId());
                    result.put("fact", sup.successor().getContent());
                    yield CompletableFuture.completedFuture(
                            new ToolCallResult.Success(
                                    call.toolCallId(), call.name(),
                                    objectMapper.writeValueAsString(result)));
                }
                case MemoryOperationResult.ConservativeSkip cs -> {
                    Map<String, String> result = new LinkedHashMap<>();
                    result.put("status", "no_change");
                    result.put("reason", cs.reason());
                    yield CompletableFuture.completedFuture(
                            new ToolCallResult.Success(
                                    call.toolCallId(), call.name(),
                                    objectMapper.writeValueAsString(result)));
                }
                case MemoryOperationResult.ResurrectionBlocked rb -> {
                    Map<String, String> result = new LinkedHashMap<>();
                    result.put("status", "resurrection_blocked");
                    result.put("message",
                            "This fact was previously forgotten and cannot "
                                    + "be re-created from this context.");
                    yield CompletableFuture.completedFuture(
                            new ToolCallResult.Success(
                                    call.toolCallId(), call.name(),
                                    objectMapper.writeValueAsString(result)));
                }
                case MemoryOperationResult.QuotaExceeded q ->
                        CompletableFuture.completedFuture(
                                new ToolCallResult.Failure(
                                        call.toolCallId(), call.name(),
                                        "Memory storage limit reached ("
                                                + q.current() + "/" + q.max() + ")"));
                case MemoryOperationResult.Unauthorized u ->
                        CompletableFuture.completedFuture(
                                new ToolCallResult.Failure(
                                        call.toolCallId(), call.name(),
                                        "Memory operation not authorized"));
                case MemoryOperationResult.InvalidInput inv ->
                        CompletableFuture.completedFuture(
                                new ToolCallResult.Failure(
                                        call.toolCallId(), call.name(),
                                        "Invalid " + inv.field() + ": " + inv.reason()));
                default -> CompletableFuture.completedFuture(
                        new ToolCallResult.Failure(
                                call.toolCallId(), call.name(),
                                "Memory storage limit reached or invalid content"));
            };
        } catch (Exception ex) {
            log.error("Failed to execute remember tool", ex);
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Failure(
                            call.toolCallId(), call.name(),
                            "Internal error processing remember request"));
        }
    }

    static OriginAuthor resolveOriginAuthor(String originHint, String sourceMessageRole) {
        if (sourceMessageRole == null) {
            return OriginAuthor.ASSISTANT;
        }
        if ("assistant".equalsIgnoreCase(sourceMessageRole)) {
            return OriginAuthor.ASSISTANT;
        }
        if ("direct".equalsIgnoreCase(originHint)) {
            return OriginAuthor.USER;
        }
        return OriginAuthor.ASSISTANT;
    }

    sealed interface RelationParseResult {
        record None() implements RelationParseResult {}
        record Parsed(FactRelation relation) implements RelationParseResult {}
        record Invalid(String reason) implements RelationParseResult {}
    }

    static RelationParseResult parseRelation(JsonNode relationNode) {
        if (relationNode == null || relationNode.isNull() || !relationNode.isObject()) {
            return new RelationParseResult.None();
        }
        JsonNode typeNode = relationNode.get("type");
        if (typeNode == null || !typeNode.isString()) {
            return new RelationParseResult.None();
        }
        String typeValue = typeNode.asString();
        FactRelation.RelationType relType =
                FactRelation.RelationType.fromString(typeValue);
        if (relType == null) {
            return new RelationParseResult.Invalid(
                    "Invalid relation type: '" + typeValue
                            + "'. Valid types: independent, equivalent, supersedes");
        }
        JsonNode targetNode = relationNode.get("target");
        String target = targetNode != null && targetNode.isString()
                ? targetNode.asString() : null;
        return new RelationParseResult.Parsed(new FactRelation(relType, target));
    }
}
