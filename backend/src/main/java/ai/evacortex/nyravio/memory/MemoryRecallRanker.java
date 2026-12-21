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
package ai.evacortex.nyravio.memory;

import ai.evacortex.nyravio.llm.PromptPipeline;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Ranks the caller's authorized candidates without expanding the search scope. */
final class MemoryRecallRanker {
    private static final Logger log = LoggerFactory.getLogger(MemoryRecallRanker.class);
    private static final int MAX_RECOVERY_PER_REQUEST = 5;
    private static final int RRF_K = 60;

    private final MemoryVectorService vectorService;

    MemoryRecallRanker(MemoryVectorService vectorService) {
        this.vectorService = vectorService;
    }

    List<UserFact> rank(String tenantId, List<UserFact> visible, String projectId,
                        String query, int topK, double minRelevance) {
        List<UserFact> activeFacts = new ArrayList<>(visible);
        if (activeFacts.isEmpty()) {
            return List.of();
        }

        // Project precedence in exact dedup: project-scoped facts matching the
        // requested project take precedence over global duplicates.
        if (projectId != null) {
            activeFacts.sort((a, b) -> {
                boolean aProject = projectId.equals(a.getProjectId());
                boolean bProject = projectId.equals(b.getProjectId());
                if (aProject != bProject) return aProject ? -1 : 1;
                return 0;
            });
        }
        Set<String> seenContent = new HashSet<>();
        List<UserFact> deduped = new ArrayList<>();
        for (UserFact fact : activeFacts) {
            String normalized = fact.getContent().toLowerCase(Locale.ROOT).strip();
            if (seenContent.add(normalized)) {
                deduped.add(fact);
            }
        }
        activeFacts = deduped;

        if (activeFacts.isEmpty()) {
            return List.of();
        }

        if (query == null || query.isBlank()) {
            return activeFacts.subList(0, Math.min(topK, activeFacts.size()));
        }

        // Lexical scoring
        Map<String, Double> lexicalScores = scoreLexical(activeFacts, query);

        // Semantic scoring (graceful degradation if unavailable)
        Map<String, Double> semanticScores = scoreSemantic(
                tenantId, activeFacts, query, topK * 2, minRelevance);

        // Hybrid fusion: reciprocal rank fusion (k=60)
        PromptPipeline.checkInterrupted();
        return rankFusion(activeFacts, lexicalScores, semanticScores, topK);
    }

    private static Map<String, Double> scoreLexical(List<UserFact> facts, String query) {
        String[] keywords = query.toLowerCase(Locale.ROOT).split("\\s+");
        Map<String, Double> scores = new LinkedHashMap<>();

        for (UserFact fact : facts) {
            String lower = fact.getContent().toLowerCase(Locale.ROOT);
            int matchCount = 0;
            for (String keyword : keywords) {
                if (!keyword.isEmpty() && lower.contains(keyword)) {
                    matchCount++;
                }
            }
            if (matchCount > 0) {
                scores.put(fact.getId(), (double) matchCount / keywords.length);
            }
        }
        return scores;
    }

    private Map<String, Double> scoreSemantic(String tenantId, List<UserFact> facts,
                                               String query, int maxResults,
                                               double minRelevance) {
        PromptPipeline.checkInterrupted();
        if (!vectorService.isAvailable(tenantId)) {
            return Map.of();
        }
        List<String> factIds = facts.stream().map(UserFact::getId).toList();
        Map<String, Integer> versionMap = facts.stream()
                .collect(Collectors.toMap(UserFact::getId, UserFact::getVersion));
        List<MemoryVectorService.ScoredFactId> results =
                vectorService.findSimilar(tenantId, factIds, versionMap, query, maxResults);
        Map<String, Double> scores = new LinkedHashMap<>();
        for (MemoryVectorService.ScoredFactId scored : results) {
            if (scored.similarity() >= minRelevance) {
                scores.put(scored.factId(), scored.similarity());
            }
        }
        // Limited recovery: re-index facts with missing, stale, or incompatible
        // vectors based on actual storage state, not top-K set difference.
        PromptPipeline.checkInterrupted();
        List<String> needsReindex = vectorService.findFactIdsNeedingReindex(
                tenantId, factIds, versionMap);
        if (!needsReindex.isEmpty()) {
            Map<String, UserFact> factById = facts.stream()
                    .collect(Collectors.toMap(UserFact::getId, f -> f));
            int limit = Math.min(needsReindex.size(), MAX_RECOVERY_PER_REQUEST);
            for (int i = 0; i < limit; i++) {
                UserFact f = factById.get(needsReindex.get(i));
                if (f != null) {
                    try {
                        PromptPipeline.checkInterrupted();
                        vectorService.recoverFact(f);
                    } catch (Exception e) {
                        PromptPipeline.preserveContextCancellation(e);
                        log.warn("Failed to recover vector for fact {}: {}", f.getId(), e.getMessage());
                    }
                }
            }
        }
        return scores;
    }

    /**
     * Reciprocal Rank Fusion (RRF) with k=60. Facts that appear in both
     * semantic and lexical rankings receive boosted combined scores.
     * Facts with zero lexical AND zero semantic score are excluded.
     */
    private static List<UserFact> rankFusion(List<UserFact> candidates,
                                       Map<String, Double> lexicalScores,
                                       Map<String, Double> semanticScores,
                                       int topK) {
        Map<String, Double> rrfScores = new LinkedHashMap<>();
        addRanks(rrfScores, lexicalScores);
        addRanks(rrfScores, semanticScores);

        if (rrfScores.isEmpty()) {
            return List.of();
        }

        // Build ID → fact lookup
        Map<String, UserFact> byId = new LinkedHashMap<>();
        for (UserFact f : candidates) {
            byId.put(f.getId(), f);
        }

        return rrfScores.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .limit(topK)
                .map(e -> byId.get(e.getKey()))
                .filter(f -> f != null)
                .toList();
    }

    private static void addRanks(Map<String, Double> combined, Map<String, Double> scores) {
        List<String> ranked = scores.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .map(Map.Entry::getKey)
                .toList();
        for (int i = 0; i < ranked.size(); i++) {
            combined.merge(ranked.get(i), 1.0 / (RRF_K + i + 1), Double::sum);
        }
    }
}
