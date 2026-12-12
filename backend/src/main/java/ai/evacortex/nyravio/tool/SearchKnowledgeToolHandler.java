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
import java.util.Locale;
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
            "Search the organization's knowledge base for relevant documents "
            + "and information. Use this tool when you need to find specific "
            + "facts, procedures, policies, or technical details that may be "
            + "stored in uploaded document collections. Returns the most "
            + "relevant text passages ranked by similarity to your query.";

    static final String PARAMETERS_SCHEMA = """
            {"type":"object","properties":{"query":{"type":"string",\
            "description":"Natural language search query"},\
            "collection_id":{"type":"string",\
            "description":"Optional collection identifier to restrict search"}},\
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
            if (queryNode == null || queryNode.isNull() || queryNode.asString().isBlank()) {
                return new ToolCallResult.Failure(
                        call.toolCallId(), call.name(),
                        "Missing required parameter: query");
            }

            String query = queryNode.asString();
            JsonNode collectionNode = args.get("collection_id");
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

            String formatted = formatResults(results,
                    searchResponse.truncated(), searchResponse.scopeComplete());
            if (searchResponse.status() == VectorSearchResponse.SearchStatus.PARTIAL) {
                formatted = objectMapper.writeValueAsString(Map.of("status", "partial",
                        "reason", searchResponse.diagnostic(), "content", formatted));
            }
            return new ToolCallResult.Success(call.toolCallId(), call.name(), formatted);

        } catch (Exception ex) {
            log.error("Failed to execute search_knowledge tool", ex);
            return new ToolCallResult.Failure(
                    call.toolCallId(), call.name(), "Internal error processing knowledge search");
        }
    }

    private String formatResults(List<VectorSearchResult> results,
                                boolean truncated, boolean scopeComplete) {
        StringBuilder sb = new StringBuilder();
        sb.append("Found ").append(results.size()).append(" relevant knowledge chunk(s)");
        if (truncated) {
            sb.append(" (results truncated — more may be available)");
        }
        if (!scopeComplete) {
            sb.append(" (partial scope — not all authorized collections were searched)");
        }
        sb.append(":\n\n");

        String template = retrievalProperties.attributionTemplate();
        for (int i = 0; i < results.size(); i++) {
            VectorSearchResult r = results.get(i);
            String corpusLabel = r.corpusName() != null ? r.corpusName() : r.corpusId();
            String fileLabel = r.fileName() != null ? r.fileName() : r.fileId();
            sb.append(String.format(Locale.ROOT, template,
                    corpusLabel, fileLabel, r.textContent()));
            if (r.similarity() != null) {
                sb.append(String.format(Locale.ROOT, "\n[Similarity: %.2f]", r.similarity()));
            }
            if (i < results.size() - 1) {
                sb.append("\n\n");
            }
        }

        return sb.toString();
    }
}
