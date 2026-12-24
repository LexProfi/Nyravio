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
                tenantId, activeFacts, query, topK * 2, minRelevance);

        // Hybrid fusion: reciprocal rank fusion (k=60)
        PromptPipeline.checkInterrupted();
        return fuse(activeFacts, keywords, query, semanticScores, lexical(activeFacts, new MemoryTerms.Query(query, topic).candidates()), topK, topic);
    }

    static List<UserFact> fuse(List<UserFact> candidates, Set<String> terms, String query,
                               Map<String, Double> semantic, Map<String, Match> matches, int topK, String topic) {
        var anchors = MemoryTerms.anchors(query);
        var lexical = new LinkedHashMap<String, Double>();
        var topicScores = new LinkedHashMap<String, Double>();
        var prior = MemoryTerms.query(topic);
        for (var fact : candidates) {
            var match = matches.get(fact.getId());
            if (match == null) continue;
            var overlap = new java.util.HashSet<>(match.words());
            overlap.retainAll(terms);
            if (overlap.isEmpty()) {
                // Never let old hits compete with an admitted current result.
                // Require corroboration in the previous turn, not just a short input.
                if (!prior.isEmpty() && (match.words().size() >= 2
                        || (terms.size() == 1 && prior.size() == 1))) {
                    topicScores.put(fact.getId(), (double) match.words().size() / prior.size());
                }
                continue;
            }
            var primary = overlap.size() == match.words().size()
                    ? match : new Match(overlap, 0, match.population());
            double score = primary.score(terms.size(), anchors, fact);
            if (score > 0 && overlap.size() < match.words().size()) score += 0.25 / terms.size();
            if (score > 0) lexical.put(fact.getId(), score);
        }
        var eligible = new LinkedHashMap<String, Double>();
        for (var fact : candidates) {
            Double score = semantic.get(fact.getId());
            if (score != null) eligible.put(fact.getId(), score);
        }
        if (eligible.isEmpty() && lexical.isEmpty()) lexical.putAll(topicScores);
        return rankFusion(candidates, lexical, eligible, topK);
    }

    // Positive administrator floors have absolute (inclusive) cosine semantics.
    // The automatic path uses observed off-topic pairs in this encoder space.
    // Only a substantial corpus supplies a second, relative noise check.
    static boolean admit(double score, double threshold, int count, double mean, double sd, double background) {
        if (!Double.isFinite(score) || score <= 0 || count < 1) return false;
        if (threshold > 0) return score >= threshold;
        boolean calibrated = background > 0 && background < 1;
        if (calibrated && score <= background) return false;
        // Without calibration preserve the legacy near-copy allowance (at most
        // one percent residual energy), without shrinking it for wider spaces.
        if (count < 8 || sd == 0) return calibrated || 1 - score * score <= 0.01;
        // The leading candidate itself can dominate the variance. Compare with
        // the remaining scores and tighten the margin for larger searches.
        double delta = (score - mean) * count / (count - 1);
        double variance = Math.max(0, (count * sd * sd - delta * (score - mean)) / (count - 1));
        return delta > Math.sqrt(variance * 2 * Math.log(count / 0.05));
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
            var words = MemoryTerms.query(fact.getContent());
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
            if (admit(scored.similarity(), minRelevance, search.count(), search.mean(),
                    search.deviation(), search.background())) {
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
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .map(Map.Entry::getKey)
                .toList();
        for (int i = 0; i < ranked.size(); i++) {
            combined.merge(ranked.get(i), 1.0 / (RRF_K + i + 1), Double::sum);
        }
    }
}
