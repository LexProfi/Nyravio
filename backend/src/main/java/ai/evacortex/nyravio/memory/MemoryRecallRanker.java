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
        return rank(tenantId, visible, projectId, query, topK, minRelevance, "");
    }

    List<UserFact> rank(String tenantId, List<UserFact> visible, String projectId,
                        String query, int topK, double minRelevance, String topic) {
        List<UserFact> activeFacts = MemoryConflictResolver.uniqueCandidates(visible, projectId);
        if (activeFacts.isEmpty()) {
            return List.of();
        }

        if (query == null || query.isBlank()) {
            return activeFacts.subList(0, Math.min(topK, activeFacts.size()));
        }

        // Lexical scoring
        query = MemoryTerms.bounded(query);
        Set<String> keywords = MemoryTerms.query(query);
        if (keywords.isEmpty()) return List.of();


        // Semantic scoring (graceful degradation if unavailable)
        Map<String, Double> semanticScores = scoreSemantic(
                tenantId, activeFacts, query, candidateLimit(topK), minRelevance);

        // Hybrid fusion: reciprocal rank fusion (k=60)
        PromptPipeline.checkInterrupted();
        return fuse(activeFacts, keywords, query, semanticScores, lexical(activeFacts, new MemoryTerms.Query(query, topic).candidates()), topK, topic);
    }

    static List<UserFact> fuse(List<UserFact> candidates, Set<String> terms, String query,
                               Map<String, Double> semantic, Map<String, Match> matches, int topK, String topic) {
        var anchors = MemoryTerms.anchors(query);
        var lexical = new LinkedHashMap<String, Double>();
        var prior = MemoryTerms.query(topic);
        prior.removeAll(terms);
        var corroborated = new java.util.HashSet<String>();
        for (var fact : candidates) {
            var match = matches.get(fact.getId());
            if (match == null) continue;
            double score = match.score(terms.size(), anchors, fact);
            if (score <= 0) continue;
            lexical.put(fact.getId(), score);
            // Prior user text can only break an existing lexical tie.
            if (!prior.isEmpty() && !java.util.Collections.disjoint(prior, MemoryTerms.words(fact.getContent()))) {
                corroborated.add(fact.getId());
            }
        }
        var eligible = new LinkedHashMap<String, Double>();
        for (var fact : candidates) {
            Double score = semantic.get(fact.getId());
            if (score != null) eligible.put(fact.getId(), score);
        }
        return rankFusion(candidates, lexical, eligible, topK, corroborated);
    }

    /**
     * For unit vectors the squared distance is 2 - 2*cosine. In automatic
     * mode require a match closer than one unit (half the squared distance
     * to an orthogonal vector). This is a conservative geometric convention,
     * not a probability or an estimate learned from unrelated user facts.
     * An operator floor replaces this convention for the deployed space.
     */
    static boolean admit(double score, double threshold) {
        if (!Double.isFinite(score) || score <= 0) return false;
        return threshold > 0 ? score >= threshold : 2 - 2 * score < 1;
    }

    static int candidateLimit(int topK) {
        return Math.max(32, topK * 4);
    }

    /**
     * An absolute match can still be part of a high shared background.
     * Compare against the lower median and median absolute deviation of
     * the bounded neighbourhood. Lower medians keep a singleton or pair
     * from estimating spread from the best match itself. The universal
     * noise threshold is a conservative veto, not a confidence estimate.
     * A configured floor is authoritative even for tightly grouped hits.
     */
    static void filterSemantic(Map<?, Double> scores, double threshold) {
        scores.values().removeIf(v -> !Double.isFinite(v));
        if (threshold > 0 || scores.isEmpty()) {
            scores.values().removeIf(v -> !admit(v, threshold));
            return;
        }
        int median = (scores.size() - 1) / 2;
        double[] values = scores.values().stream().mapToDouble(Double::doubleValue).sorted().toArray();
        double center = values[median];
        double mad = java.util.Arrays.stream(values).map(v -> Math.abs(v - center)).sorted().toArray()[median];
        // Inverse normal CDF at 0.75 converts MAD to a noise scale.
        double cutoff = center + mad / 0.67448975 * Math.sqrt(2 * Math.log(values.length));
        scores.values().removeIf(v -> !admit(v, threshold) || v < cutoff);
    }

    /** Corpus evidence from the same scoped population as the candidate selection. */
    record Match(Set<String> words, double rarity, int population) {
        double score(int total, Set<String> anchors, UserFact fact) {
            if (words.isEmpty()) return 0;
            boolean named = words.stream().anyMatch(anchors::contains);
            if (words.size() == 1 && total > 1 && !named) {
                String word = words.iterator().next();
                named = MemoryTerms.anchors(fact.getContent()).contains(word)
                        || (anchors.isEmpty() && rarity == 1 && MemoryTerms.isFieldHead(fact.getContent(), word));
                // A hapax in a very small collection is weak evidence. Require a
                // substantive term and no competing explicit identifier.
                boolean rare = population >= 8 && rarity == 1 && anchors.isEmpty()
                        && word.codePointCount(0, word.length()) >= 4;
                if (!named) {
                    int size = MemoryTerms.query(fact.getContent()).size();
                    if (size > 1 && (!rare || size > 3)) return 0;
                }
            }
            return (words.size() + rarity / words.size() + (named ? 0.5 : 0)) / total;
        }
    }

    private static Map<String, Match> lexical(List<UserFact> facts, Set<String> terms) {
        var frequency = new java.util.HashMap<String, Integer>();
        var hits = new LinkedHashMap<String, Set<String>>();
        for (var fact : facts) {
            PromptPipeline.checkInterrupted();
            var words = MemoryTerms.words(fact.getContent());
            words.retainAll(terms);
            if (words.isEmpty()) continue;
            hits.put(fact.getId(), words);
            for (var word : words) frequency.merge(word, 1, Integer::sum);
        }
        var evidence = new LinkedHashMap<String, Match>();
        hits.forEach((id, words) -> evidence.put(id, new Match(words,
                words.stream().mapToDouble(w -> 1.0 / frequency.get(w)).sum(), facts.size())));
        return evidence;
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
            scores.put(scored.factId(), scored.similarity());
        }
        filterSemantic(scores, minRelevance);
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
                                       int topK, Set<String> corroborated) {
        Map<String, Double> rrfScores = new LinkedHashMap<>();
        addRanks(rrfScores, lexicalScores, corroborated);
        addRanks(rrfScores, semanticScores, Set.of());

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

    private static void addRanks(Map<String, Double> combined, Map<String, Double> scores, Set<String> corroborated) {
        List<String> ranked = scores.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed()
                        .thenComparing(e -> !corroborated.contains(e.getKey()))
                        .thenComparing(Map.Entry.comparingByKey()))
                .map(Map.Entry::getKey)
                .toList();
        for (int i = 0; i < ranked.size(); i++) {
            combined.merge(ranked.get(i), 1.0 / (RRF_K + i + 1), Double::sum);
        }
    }
}
