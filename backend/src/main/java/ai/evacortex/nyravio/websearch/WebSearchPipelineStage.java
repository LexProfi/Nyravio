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

            var trace = request.metadata() == null ? null : request.metadata().provenance();
            long started = System.nanoTime();
            String contextBlock;
            try {
                var results = webSearchService.search(query, config.resultCount());
                if (results.isEmpty()) {
                    contextBlock = "Web search completed with no matches.";
                } else {
                    var proof = trace == null ? new ai.evacortex.nyravio.llm.ResponseProvenance() : trace;
                    contextBlock = context(query, proof.format(null, results));
                }
                if (trace != null) trace.activity("web_search", results.isEmpty() ? "empty" : "completed",
                        (System.nanoTime() - started) / 1_000_000, results.size());
            } catch (SearchFailure failure) {
                contextBlock = failure.getMessage() + " Do not report this as an empty result.";
                if (trace != null) trace.activity("web_search", failure.kind().name().toLowerCase(java.util.Locale.ROOT),
                        (System.nanoTime() - started) / 1_000_000, 0);
            }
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
            log.warn("Web search pipeline stage failed");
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
        return context(query, WebSearchToolHandler.formatResults(results));
    }

    private static String context(String query, String block) {
        return "--- Web Search Results ---\nQuery: \"" + query + "\"\n\n"
                + block + "\n\n--- End Web Search Results ---";
    }
}
