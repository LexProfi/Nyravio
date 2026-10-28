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

import ai.evacortex.nyravio.admin.AdminConfigEntry;
import ai.evacortex.nyravio.admin.AdminConfigRepository;
import ai.evacortex.nyravio.context.AssemblyContext;
import ai.evacortex.nyravio.context.ContentBlock;
import ai.evacortex.nyravio.context.ContentClass;
import ai.evacortex.nyravio.context.ContentProvider;
import ai.evacortex.nyravio.context.TokenEstimator;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.model.ModelRepository;
import ai.evacortex.nyravio.model.RegisteredModel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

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

    static final String ADMIN_CONFIG_KEY = "knowledge-retrieval.mode";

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
    private final AdminConfigRepository adminConfigRepository;
    private final ModelRepository modelRepository;
    private final ObjectMapper objectMapper;

    public RetrievedKnowledgeProvider(
            VectorSearchService vectorSearchService,
            KnowledgeRetrievalProperties properties,
            AdminConfigRepository adminConfigRepository,
            ModelRepository modelRepository,
            ObjectMapper objectMapper) {
        this.vectorSearchService = vectorSearchService;
        this.properties = properties;
        this.adminConfigRepository = adminConfigRepository;
        this.modelRepository = modelRepository;
        this.objectMapper = objectMapper;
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

        // Resolve operating mode (spec §3.2)
        KnowledgeRetrievalMode mode = resolveMode(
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
     * Resolve the operating mode (spec §3.2 priority order):
     * 1. Per-model explicit mode override
     * 2. Per-model boolean disable
     * 3. Per-tenant admin config
     * 4. Default from properties
     */
    KnowledgeRetrievalMode resolveMode(String tenantId,
                                        String modelIdentifier) {
        // 1-2. Per-model override
        KnowledgeRetrievalMode modelMode =
                resolveModelMode(tenantId, modelIdentifier);
        if (modelMode != null) {
            return modelMode;
        }

        // 3. Per-tenant admin config
        KnowledgeRetrievalMode tenantMode =
                resolveTenantMode(tenantId);
        if (tenantMode != null) {
            return tenantMode;
        }

        // 4. Default
        return properties.mode();
    }

    private KnowledgeRetrievalMode resolveModelMode(String tenantId,
                                                     String modelIdentifier) {
        if (tenantId == null || modelIdentifier == null) {
            return null;
        }
        try {
            return modelRepository
                    .findFirstByTenantIdAndBaseModelIdAndDeletedFalseOrderByCreatedAtAsc(
                            tenantId, modelIdentifier)
                    .map(this::extractModeFromCapabilities)
                    .orElse(null);
        } catch (Exception e) {
            log.debug("Failed to read model capabilities for {}: {}",
                    modelIdentifier, e.getMessage());
            return null;
        }
    }

    private KnowledgeRetrievalMode extractModeFromCapabilities(
            RegisteredModel model) {
        String caps = model.getCapabilities();
        if (caps == null || caps.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(caps);

            // Per-model boolean disable (spec §3.10)
            JsonNode disabledNode = node.get("retrievalDisabled");
            if (disabledNode != null && disabledNode.isBoolean()
                    && disabledNode.booleanValue()) {
                return KnowledgeRetrievalMode.OFF;
            }

            // Per-model explicit mode override (spec §3.10)
            JsonNode modeNode = node.get("knowledgeRetrievalMode");
            if (modeNode != null && modeNode.isString()) {
                return parseMode(modeNode.asString());
            }

            return null;
        } catch (Exception e) {
            log.debug("Failed to parse model capabilities JSON: {}",
                    e.getMessage());
            return null;
        }
    }

    private KnowledgeRetrievalMode resolveTenantMode(String tenantId) {
        if (tenantId == null) {
            return null;
        }
        try {
            return adminConfigRepository
                    .findByTenantIdAndConfigKey(tenantId, ADMIN_CONFIG_KEY)
                    .map(AdminConfigEntry::getConfigValue)
                    .map(this::parseTenantModeConfig)
                    .orElse(null);
        } catch (Exception e) {
            log.debug("Failed to read tenant knowledge-retrieval config: {}",
                    e.getMessage());
            return null;
        }
    }

    private KnowledgeRetrievalMode parseTenantModeConfig(String configValue) {
        if (configValue == null || configValue.isBlank()) {
            return null;
        }
        String trimmed = configValue.strip();

        // Try plain string value first
        KnowledgeRetrievalMode mode = parseMode(trimmed);
        if (mode != null) {
            return mode;
        }

        // Try JSON: {"mode": "automatic"}
        if (trimmed.startsWith("{")) {
            try {
                JsonNode node = objectMapper.readTree(trimmed);
                JsonNode modeNode = node.get("mode");
                if (modeNode != null && modeNode.isString()) {
                    return parseMode(modeNode.asString());
                }
            } catch (Exception e) {
                log.debug("Failed to parse tenant mode config JSON: {}",
                        e.getMessage());
            }
        }

        return null;
    }

    private KnowledgeRetrievalMode parseMode(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return KnowledgeRetrievalMode.valueOf(
                    value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            log.debug("Unknown knowledge retrieval mode: {}", value);
            return null;
        }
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
