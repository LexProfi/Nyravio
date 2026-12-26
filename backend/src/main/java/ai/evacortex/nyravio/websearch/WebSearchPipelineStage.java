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

import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.MessageInsertion;
import ai.evacortex.nyravio.llm.PipelineStage;
import ai.evacortex.nyravio.llm.ProviderRoute;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class WebSearchPipelineStage implements PipelineStage {

    private static final Logger log =
            LoggerFactory.getLogger(WebSearchPipelineStage.class);

    static final int PRIORITY = 15;
    static final String AUX_FLAG = "web_search_enabled";
    /** Structural name marker for web search result messages. */
    public static final String WEB_SEARCH_BLOCK_NAME = "nyravio.web_search";

    private final WebSearchService webSearchService;

    public WebSearchPipelineStage(WebSearchService webSearchService) {
        this.webSearchService = webSearchService;
    }

    @Override
    public int priority() {
        return PRIORITY;
    }

    @Override
    public ChatCompletionRequest preDispatch(
            ChatCompletionRequest request, ProviderRoute route) {
        try {
            if (request.isBackgroundTask() || !isWebSearchFlagSet(request)
                    || request.messages() == null || request.messages().stream()
                    .anyMatch(m -> WEB_SEARCH_BLOCK_NAME.equals(m.name()))) {
                return request;
            }

            String query = extractLatestUserMessage(request);
            if (query == null || query.isBlank()) {
                return request;
            }

            WebSearchConfig config = webSearchService.resolveConfig();
            if (!config.pipelineModeEnabled()) {
                return request;
            }

            if (query.length() > config.maxQueryLength()) {
                query = query.substring(0, config.maxQueryLength());
            }

            List<WebSearchResult> results = webSearchService.search(
                    query, config.resultCount());

            if (results.isEmpty()) {
                return request;
            }

            String contextBlock = formatContextBlock(query, results);
            MessageEntry entry = new MessageEntry(
                    LlmRole.USER, contextBlock, null, null,
                    null, WEB_SEARCH_BLOCK_NAME);
            List<MessageEntry> newMessages =
                    MessageInsertion.insertBeforeLastUser(
                            request.messages(), entry);

            newMessages = MessageInsertion.insertAfterLastSystem(newMessages, new MessageEntry(
                    LlmRole.DEVELOPER, "For web evidence, cite only supplied result numbers such as [1] "
                    + "that support the claim. Reuse sufficient results.", null, null));

            return new ChatCompletionRequest(
                    request.modelIdentifier(),
                    newMessages,
                    request.streaming(),
                    request.samplingParameters(),
                    request.maxOutputTokens(),
                    request.tools(),
                    request.responseFormat(),
                    request.thinkingBudget(),
                    request.routingHints(),
                    request.metadata(),
                    request.auxiliaryFields());
        } catch (Exception e) {
            log.warn("Web search pipeline stage failed: {}",
                    e.getMessage());
            return request;
        }
    }

    private static boolean isWebSearchFlagSet(
            ChatCompletionRequest request) {
        if (request.auxiliaryFields() == null) {
            return false;
        }
        return "true".equals(request.auxiliaryFields().get(AUX_FLAG));
    }

    static String extractLatestUserMessage(
            ChatCompletionRequest request) {
        if (request.messages() == null) {
            return null;
        }
        for (int i = request.messages().size() - 1; i >= 0; i--) {
            MessageEntry msg = request.messages().get(i);
            // Named sources are inserted by the pipeline, never by the conversation user.
            if (msg.name() != null || msg.role() == LlmRole.SYSTEM || msg.role() == LlmRole.DEVELOPER) {
                continue;
            }
            return msg.role() == LlmRole.USER ? msg.content() : null;
        }
        return null;
    }

    static String formatContextBlock(String query,
                                     List<WebSearchResult> results) {
        StringBuilder sb = new StringBuilder();
        sb.append("--- Web Search Results ---\n");
        sb.append("Query: \"").append(query).append("\"\n");

        for (int i = 0; i < results.size(); i++) {
            WebSearchResult r = results.get(i);
            sb.append('\n');
            sb.append('[').append(i + 1).append("] ").append(r.title());
            sb.append("\nURL: ").append(r.url());
            sb.append('\n').append(r.content());
            sb.append('\n');
        }

        sb.append("\n--- End Web Search Results ---");
        return sb.toString();
    }
}
