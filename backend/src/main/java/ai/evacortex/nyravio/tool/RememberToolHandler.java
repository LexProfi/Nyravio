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
import ai.evacortex.nyravio.memory.FactRelation;
import ai.evacortex.nyravio.memory.MemoryGroundingService;
import ai.evacortex.nyravio.memory.MemoryOperationPolicy;
import ai.evacortex.nyravio.memory.MemoryOperationResult;
import ai.evacortex.nyravio.memory.OriginAuthor;
import ai.evacortex.nyravio.memory.PersonalMemoryService;
import ai.evacortex.nyravio.memory.StoreFactCommand;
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
            "Save one permitted personal fact. Avoid duplicates. Only stored or superseded confirms a change."
            + " Do not retry no_change.";

    static final String PARAMETERS_SCHEMA = """
            {"type":"object","properties":{"fact":{"type":"string","minLength":1,"maxLength":2000,\
            "description":"One specific statement about the user"},\
            "category":{"type":"string","enum":["identity","profession",\
            "project","preference","relationship","location",\
            "technical_skill","communication_style","uncategorized"]},\
            "origin_hint":{"type":"string","enum":["direct","inferred"],\
            "description":"direct only for a verbatim personal statement, otherwise inferred (default)"},\
            "relation":{"type":"object","properties":{\
            "type":{"type":"string","enum":["independent","equivalent","supersedes"]},\
            "target":{"type":"string","description":"For supersedes or equivalent copy a same-scope search ref or exact text from the current personal memory block"}},\
            "required":["type"]}},\
            "required":["fact"]}""";

    private static final ToolDefinition DEFINITION =
            new ToolDefinition(TOOL_NAME, DESCRIPTION, PARAMETERS_SCHEMA);

    private final PersonalMemoryService memoryService;
    private final MemoryOperationPolicy operationPolicy;
    private final MemoryGroundingService groundingService;
    private final ObjectMapper objectMapper;
    private final JsonNode properties;

    public RememberToolHandler(PersonalMemoryService memoryService,
                               MemoryOperationPolicy operationPolicy,
                               MemoryGroundingService groundingService,
                               ObjectMapper objectMapper) {
        this.memoryService = memoryService;
        this.operationPolicy = operationPolicy;
        this.groundingService = groundingService;
        this.objectMapper = objectMapper;
        this.properties = objectMapper.readTree(PARAMETERS_SCHEMA).path("properties");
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

            JsonNode factNode = args.get("fact");
            if (factNode == null || !factNode.isString() || factNode.asString().isBlank()) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Failure(
                                call.toolCallId(), call.name(),
                                "Missing required parameter: fact"));
            }

            var signal = args.path("relation");
            if (factNode.asString().length() > properties.at("/fact/maxLength").asInt()
                    || !BuiltInToolHandler.validChoice(args, properties, "category")
                    || !BuiltInToolHandler.validChoice(args, properties, "origin_hint")
                    || args.has("relation") && (!signal.isObject() || !signal.has("type")
                    || !BuiltInToolHandler.validChoice(signal, properties.at("/relation/properties"), "type")
                    || signal.has("target") && !signal.get("target").isString())) {
                return CompletableFuture.completedFuture(new ToolCallResult.Failure(
                        call.toolCallId(), call.name(), "Invalid fact length, category, origin or relation."));
            }
            String fact = factNode.asString();
            JsonNode categoryNode = args.get("category");
            String category = categoryNode != null && !categoryNode.isNull()
                    ? categoryNode.asString() : null;

            String originHint = args.path("origin_hint").asString("inferred");
            FactRelation relation = signal.isObject()
                    ? FactRelation.valueOf(signal.get("type").asString().toUpperCase(java.util.Locale.ROOT)) : null;
            String relationTarget = signal.path("target").asString(null);

            // Grounding: verify source message provenance from the
            // authoritative prepared message ID. No fallback to
            // conversation search — automatic extraction requires a
            // verifiable message reference from managed request preparation.
            String preparedMessageId = context.preparedUserMessageId();
            if (preparedMessageId == null || preparedMessageId.isBlank()) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Failure(
                                call.toolCallId(), call.name(),
                                "Grounding failed: no authoritative message reference"));
            }

            MemoryGroundingService.GroundingResult grounding =
                    groundingService.verifySource(
                            preparedMessageId, context.tenantId(),
                            context.userId(), context.conversationId(),
                            originHint,
                            context.preparedUserMessageRevision());

            if (!grounding.valid()) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Failure(
                                call.toolCallId(), call.name(),
                                "Grounding verification failed: " + grounding.reason()));
            }
            // SKIPPED is not valid for automatic extraction — the source
            // must be positively verified with a resolved message ID.
            if (grounding.sourceMessageId() == null) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Failure(
                                call.toolCallId(), call.name(),
                                "Grounding failed: source message not resolved"));
            }

            // Resolve origin author from grounding or hint
            OriginAuthor origin = "direct".equals(originHint) && grounding.resolvedOriginAuthor() == OriginAuthor.USER
                    ? OriginAuthor.USER : OriginAuthor.ASSISTANT;

            // Derive operation identity from the ToolExecutionLedger
            // reservation to enable replay detection in the domain service.
            String operationId = ToolExecutionLedger.computeReservationId(
                    context.tenantId(), context.userId(),
                    context.executionId(), call.toolCallId());

            StoreFactCommand command = new StoreFactCommand.ToolRemember(
                    context.tenantId(), context.userId(),
                    fact, category,
                    context.conversationId(), context.projectId(),
                    null, origin,
                    grounding.sourceMessageId(),
                    grounding.sourceMessageRevision(),
                    relation, relationTarget,
                    operationId);

            var reference = context.memoryReference(relationTarget);
            MemoryOperationResult result = relation == FactRelation.SUPERSEDES || relation == FactRelation.EQUIVALENT
                    ? memoryService.storeFact(command, reference, context.dispatchedFacts().versions())
                    : memoryService.storeFact(command);

            return CompletableFuture.completedFuture(
                    mapResult(call, result));
        } catch (Exception ex) {
            log.error("Failed to execute remember tool", ex);
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Failure(
                            call.toolCallId(), call.name(),
                            "Internal error processing remember request"));
        }
    }

    private ToolCallResult mapResult(AccumulatedToolCall call,
                                      MemoryOperationResult result) {
        return switch (result) {
            case MemoryOperationResult.Stored s ->
                    new ToolCallResult.Success(call.toolCallId(), call.name(), "stored");
            case MemoryOperationResult.Superseded s ->
                    new ToolCallResult.Success(call.toolCallId(), call.name(), "superseded");
            case MemoryOperationResult.NoChange nc ->
                    new ToolCallResult.Success(call.toolCallId(), call.name(), "no_change");
            case MemoryOperationResult.ConservativeSkip cs ->
                    new ToolCallResult.Success(call.toolCallId(), call.name(), "conservative_skip");
            case MemoryOperationResult.NotFound nf ->
                    new ToolCallResult.Failure(call.toolCallId(), call.name(), "memory:stale_reference");
            case MemoryOperationResult.QuotaExceeded qe ->
                    new ToolCallResult.Failure(call.toolCallId(), call.name(),
                            "memory:quota_exceeded");
            case MemoryOperationResult.UserCorrectionProtected ucp ->
                    new ToolCallResult.Failure(call.toolCallId(), call.name(),
                            "Cannot override user-corrected fact");
            case MemoryOperationResult.PolicyDenied pd ->
                    new ToolCallResult.Failure(call.toolCallId(), call.name(),
                            "memory:policy_denied");
            case MemoryOperationResult.InvalidInput ii ->
                    new ToolCallResult.Failure(call.toolCallId(), call.name(),
                            "memory:invalid_input");
            case MemoryOperationResult.GroundingFailed gf ->
                    new ToolCallResult.Failure(call.toolCallId(), call.name(),
                            "Grounding failed: " + gf.reason());
            default ->
                    new ToolCallResult.Failure(call.toolCallId(), call.name(),
                            "Unexpected result");
        };
    }
}
