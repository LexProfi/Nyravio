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
package ai.evacortex.nyravio.corpus;

import ai.evacortex.nyravio.context.AssemblyContext;
import ai.evacortex.nyravio.context.ContentBlock;
import ai.evacortex.nyravio.context.ContentClass;
import ai.evacortex.nyravio.context.ContentProvider;
import ai.evacortex.nyravio.context.TokenEstimator;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Provides retrieved knowledge content for context assembly (spec §3).
 *
 * <p>In AUTOMATIC or BOTH modes, pre-retrieves relevant document chunks
 * from in-scope corpora and formats them with attribution for the model.
 * Also generates a knowledge-sources instruction naming accessible
 * collections (spec §3.8).
 *
 * <p>Mode resolution follows spec §3.2 priority:
 * per-model override &gt; per-tenant admin config &gt; default (AUTOMATIC).
 */
@Service
public class RetrievedKnowledgeProvider implements ContentProvider {

    private static final Logger log =
            LoggerFactory.getLogger(RetrievedKnowledgeProvider.class);

    static final String KNOWLEDGE_SOURCES_HEADER =
            "You have access to the following curated knowledge collections:";
    static final String KNOWLEDGE_SOURCES_GUIDANCE =
            "When the user's question is covered by these collections, "
                    + "prefer the collection content over your training data. "
                    + "When the question falls outside the collections, "
                    + "answer from general knowledge and acknowledge the gap. "
                    + "Cite the source collection when quoting or paraphrasing.";

    private final VectorSearchService vectorSearchService;
    private final KnowledgeRetrievalProperties properties;
    private final KnowledgeRetrievalModeResolver modeResolver;

    public RetrievedKnowledgeProvider(
            VectorSearchService vectorSearchService,
            KnowledgeRetrievalProperties properties,
            KnowledgeRetrievalModeResolver modeResolver) {
        this.vectorSearchService = vectorSearchService;
        this.properties = properties;
        this.modeResolver = modeResolver;
    }

    @Override
    public ContentClass targetClass() {
        return ContentClass.RETRIEVED_KNOWLEDGE;
    }

    @Override
    public ContentBlock provide(AssemblyContext context, int budgetTokens) {
        // Skip: no embedding adapter
        if (!vectorSearchService.isAvailable(context.tenantId())) {
            return emptyBlock("embedding adapter not configured");
        }

        KnowledgeRetrievalMode mode = modeResolver.resolve(
                context.tenantId(), context.modelIdentifier());

        // Skip: mode is OFF
        if (mode == KnowledgeRetrievalMode.OFF) {
            return emptyBlock("mode is OFF");
        }

        // Skip: TOOL mode — pre-retrieval not needed
        if (mode == KnowledgeRetrievalMode.TOOL) {
            return emptyBlock("mode is TOOL (no pre-retrieval)");
        }

        // Skip: no user identity
        if (context.userId() == null || context.userId().isBlank()) {
            return emptyBlock("no user identity");
        }

        // Skip: no query
        String query = context.currentQuery();
        if (query == null || query.isBlank()) {
            return emptyBlock("empty query");
        }

        // Resolve accessible corpora for scope and attribution
        List<Corpus> corpora = vectorSearchService.resolveAccessibleCorpora(
                context.tenantId(), context.userId(), context.projectId());

        // Skip: no collections in scope
        if (corpora.isEmpty()) {
            return emptyBlock("no collections in scope");
        }

        // Build corpus name map for attribution
        Map<String, String> corpusNames = new HashMap<>();
        for (Corpus c : corpora) {
            corpusNames.put(c.getId(), c.getName() != null ? c.getName() : c.getId());
        }

        // Execute search across all in-scope corpora
        List<VectorSearchResult> results = vectorSearchService.search(
                context.tenantId(), context.userId(), context.projectId(),
                query, null, properties.topCount());

        // Build content messages
        List<MessageEntry> messages = new ArrayList<>();

        // Knowledge-sources instruction (spec §3.8)
        String sourcesInstruction = buildKnowledgeSourcesInstruction(corpora);
        messages.add(new MessageEntry(
                LlmRole.SYSTEM, sourcesInstruction, null, null));

        // Format retrieved chunks with attribution (spec §3.7)
        if (!results.isEmpty()) {
            String formattedChunks = formatChunksWithAttribution(
                    results, corpusNames);
            messages.add(new MessageEntry(
                    LlmRole.SYSTEM, formattedChunks, null, null));
        }

        int totalTokens = TokenEstimator.estimate(messages);

        // Budget-aware trimming: if over budget, reduce chunks
        if (totalTokens > budgetTokens && results.size() > 1) {
            messages = trimToBudget(results, corpusNames,
                    sourcesInstruction, budgetTokens);
            totalTokens = TokenEstimator.estimate(messages);
        }

        return new ContentBlock(
                ContentClass.RETRIEVED_KNOWLEDGE,
                messages,
                totalTokens,
                results.size(),
                results.isEmpty() ? 0.0
                        : results.getFirst().similarity(),
                totalTokens > budgetTokens
                        ? "trimmed to budget" : null,
                true);
    }

