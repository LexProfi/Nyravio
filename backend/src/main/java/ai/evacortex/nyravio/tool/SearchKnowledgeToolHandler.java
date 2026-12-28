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

import ai.evacortex.nyravio.corpus.DocumentEvidence;
import ai.evacortex.nyravio.corpus.KnowledgeRetrievalProperties;
import ai.evacortex.nyravio.corpus.KnowledgeRetrievalModeResolver;
import ai.evacortex.nyravio.corpus.VectorSearchResponse;
import ai.evacortex.nyravio.corpus.VectorSearchResult;
import ai.evacortex.nyravio.corpus.VectorSearchService;
import ai.evacortex.nyravio.llm.AccumulatedToolCall;
import ai.evacortex.nyravio.llm.ToolCallResult;
import ai.evacortex.nyravio.llm.ToolDefinition;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class SearchKnowledgeToolHandler implements BuiltInToolHandler {

    private static final Logger log = LoggerFactory.getLogger(SearchKnowledgeToolHandler.class);

    static final String TOOL_NAME = "search_knowledge";

    static final String DESCRIPTION =
            "Find document evidence in permitted collections. Cite only supplied passages. "
            + "Flag gaps and distinguish assumptions.";

    static final String PARAMETERS_SCHEMA = """
            {"type":"object","properties":{"query":{"type":"string","minLength":1,\
            "description":"Focused question about uploaded sources"},\
            "collection_id":{"type":"string",\
            "description":"Known collection ID only, omit to search available sources"}},\
            "required":["query"]}""";

    private static final ToolDefinition DEFINITION =
            new ToolDefinition(TOOL_NAME, DESCRIPTION, PARAMETERS_SCHEMA);

    private final VectorSearchService vectorSearchService;
    private final KnowledgeRetrievalProperties retrievalProperties;
    private final ObjectMapper objectMapper;
    private final KnowledgeRetrievalModeResolver modeResolver;
    private final java.util.concurrent.Executor taskExecutor;

    public SearchKnowledgeToolHandler(VectorSearchService vectorSearchService,
                                      KnowledgeRetrievalProperties retrievalProperties,
                                      ObjectMapper objectMapper, KnowledgeRetrievalModeResolver modeResolver,
                                      @org.springframework.beans.factory.annotation.Qualifier("tenantTaskExecutor")
                                      java.util.concurrent.Executor taskExecutor) {
        this.vectorSearchService = vectorSearchService;
        this.retrievalProperties = retrievalProperties;
        this.objectMapper = objectMapper;
        this.modeResolver = modeResolver;
        this.taskExecutor = taskExecutor;
    }

    @Override
    public String toolName() {
        return TOOL_NAME;
    }

    @Override
    public ToolDefinition toolDefinition() {
        return DEFINITION;
    }

    @Override public boolean canRunConcurrently() { return true; }

    @Override
    public ToolExecutionType executionType() {
        return ToolExecutionType.RESULT_BACK;
    }

    @Override
    public CompletableFuture<ToolCallResult> execute(
            AccumulatedToolCall call,
            ToolDispatchContext context) {
        try {
            // Return promptly so the dispatcher's start guard does not hold the cancellation lock.
            return CompletableFuture.supplyAsync(() -> executeSearch(call, context), taskExecutor);
        } catch (java.util.concurrent.RejectedExecutionException e) {
            return CompletableFuture.completedFuture(new ToolCallResult.Failure(
                    call.toolCallId(), call.name(), "Knowledge search capacity exhausted"));
        }
    }

    private ToolCallResult executeSearch(AccumulatedToolCall call, ToolDispatchContext context) {
        try {
            Map<String, AtomicInteger> counters = context.toolInvocationCounters();
            if (counters != null) {
                int count = counters
                        .computeIfAbsent(TOOL_NAME, k -> new AtomicInteger(0))
                        .incrementAndGet();
                if (count > retrievalProperties.invocationCap()) {
                    return new ToolCallResult.Failure(
                        call.toolCallId(), call.name(),
                            "Knowledge search invocation limit reached ("
                                    + retrievalProperties.invocationCap() + " per turn)");
                }
            }

            JsonNode args = objectMapper.readTree(call.arguments());

            JsonNode queryNode = args.get("query");
            if (queryNode == null || !queryNode.isString() || queryNode.asString().isBlank()) {
                return new ToolCallResult.Failure(
                        call.toolCallId(), call.name(),
                        "Missing required parameter: query");
            }

            String query = queryNode.asString();
            JsonNode collectionNode = args.get("collection_id");
            if (collectionNode != null && !collectionNode.isString()) {
                return new ToolCallResult.Failure(call.toolCallId(), call.name(), "Invalid collection_id");
            }
            String collectionId = collectionNode != null && !collectionNode.isNull()
                    ? collectionNode.asString() : null;

            VectorSearchResponse searchResponse = vectorSearchService.searchForTool(
                    context.tenantId(), context.userId(),
                    context.projectId(),
                    query, collectionId, retrievalProperties.topCount(),
                    () -> modeResolver.resolve(context.tenantId(), null, context.resolvedModelId()), context.executionControl());

            List<VectorSearchResult> results = searchResponse.results();
            if (searchResponse.status() == VectorSearchResponse.SearchStatus.UNAVAILABLE
                    || (searchResponse.status() == VectorSearchResponse.SearchStatus.PARTIAL && results.isEmpty())) {
                return new ToolCallResult.Failure(
                        call.toolCallId(), call.name(), "Knowledge search unavailable: " + searchResponse.diagnostic());
            }

            if ("policy_disabled".equals(searchResponse.diagnostic())) {
                return new ToolCallResult.Failure(
                        call.toolCallId(), call.name(), "Knowledge retrieval is disabled for this model");
            }
            if (results.isEmpty()) {
                return new ToolCallResult.Success(
                        call.toolCallId(), call.name(),
                        searchResponse.status() == VectorSearchResponse.SearchStatus.DISABLED
                                ? "Knowledge retrieval disabled for this request."
                                : "No relevant knowledge found for the query.");
            }

            String diagnostic = searchResponse.status() == VectorSearchResponse.SearchStatus.PARTIAL
                    ? searchResponse.diagnostic() : null;
            String status = diagnostic == null ? "Knowledge search completed."
                    : objectMapper.writeValueAsString(Map.of("status", "partial", "reason", diagnostic));
            return new ToolCallResult.Success(call.toolCallId(), call.name(), status, null,
                    DocumentEvidence.tool(context.tenantId(), results, retrievalProperties.attributionTemplate(), diagnostic));

        } catch (Exception ex) {
            log.error("Failed to execute search_knowledge tool", ex);
            return new ToolCallResult.Failure(
                    call.toolCallId(), call.name(), "Internal error processing knowledge search");
        }
    }

}
