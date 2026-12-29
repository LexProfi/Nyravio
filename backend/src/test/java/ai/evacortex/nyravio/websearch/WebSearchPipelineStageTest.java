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
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.ProviderRoute;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class WebSearchPipelineStageTest {

    @Mock
    private WebSearchService webSearchService;

    @Mock
    private ProviderRoute providerRoute;

    private WebSearchPipelineStage stage;

    @BeforeEach
    void setUp() {
        stage = new WebSearchPipelineStage(webSearchService);
    }

    @Test
    void priorityIs15() {
        assertThat(stage.priority()).isEqualTo(15);
    }

    @Test
    void flagAbsentReturnsUnchanged() {
        ChatCompletionRequest request = buildRequest(
                Map.of(), "Hello world");

        ChatCompletionRequest result = stage.preDispatch(
                request, providerRoute);

        assertThat(result).isSameAs(request);
    }

    @Test
    void flagFalseReturnsUnchanged() {
        ChatCompletionRequest request = buildRequest(
                Map.of("web_search_enabled", "false"), "Hello");

        ChatCompletionRequest result = stage.preDispatch(
                request, providerRoute);

        assertThat(result).isSameAs(request);
    }

    @Test
    void pipelineModeDisabledReturnsUnchanged() {
        WebSearchConfig config = new WebSearchConfig(
                true, "tavily", 5, null, null,
                10, 300, 300, false, false);
        when(webSearchService.resolveConfig()).thenReturn(config);

        ChatCompletionRequest request = buildRequest(
                Map.of("web_search_enabled", "true"), "Hello");

        ChatCompletionRequest result = stage.preDispatch(
                request, providerRoute);

        assertThat(result).isSameAs(request);
    }

    @Test
    void emptyResultsAreExplicitForTheModel() {
        WebSearchConfig config = new WebSearchConfig(
                true, "tavily", 5, null, null,
                10, 300, 300, false, true);
        when(webSearchService.resolveConfig()).thenReturn(config);
        when(webSearchService.search(any(), eq(5)))
                .thenReturn(List.of());

        ChatCompletionRequest request = buildRequest(
                Map.of("web_search_enabled", "true"), "Hello");

        ChatCompletionRequest result = stage.preDispatch(
                request, providerRoute);

        assertThat(result.messages()).anyMatch(m -> m.content().contains("no matches"));
    }

    @Test
    void failedSearchProvidesSafeModelContextInsteadOfAnEmptyClaim() {
        var config = new WebSearchConfig(true, "tavily", 5, null, null, 10, 300, 300, false, true);
        when(webSearchService.resolveConfig()).thenReturn(config);
        when(webSearchService.search(any(), eq(5))).thenThrow(new SearchFailure(SearchFailure.Kind.TIMEOUT));
        var result = stage.preDispatch(buildRequest(Map.of("web_search_enabled", "true"), "query"), providerRoute);
        assertThat(result.messages()).anyMatch(m -> m.content().contains("timed out"));
        assertThat(result.messages()).noneMatch(m -> m.role() == LlmRole.TOOL);
    }

    @Test
    void resultsInjectedAsSystemMessage() {
        WebSearchConfig config = new WebSearchConfig(
                true, "tavily", 5, null, null,
                10, 300, 300, false, true);
        when(webSearchService.resolveConfig()).thenReturn(config);
        when(webSearchService.search(eq("User question"), eq(5)))
                .thenReturn(List.of(
                        new WebSearchResult("Result A",
                                "https://a.com", "Content A")));

        ChatCompletionRequest request = buildRequest(
                Map.of("web_search_enabled", "true"),
                "User question");

        ChatCompletionRequest result = stage.preDispatch(
                request, providerRoute);

        assertThat(result).isNotSameAs(request);
        assertThat(result.messages().size())
                .isEqualTo(request.messages().size() + 2);

        assertThat(result.messages().get(1).role()).isEqualTo(LlmRole.DEVELOPER);
        assertThat(result.messages().get(1).content()).contains("cite only supplied");
        assertThat(stage.preDispatch(result, providerRoute)).isSameAs(result);
        ai.evacortex.nyravio.llm.EvidenceSerialization.assertUserData(result.messages(), "Result A");
        MessageEntry injected = result.messages().get(2);
        assertThat(injected.role()).isEqualTo(LlmRole.USER);
        assertThat(injected.content())
                .contains("--- Web Search Results ---");
        assertThat(injected.content()).contains("[1] Result A");
        assertThat(injected.content()).contains("URL: https://a.com");
        assertThat(injected.content())
                .doesNotContain("cite by number", "cite only supplied");
        assertThat(injected.content())
                .contains("--- End Web Search Results ---");
    }

    @Test
    void formatContextBlockIncludesQueryAndResults() {
        List<WebSearchResult> results = List.of(
                new WebSearchResult("Title A", "https://a.com", "Body A"),
                new WebSearchResult("Title B", "https://b.com", "Body B"));

        String block = WebSearchPipelineStage.formatContextBlock(
                "my query", results);

        assertThat(block).startsWith("--- Web Search Results ---");
        assertThat(block).contains("Query: \"my query\"");
        assertThat(block).contains("[1] Title A");
        assertThat(block).contains("[2] Title B");
        assertThat(block).endsWith("--- End Web Search Results ---");
    }

    @Test
    void currentQueryIgnoresNamedServiceSourcesAndNeverFallsBackToAnOlderTurn() {
        var previous = new MessageEntry(LlmRole.USER, "previous private request", null, null);
        var actual = new MessageEntry(LlmRole.USER, "current query", null, null);
        var attachment = new MessageEntry(LlmRole.USER, "attachment text", null, null, null, "nyravio.attachment");
        var instructions = new MessageEntry(LlmRole.USER, "instructions", null, null, null, "nyravio.prompt_library");
        var assistant = new MessageEntry(LlmRole.ASSISTANT, "previous answer", null, null);
        var blank = new MessageEntry(LlmRole.USER, "  ", null, null);

        assertThat(WebSearchPipelineStage.extractLatestUserMessage(new ChatCompletionRequest("model",
                List.of(previous, assistant, actual, attachment, instructions),
                true, null, null, null, null, null, null, null, null))).isEqualTo("current query");
        assertThat(WebSearchPipelineStage.extractLatestUserMessage(new ChatCompletionRequest("model",
                List.of(previous, assistant, attachment, instructions),
                true, null, null, null, null, null, null, null, null))).isNull();
        var request = new ChatCompletionRequest("model", List.of(previous, assistant, blank, instructions),
                true, null, null, null, null, null, null, null,
                java.util.Map.of("web_search_enabled", "true"));
        assertThat(stage.preDispatch(request, new ProviderRoute(null, "tenant", "request"))).isSameAs(request);
        org.mockito.Mockito.verifyNoInteractions(webSearchService);
    }

    @Test
    void extractLatestUserMessageFindsLastUserMessage() {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "model", List.of(
                        new MessageEntry(LlmRole.SYSTEM, "sys", null, null),
                        new MessageEntry(LlmRole.USER, "first", null, null),
                        new MessageEntry(LlmRole.ASSISTANT, "resp", null, null),
                        new MessageEntry(LlmRole.USER, "latest", null, null)),
                false, null, null, null, null, null, null, null, null);

        String msg = WebSearchPipelineStage.extractLatestUserMessage(
                request);

        assertThat(msg).isEqualTo("latest");
    }

    @Test
    void extractLatestUserMessageReturnsNullWhenNoUserMessages() {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "model", List.of(
                        new MessageEntry(LlmRole.SYSTEM, "sys", null, null)),
                false, null, null, null, null, null, null, null, null);

        String msg = WebSearchPipelineStage.extractLatestUserMessage(
                request);

        assertThat(msg).isNull();
    }

    @Test
    void noUserMessagesReturnsUnchanged() {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "model", List.of(
                        new MessageEntry(LlmRole.SYSTEM, "sys", null, null)),
                false, null, null, null, null, null, null, null,
                Map.of("web_search_enabled", "true"));

        ChatCompletionRequest result = stage.preDispatch(
                request, providerRoute);

        assertThat(result).isSameAs(request);
        verify(webSearchService, never()).search(any(), anyInt());
    }

    @Test
    void nullAuxiliaryFieldsReturnsUnchanged() {
        ChatCompletionRequest request = new ChatCompletionRequest(
                "model", List.of(), false, null, null, null,
                null, null, null, null, null);

        ChatCompletionRequest result = stage.preDispatch(
                request, providerRoute);

        assertThat(result).isSameAs(request);
    }

    @Test
    void searchResultsPlacedAdjacentToCurrentQuery() {
        WebSearchConfig config = new WebSearchConfig(
                true, "tavily", 5, null, null,
                10, 300, 300, false, true);
        when(webSearchService.resolveConfig()).thenReturn(config);
        when(webSearchService.search(eq("current question"), eq(5)))
                .thenReturn(List.of(
                        new WebSearchResult("Result",
                                "https://r.com", "Body")));

        // Multi-turn conversation with history
        ChatCompletionRequest request = new ChatCompletionRequest(
                "model-id",
                List.of(
                        new MessageEntry(LlmRole.SYSTEM, "System", null, null),
                        new MessageEntry(LlmRole.USER, "old question", null, null),
                        new MessageEntry(LlmRole.ASSISTANT, "old answer", null, null),
                        new MessageEntry(LlmRole.USER, "current question", null, null)),
                false, null, null, null, null, null, null, null,
                Map.of("web_search_enabled", "true"));

        ChatCompletionRequest result = stage.preDispatch(
                request, providerRoute);

        // Search results must appear immediately before the current
        // user query, not after system messages in stale history
        List<MessageEntry> msgs = result.messages();
        int lastUserIdx = msgs.size() - 1;
        assertThat(msgs.get(lastUserIdx).content())
                .isEqualTo("current question");
        assertThat(msgs.get(lastUserIdx - 1).content())
                .contains("Web Search Results");
    }

    private ChatCompletionRequest buildRequest(
            Map<String, String> auxFields, String userMessage) {
        return new ChatCompletionRequest(
                "model-id",
                List.of(
                        new MessageEntry(LlmRole.SYSTEM,
                                "System prompt", null, null),
                        new MessageEntry(LlmRole.USER,
                                userMessage, null, null)),
                false, null, null, null, null, null, null, null,
                auxFields);
    }
}