    /**
     * Build the knowledge-sources instruction (spec §3.8).
     * Names every in-scope collection and provides guidance.
     */
    String buildKnowledgeSourcesInstruction(List<Corpus> corpora) {
        StringBuilder sb = new StringBuilder(KNOWLEDGE_SOURCES_HEADER);
        for (Corpus c : corpora) {
            sb.append("\n- ").append(
                    c.getName() != null ? c.getName() : c.getId());
        }
        sb.append('\n').append('\n').append(KNOWLEDGE_SOURCES_GUIDANCE);
        return sb.toString();
    }

    /**
     * Format search results with attribution (spec §3.7).
     */
    String formatChunksWithAttribution(
            List<VectorSearchResult> results,
            Map<String, String> corpusNames) {
        StringBuilder sb = new StringBuilder(
                "Retrieved knowledge (ranked by relevance):\n");
        for (VectorSearchResult r : results) {
            String corpusName = corpusNames.getOrDefault(
                    r.corpusId(), r.corpusId());
            sb.append('\n').append(String.format(
                    properties.attributionTemplate(),
                    corpusName, r.fileId(), r.textContent()));
        }
        return sb.toString();
    }

    /**
     * Trim chunks to fit within the token budget while preserving
     * the knowledge-sources instruction.
     */
    private List<MessageEntry> trimToBudget(
            List<VectorSearchResult> results,
            Map<String, String> corpusNames,
            String sourcesInstruction,
            int budgetTokens) {
        List<MessageEntry> messages = new ArrayList<>();
        messages.add(new MessageEntry(
                LlmRole.SYSTEM, sourcesInstruction, null, null));

        int instructionTokens = TokenEstimator.estimate(messages);
        int remainingBudget = budgetTokens - instructionTokens;

        if (remainingBudget <= 0) {
            return messages;
        }

        // Add chunks one at a time, highest relevance first
        StringBuilder sb = new StringBuilder(
                "Retrieved knowledge (ranked by relevance):\n");
        int currentTokens = TokenEstimator.estimate(sb.toString());

        for (VectorSearchResult r : results) {
            String corpusName = corpusNames.getOrDefault(
                    r.corpusId(), r.corpusId());
            String chunk = String.format(
                    "\n" + properties.attributionTemplate(),
                    corpusName, r.fileId(), r.textContent());
            int chunkTokens = TokenEstimator.estimate(chunk);

            if (currentTokens + chunkTokens > remainingBudget) {
                break;
            }
            sb.append(chunk);
            currentTokens += chunkTokens;
        }

        if (currentTokens > TokenEstimator.estimate(
                "Retrieved knowledge (ranked by relevance):\n")) {
            messages.add(new MessageEntry(
                    LlmRole.SYSTEM, sb.toString(), null, null));
        }

        return messages;
    }

    private ContentBlock emptyBlock(String reason) {
        return new ContentBlock(
                ContentClass.RETRIEVED_KNOWLEDGE,
                List.of(), 0, 0, 0.0, reason, false);
    }
}
