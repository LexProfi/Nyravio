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

import ai.evacortex.nyravio.corpus.VectorSearchResult;
import ai.evacortex.nyravio.corpus.VectorSearchService;
import ai.evacortex.nyravio.llm.AccumulatedToolCall;
import ai.evacortex.nyravio.llm.ToolCallResult;
import ai.evacortex.nyravio.llm.ToolDefinition;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import java.util.List;
import java.util.concurrent.CompletableFuture;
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
            "Search the knowledge base for relevant information";

    static final String PARAMETERS_SCHEMA = """
            {"type":"object","properties":{"query":{"type":"string",\
            "description":"Natural language search query"},\
            "collection_id":{"type":"string",\
            "description":"Optional collection identifier to restrict search"}},\
            "required":["query"]}""";

    private static final ToolDefinition DEFINITION =
            new ToolDefinition(TOOL_NAME, DESCRIPTION, PARAMETERS_SCHEMA);

    private static final int MAX_RESULTS = 10;

    private final VectorSearchService vectorSearchService;
    private final ObjectMapper objectMapper;

    public SearchKnowledgeToolHandler(VectorSearchService vectorSearchService,
                                      ObjectMapper objectMapper) {
        this.vectorSearchService = vectorSearchService;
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
        return ToolExecutionType.RESULT_BACK;
    }

    @Override
    public CompletableFuture<ToolCallResult> execute(
            AccumulatedToolCall call,
            ToolDispatchContext context) {
        try {
            if (!vectorSearchService.isAvailable(context.tenantId())) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Failure(
                                call.toolCallId(), call.name(),
                                "Knowledge retrieval service is not configured"));
            }

            JsonNode args = objectMapper.readTree(call.arguments());

            JsonNode queryNode = args.get("query");
            if (queryNode == null || queryNode.isNull() || queryNode.asString().isBlank()) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Failure(
                                call.toolCallId(), call.name(),
                                "Missing required parameter: query"));
            }

            String query = queryNode.asString();
            JsonNode collectionNode = args.get("collection_id");
            String collectionId = collectionNode != null && !collectionNode.isNull()
                    ? collectionNode.asString() : null;

            List<VectorSearchResult> results = vectorSearchService.search(
                    context.tenantId(), context.userId(),
                    context.projectId(),
                    query, collectionId, MAX_RESULTS);

            if (results.isEmpty()) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Success(
                                call.toolCallId(), call.name(),
                                "No relevant knowledge found for the query."));
            }

            String formatted = formatResults(results);
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Success(
                            call.toolCallId(), call.name(), formatted));

        } catch (Exception ex) {
            log.error("Failed to execute search_knowledge tool", ex);
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Failure(
                            call.toolCallId(), call.name(),
                            "Internal error processing knowledge search"));
        }
    }

    private String formatResults(List<VectorSearchResult> results) {
        StringBuilder sb = new StringBuilder();
        sb.append("Found ").append(results.size()).append(" relevant knowledge chunk(s):\n\n");

        for (int i = 0; i < results.size(); i++) {
            VectorSearchResult r = results.get(i);
            sb.append("--- Result ").append(i + 1)
              .append(" (similarity: ").append(String.format("%.2f", r.similarity()))
              .append(") ---\n");
            sb.append(r.textContent());
            if (i < results.size() - 1) {
                sb.append("\n\n");
            }
        }

        return sb.toString();
    }
}
