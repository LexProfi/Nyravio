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
        return rank(tenantId, visible, projectId, query, topK, new RecallPolicy(RecallPolicy.Purpose.AUTOMATIC, minRelevance), "");
    }

    List<UserFact> rank(String tenantId, List<UserFact> visible, String projectId,
                        String query, int topK, RecallPolicy policy, String topic) {
        return evaluate(tenantId, visible, projectId, query, topK, policy, topic).facts();
    }

    RecallResult evaluate(String tenantId, List<UserFact> visible, String projectId,
                          String query, int topK, RecallPolicy policy, String topic) {
        List<UserFact> activeFacts = MemoryConflictResolver.uniqueCandidates(visible, projectId);
        if (policy.purpose() == RecallPolicy.Purpose.AUTOMATIC) {
            activeFacts = activeFacts.stream().filter(f -> !f.isPersistentPreference()).toList();
        }
        if (activeFacts.isEmpty()) {
            return RecallResult.empty(RecallResult.Status.NO_MATCH);
        }

        if (query == null || query.isBlank()) {
            return RecallResult.ranked(activeFacts.subList(0, Math.min(topK, activeFacts.size())), 0);
        }

        // Lexical scoring
        query = MemoryTerms.bounded(query);
        Set<String> keywords = MemoryTerms.query(query);
        if (keywords.isEmpty()) return RecallResult.empty(RecallResult.Status.NO_MATCH);

        // Semantic scoring (graceful degradation if unavailable)
        var semanticScores = scoreSemantic(
                tenantId, activeFacts, query, candidateLimit(topK), policy);

        // Hybrid fusion: reciprocal rank fusion (k=60)
        PromptPipeline.checkInterrupted();
        return fuse(activeFacts, keywords, query, semanticScores.scores(), lexical(activeFacts, keywords),
                topK, topic, policy).withEncoding(semanticScores.encoding());
    }

    static RecallResult fuse(List<UserFact> candidates, Set<String> terms, String query,
                               Map<String, Double> semantic, Map<String, Match> matches, int topK, String topic, RecallPolicy policy) {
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
        // Relative rank can strengthen an independently supported match. It
        // cannot grant access to a fact or create a mutation reference.
        int before = eligible.size();
        if (policy.floor() == 0) {
            if (lexical.isEmpty() && !policy.clarification().isBlank()) {
                var confirmed = candidates.stream().filter(f -> eligible.containsKey(f.getId()))
                        .filter(f -> policy.corroborates(f, terms)).limit(2).toList();
                if (confirmed.size() == 1) {
                    return new RecallResult(RecallResult.Status.CORROBORATED, confirmed);
                }
            }
            eligible.keySet().retainAll(lexical.keySet());
        }
        return RecallResult.ranked(rankFusion(candidates, lexical, eligible, topK, corroborated),
                before - eligible.size());
    }

    static int candidateLimit(int topK) {
        return Math.max(32, topK * 4);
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

    private record Semantic(Map<String, Double> scores, MemoryVectorService.Encoding encoding) {}

    private Semantic scoreSemantic(String tenantId, List<UserFact> facts,
                                               String query, int maxResults,
                                               RecallPolicy policy) {
        if (!policy.encode()) return new Semantic(Map.of(), MemoryVectorService.Encoding.NOT_REQUIRED);
        PromptPipeline.checkInterrupted();
        List<String> factIds = facts.stream().sorted(java.util.Comparator.comparing(UserFact::repairOrder))
                .map(UserFact::getId).toList();
        Map<String, Integer> versionMap = facts.stream()
                .collect(Collectors.toMap(UserFact::getId, UserFact::getVersion));
        var search = vectorService.search(tenantId, factIds, versionMap, query, maxResults);
        if (search == null) return new Semantic(Map.of(), MemoryVectorService.Encoding.UNAVAILABLE);
        var results = search.hits();
        Map<String, Double> scores = new LinkedHashMap<>();
        for (MemoryVectorService.ScoredFactId scored : results) {
            scores.put(scored.factId(), scored.similarity());
        }
        policy.filter(scores);
        PromptPipeline.checkInterrupted();
        if (!search.missing().isEmpty()) {
            var missing = Set.copyOf(search.missing());
            vectorService.schedule(facts.stream().filter(f -> missing.contains(f.getId()))
                    .sorted(java.util.Comparator.comparing(UserFact::repairOrder))
                    .limit(5).toList());
        }
        return new Semantic(scores, search.encoding());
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
