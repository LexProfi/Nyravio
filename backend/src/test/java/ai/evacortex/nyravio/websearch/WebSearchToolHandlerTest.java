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
package ai.evacortex.nyravio.websearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.llm.AccumulatedToolCall;
import ai.evacortex.nyravio.llm.ToolCallResult;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import ai.evacortex.nyravio.tool.ToolExecutionType;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class WebSearchToolHandlerTest {

    @Mock
    private WebSearchService webSearchService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private WebSearchToolHandler handler;

    @BeforeEach
    void setUp() {
        handler = new WebSearchToolHandler(webSearchService, objectMapper, Runnable::run);
    }

    @Test
    void toolNameIsWebSearch() {
        assertThat(handler.toolName()).isEqualTo("web_search");
    }

    @Test
    void executionTypeIsResultBack() {
        assertThat(handler.executionType())
                .isEqualTo(ToolExecutionType.RESULT_BACK);
    }

    @Test
    void toolDefinitionHasCorrectSchema() {
        assertThat(handler.toolDefinition().name()).isEqualTo("web_search");
        assertThat(handler.toolDefinition().parametersSchema())
                .contains("\"query\"");
    }

    @Test
    void successReturnsFormattedResultsOutsideDispatchGuard() throws Exception {
        var queued = new java.util.ArrayDeque<Runnable>();
        handler = new WebSearchToolHandler(webSearchService, objectMapper, queued::add);
        WebSearchConfig config = new WebSearchConfig(
                true, "tavily", 5, "env:SEARCH", null,
                10, 300, 300, true);
        when(webSearchService.resolveConfig()).thenReturn(config);
        when(webSearchService.search(config, "test query", null, null))
                .thenReturn(new SearchResults(2, List.of(
                        new WebSearchResult("Result A",
                                "https://a.com", "Content A"),
                        new WebSearchResult("Result B",
                                "https://b.com", "Content B"))));

        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "tc-1", "web_search", "{\"query\":\"test query\"}");
        ToolDispatchContext ctx = new ToolDispatchContext(
                "tenant-1", "user-1", "proj-1", "corr-1", "conv-1",
                null, null, null, null, null, null, null, new ToolDispatchContext.DispatchedFacts());
        ctx.dispatchedFacts().provenance().searchTurn().bind(config);

        CompletableFuture<ToolCallResult> future =
                handler.execute(call, ctx);
        assertThat(future).isNotDone();
        org.mockito.Mockito.verifyNoInteractions(webSearchService);
        queued.remove().run();
        ToolCallResult result = future.get();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        ToolCallResult.Success success = (ToolCallResult.Success) result;
        assertThat(success.content()).contains("[1] Result A");
        assertThat(success.content()).contains("[2] Result B");
        assertThat(success.content()).contains("URL: https://a.com");
    }

    @Test
    void toolDisabledReturnsFailure() throws Exception {
        WebSearchConfig config = new WebSearchConfig(
                true, "tavily", 5, "env:SEARCH", null,
                10, 300, 300, false);
        when(webSearchService.resolveConfig()).thenReturn(config);

        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "tc-1", "web_search", "{\"query\":\"test\"}");
        ToolDispatchContext ctx = new ToolDispatchContext(
                "tenant-1", "user-1", "proj-1", "corr-1", "conv-1",
                null, null, null, null, null, null, null, new ToolDispatchContext.DispatchedFacts());
        ctx.dispatchedFacts().provenance().searchTurn().bind(config);

        CompletableFuture<ToolCallResult> future =
                handler.execute(call, ctx);
        ToolCallResult result = future.get();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        ToolCallResult.Failure failure = (ToolCallResult.Failure) result;
        assertThat(failure.errorMessage())
                .contains("not enabled");
    }

    @Test
    void masterSwitchOffReturnsFailureEvenIfToolModeEnabled()
            throws Exception {
        WebSearchConfig config = new WebSearchConfig(
                false, "tavily", 5, "env:SEARCH", null,
                10, 300, 300, true);
        when(webSearchService.resolveConfig()).thenReturn(config);

        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "tc-1", "web_search", "{\"query\":\"test\"}");
        ToolDispatchContext ctx = new ToolDispatchContext(
                "tenant-1", "user-1", "proj-1", "corr-1", "conv-1",
                null, null, null, null, null, null, null, new ToolDispatchContext.DispatchedFacts());
        ctx.dispatchedFacts().provenance().searchTurn().bind(config);

        CompletableFuture<ToolCallResult> future =
                handler.execute(call, ctx);
        ToolCallResult result = future.get();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        ToolCallResult.Failure failure = (ToolCallResult.Failure) result;
        assertThat(failure.errorMessage()).contains("not enabled");
    }

    @Test
    void emptyResultsReturnsNoResultsMessage() throws Exception {
        WebSearchConfig config = new WebSearchConfig(
                true, "tavily", 5, "env:SEARCH", null,
                10, 300, 300, true);
        when(webSearchService.resolveConfig()).thenReturn(config);
        when(webSearchService.search(config, "test", null, null))
                .thenReturn(SearchResults.empty());

        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "tc-1", "web_search", "{\"query\":\"test\"}");
        ToolDispatchContext ctx = new ToolDispatchContext(
                "tenant-1", "user-1", "proj-1", "corr-1", "conv-1",
                null, null, null, null, null, null, null, new ToolDispatchContext.DispatchedFacts());
        ctx.dispatchedFacts().provenance().searchTurn().bind(config);

        CompletableFuture<ToolCallResult> future =
                handler.execute(call, ctx);
        ToolCallResult result = future.get();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        ToolCallResult.Success success = (ToolCallResult.Success) result;
        assertThat(success.content()).contains("No web search results");
    }

    @Test
    void malformedArgumentsReturnsFailure() throws Exception {
        WebSearchConfig config = new WebSearchConfig(
                true, "tavily", 5, "env:SEARCH", null,
                10, 300, 300, true);
        when(webSearchService.resolveConfig()).thenReturn(config);

        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "tc-1", "web_search", "{invalid json");
        ToolDispatchContext ctx = new ToolDispatchContext(
                "tenant-1", "user-1", "proj-1", "corr-1", "conv-1",
                null, null, null, null, null, null, null, new ToolDispatchContext.DispatchedFacts());
        ctx.dispatchedFacts().provenance().searchTurn().bind(config);

        CompletableFuture<ToolCallResult> future =
                handler.execute(call, ctx);
        ToolCallResult result = future.get();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
    }

    @Test
    void missingQueryReturnsFailure() throws Exception {
        WebSearchConfig config = new WebSearchConfig(
                true, "tavily", 5, "env:SEARCH", null,
                10, 300, 300, true);
        when(webSearchService.resolveConfig()).thenReturn(config);

        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "tc-1", "web_search", "{}");
        ToolDispatchContext ctx = new ToolDispatchContext(
                "tenant-1", "user-1", "proj-1", "corr-1", "conv-1",
                null, null, null, null, null, null, null, new ToolDispatchContext.DispatchedFacts());
        ctx.dispatchedFacts().provenance().searchTurn().bind(config);

        CompletableFuture<ToolCallResult> future =
                handler.execute(call, ctx);
        ToolCallResult result = future.get();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        ToolCallResult.Failure failure = (ToolCallResult.Failure) result;
        assertThat(failure.errorMessage()).contains("query");
    }

    @Test
    void formatResultsProducesNumberedOutput() {
        List<WebSearchResult> results = List.of(
                new WebSearchResult("A", "https://a.com", "Ca"),
                new WebSearchResult("B", "https://b.com", "Cb"));

        String formatted = WebSearchToolHandler.formatResults(results);

        assertThat(formatted).startsWith("[1] A");
        assertThat(formatted).contains("[2] B");
        assertThat(formatted).contains("URL: https://a.com");
        assertThat(formatted).contains("URL: https://b.com");
    }
}
