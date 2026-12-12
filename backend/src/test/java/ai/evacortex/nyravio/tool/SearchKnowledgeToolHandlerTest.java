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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.corpus.KnowledgeRetrievalProperties;
import ai.evacortex.nyravio.corpus.VectorSearchResponse;
import ai.evacortex.nyravio.corpus.VectorSearchResult;
import ai.evacortex.nyravio.corpus.VectorSearchService;
import ai.evacortex.nyravio.llm.AccumulatedToolCall;
import ai.evacortex.nyravio.llm.ToolCallResult;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class SearchKnowledgeToolHandlerTest {

    @Mock private VectorSearchService vectorSearchService;

    @Mock private ai.evacortex.nyravio.corpus.KnowledgeRetrievalModeResolver modeResolver;
    private SearchKnowledgeToolHandler handler;

    private final ToolDispatchContext context =
            new ToolDispatchContext(
                    "tenant", "user", null, "corr", null);

    private final KnowledgeRetrievalProperties retrievalProperties =
            new KnowledgeRetrievalProperties(null, 0, 0.0, 0, 0, null, 0);

    @BeforeEach
    void setUp() {
        handler = new SearchKnowledgeToolHandler(
                vectorSearchService, retrievalProperties, new ObjectMapper(), modeResolver, Runnable::run);
    }

    @Test
    void toolName() {
        assertThat(handler.toolName()).isEqualTo("search_knowledge");
    }

    @Test
    void toolDefinitionMatchesName() {
        assertThat(handler.toolDefinition().name())
                .isEqualTo("search_knowledge");
    }

    @Test
    void toolDefinitionHasSchema() {
        assertThat(handler.toolDefinition().parametersSchema())
                .contains("query")
                .contains("collection_id")
                .contains("required");
    }

    @Test
    void executionTypeIsResultBack() {
        assertThat(handler.executionType())
                .isEqualTo(ToolExecutionType.RESULT_BACK);
    }

    @Test
    void executeReturnsFailure_whenPolicyUnavailable() {
        when(vectorSearchService.searchForTool(eq("tenant"), eq("user"), isNull(), any(), isNull(), eq(5), any(), isNull()))
                .thenReturn(new VectorSearchResponse(List.of(), false, true, 0,
                        VectorSearchResponse.SearchStatus.UNAVAILABLE, "policy_unavailable"));

        var call = new AccumulatedToolCall(
                0, "c1", "search_knowledge",
                "{\"query\":\"deployment process\"}");

        ToolCallResult result =
                handler.execute(call, context).join();

        assertThat(result)
                .isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("policy_unavailable");
    }

    @Test
    void unavailableRetrievalReturnsToolFailure() {
        when(vectorSearchService.searchForTool(eq("tenant"), eq("user"), isNull(), eq("test"), isNull(), eq(5), any(), isNull()))
                .thenReturn(new VectorSearchResponse(List.of(), false, true, 0,
                        VectorSearchResponse.SearchStatus.UNAVAILABLE, "deadline_exceeded"));
        var call = new AccumulatedToolCall(0, "c1", "search_knowledge", """
                {"query":"test"}
                """);
        assertThat(handler.execute(call, context).join()).isInstanceOfSatisfying(
                ToolCallResult.Failure.class, failure -> assertThat(failure.errorMessage())
                        .contains("deadline_exceeded"));
    }

    @Test
    void partialLexicalResultReportsDiagnosticWithoutInventedSimilarity() {
        when(vectorSearchService.searchForTool(eq("tenant"), eq("user"), isNull(), eq("test"), isNull(), eq(5), any(), isNull()))
                .thenReturn(new VectorSearchResponse(List.of(new VectorSearchResult(
                        "chunk", "file", "corpus", 0, "Matching text", null)),
                        false, true, 5, VectorSearchResponse.SearchStatus.PARTIAL, "dense_timeout"));
        var call = new AccumulatedToolCall(0, "c1", "search_knowledge", """
                {"query":"test"}
                """);
        assertThat(handler.execute(call, context).join()).isInstanceOfSatisfying(
                ToolCallResult.Success.class, success -> {
                    assertThat(success.content()).contains("\"status\":\"partial\"", "dense_timeout")
                            .doesNotContain("Matching text", "Similarity");
                    assertThat(success.evidence().hits().getFirst().textContent()).isEqualTo("Matching text");
                });
    }

    @Test
    void executeReturnsSuccess_withResults() {
        when(vectorSearchService.searchForTool(
                eq("tenant"), eq("user"), isNull(),
                eq("deployment process"), any(), anyInt(), any(), isNull()))
                .thenReturn(new VectorSearchResponse(List.of(new VectorSearchResult(
                        "chunk-1", "file-1", "corpus-1", 0,
                        "Deployment is done via CI/CD pipeline.", 0.85)), false, true, 5));

        var call = new AccumulatedToolCall(
                0, "c1", "search_knowledge",
                "{\"query\":\"deployment process\"}");

        ToolCallResult result =
                handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        var success = (ToolCallResult.Success) result;
        assertThat(success.content()).doesNotContain("Deployment");
        assertThat(success.evidence().hits().getFirst().textContent()).contains("Deployment is done via CI/CD pipeline.");
        assertThat(success.evidence().hits().getFirst().similarity()).isEqualTo(0.85);
    }

    @Test
    void executeReturnsSuccess_noResults() {
        when(vectorSearchService.searchForTool(
                eq("tenant"), eq("user"), isNull(),
                eq("obscure topic"), any(), anyInt(), any(), isNull()))
                .thenReturn(new VectorSearchResponse(List.of(), false, true, 5));

        var call = new AccumulatedToolCall(
                0, "c1", "search_knowledge",
                "{\"query\":\"obscure topic\"}");

        ToolCallResult result =
                handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        assertThat(((ToolCallResult.Success) result).content())
                .contains("No relevant knowledge found");
    }

    @Test
    void executeReturnsFailure_missingQuery() {

        var call = new AccumulatedToolCall(
                0, "c1", "search_knowledge", "{}");

        ToolCallResult result =
                handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("Missing required parameter: query");
    }

    @Test
    void executeWithCollectionId() {
        when(vectorSearchService.searchForTool(
                eq("tenant"), eq("user"), isNull(),
                eq("test"), eq("corpus-42"), anyInt(), any(), isNull()))
                .thenReturn(new VectorSearchResponse(List.of(new VectorSearchResult(
                        "c1", "f1", "corpus-42", 0, "Result text", 0.9)), false, true, 5));

        var call = new AccumulatedToolCall(
                0, "c1", "search_knowledge",
                "{\"query\":\"test\",\"collection_id\":\"corpus-42\"}");

        ToolCallResult result =
                handler.execute(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        assertThat(((ToolCallResult.Success) result).evidence().hits().getFirst().textContent())
                .contains("Result text");
    }

    @Test
    void executePreservesCallId() {
        when(vectorSearchService.searchForTool(eq("tenant"), eq("user"), isNull(), any(), isNull(), eq(5), any(), isNull()))
                .thenReturn(new VectorSearchResponse(List.of(), false, true, 0,
                        VectorSearchResponse.SearchStatus.UNAVAILABLE, "policy_unavailable"));

        var call = new AccumulatedToolCall(
                0, "call_77", "search_knowledge",
                "{\"query\":\"test\"}");

        ToolCallResult result =
                handler.execute(call, context).join();

        assertThat(result.toolCallId()).isEqualTo("call_77");
    }

    @Test
    void executePassesProjectIdFromContext() {
        var projectContext = new ToolDispatchContext(
                "tenant", "user", "proj-1", "corr", null);
        when(vectorSearchService.searchForTool(
                eq("tenant"), eq("user"), eq("proj-1"),
                eq("test query"), isNull(), anyInt(), any(), isNull()))
                .thenReturn(new VectorSearchResponse(List.of(new VectorSearchResult(
                        "c1", "f1", "corpus-1", 0, "Content", 0.9)), false, true, 5));

        var call = new AccumulatedToolCall(
                0, "c1", "search_knowledge",
                "{\"query\":\"test query\"}");

        ToolCallResult result =
                handler.execute(call, projectContext).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        verify(vectorSearchService).searchForTool(
                eq("tenant"), eq("user"), eq("proj-1"),
                eq("test query"), isNull(), anyInt(), any(), isNull());
    }

    @Test
    void executeWithNullProjectId_passesNull() {
        when(vectorSearchService.searchForTool(
                eq("tenant"), eq("user"), isNull(),
                eq("test"), isNull(), anyInt(), any(), isNull()))
                .thenReturn(new VectorSearchResponse(List.of(), false, true, 5));

        var call = new AccumulatedToolCall(
                0, "c1", "search_knowledge",
                "{\"query\":\"test\"}");

        handler.execute(call, context).join();

        verify(vectorSearchService).searchForTool(
                eq("tenant"), eq("user"), isNull(),
                eq("test"), isNull(), anyInt(), any(), isNull());
    }

    @Test
    void invocationCapEnforced() {
        var counters = new ConcurrentHashMap<String, AtomicInteger>();
        counters.put("search_knowledge",
                new AtomicInteger(retrievalProperties.invocationCap()));
        var capContext = new ToolDispatchContext(
                "tenant", "user", null, "corr", null, counters);

        var call = new AccumulatedToolCall(
                0, "c1", "search_knowledge",
                "{\"query\":\"test\"}");

        ToolCallResult result = handler.execute(call, capContext).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("invocation limit reached");
    }

    @Test
    void invocationCapNotReached_executesNormally() {
        var counters = new ConcurrentHashMap<String, AtomicInteger>();
        var capContext = new ToolDispatchContext(
                "tenant", "user", null, "corr", null, counters);

        when(vectorSearchService.searchForTool(
                eq("tenant"), eq("user"), isNull(),
                eq("test"), isNull(), anyInt(), any(), isNull()))
                .thenReturn(new VectorSearchResponse(List.of(), false, true, 5));

        var call = new AccumulatedToolCall(
                0, "c1", "search_knowledge",
                "{\"query\":\"test\"}");

        ToolCallResult result = handler.execute(call, capContext).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        assertThat(counters.get("search_knowledge").get()).isEqualTo(1);
    }

    @Test
    void resultsIncludeAttribution() {
        when(vectorSearchService.searchForTool(
                eq("tenant"), eq("user"), isNull(),
                eq("test"), isNull(), anyInt(), any(), isNull()))
                .thenReturn(new VectorSearchResponse(List.of(new VectorSearchResult(
                        "c1", "f1", "corpus-1", 0, "Answer text", 0.9,
                        "Company KB", "guide.pdf")), false, true, 5));

        var call = new AccumulatedToolCall(
                0, "c1", "search_knowledge",
                "{\"query\":\"test\"}");

        ToolCallResult result = handler.execute(call, context).join();
        var hit = ((ToolCallResult.Success) result).evidence().hits().getFirst();
        assertThat(hit.corpusName()).isEqualTo("Company KB");
        assertThat(hit.fileName()).isEqualTo("guide.pdf");
        assertThat(hit.textContent()).isEqualTo("Answer text");
    }
}
