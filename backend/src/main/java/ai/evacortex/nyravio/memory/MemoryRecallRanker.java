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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Ranks the caller's authorized candidates without expanding the search scope. */
final class MemoryRecallRanker {
    private static final int RRF_K = 60;

    private final MemoryVectorService vectorService;

    MemoryRecallRanker(MemoryVectorService vectorService) {
        this.vectorService = vectorService;
    }

    List<UserFact> rank(String tenantId, List<UserFact> visible, String projectId,
                        String query, int topK, double minRelevance) {
        List<UserFact> activeFacts = MemoryConflictResolver.uniqueCandidates(visible, projectId);
        if (activeFacts.isEmpty()) {
            return List.of();
        }

        if (query == null || query.isBlank()) {
            return activeFacts.subList(0, Math.min(topK, activeFacts.size()));
        }

        // Lexical scoring
        Set<String> keywords = MemoryTerms.query(query);
        if (keywords.isEmpty()) return List.of();


        // Semantic scoring (graceful degradation if unavailable)
        Map<String, Double> semanticScores = scoreSemantic(
                tenantId, activeFacts, query, topK * 2, minRelevance);

        // Hybrid fusion: reciprocal rank fusion (k=60)
        PromptPipeline.checkInterrupted();
        return fuse(activeFacts, keywords, query, semanticScores, topK);
    }

    static List<UserFact> fuse(List<UserFact> candidates, Set<String> terms, String query,
                               Map<String, Double> semantic, int topK) {
        var lexical = scoreLexical(candidates, terms, MemoryTerms.anchors(query));
        var eligible = new LinkedHashMap<String, Double>();
        for (var fact : candidates) {
            Double score = semantic.get(fact.getId());
            if (score != null) eligible.put(fact.getId(), score);
        }
        return rankFusion(candidates, lexical, eligible, topK);
    }

    // A configured floor takes precedence. Otherwise compare to the other scores,
    // with a dimension-dependent noise floor and a multiple-comparisons penalty.
    static boolean admit(double score, double threshold, int count, double mean, double sd, int dimensions) {
        if (!Double.isFinite(score) || score <= 0 || count < 1) return false;
        if (threshold > 0) return score >= threshold;
        if (count == 1) {
            // No background distribution. Require a small angular residual even for wide encoders.
            // In a singleton corpus only near-duplicates qualify without calibration.
            // Cap unexplained energy at 1% or one isotropic component, whichever is smaller.
            return 1 - score * score <= Math.min(0.01, 1.0 / dimensions);
        }
        double delta = (score - mean) * count / (count - 1);
        double variance = Math.max(0, (count * sd * sd - delta * (score - mean)) / (count - 1));
        double noise = Math.max(Math.sqrt(variance), 1 / Math.sqrt(dimensions));
        return delta > noise * Math.sqrt(2 * Math.log(count / 0.05));
    }

    private static Map<String, Double> scoreLexical(List<UserFact> facts, Set<String> keywords, Set<String> anchors) {
        Map<String, Double> scores = new LinkedHashMap<>();
        for (UserFact fact : facts) {
            PromptPipeline.checkInterrupted();
            Set<String> words = MemoryTerms.query(fact.getContent());
            int size = words.size();
            words.retainAll(keywords);
            if (words.isEmpty()) continue;
            boolean anchored = words.stream().anyMatch(anchors::contains);
            if (words.size() == 1 && keywords.size() > 1 && !anchored
                    && size > 1) continue;
            scores.put(fact.getId(), (words.size() + (anchored ? 0.5 : 0)) / keywords.size());
        }
        return scores;
    }

    private Map<String, Double> scoreSemantic(String tenantId, List<UserFact> facts,
                                               String query, int maxResults,
                                               double minRelevance) {
        PromptPipeline.checkInterrupted();
        List<String> factIds = facts.stream().sorted(java.util.Comparator.comparing(UserFact::repairOrder))
                .map(UserFact::getId).toList();
        Map<String, Integer> versionMap = facts.stream()
                .collect(Collectors.toMap(UserFact::getId, UserFact::getVersion));
        var search = vectorService.search(tenantId, factIds, versionMap, query, maxResults);
        if (search == null) return Map.of();
        var results = search.hits();
        Map<String, Double> scores = new LinkedHashMap<>();
        for (MemoryVectorService.ScoredFactId scored : results) {
            if (admit(scored.similarity(), minRelevance, search.count(), search.mean(),
                    search.deviation(), search.dimensions())) {
                scores.put(scored.factId(), scored.similarity());
            }
        }
        PromptPipeline.checkInterrupted();
        if (!search.missing().isEmpty()) {
            var missing = Set.copyOf(search.missing());
            vectorService.schedule(facts.stream().filter(f -> missing.contains(f.getId()))
                    .sorted(java.util.Comparator.comparing(UserFact::repairOrder))
                    .limit(5).toList());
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
