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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class MemoryRecallRankerTest {
    private final MemoryVectorService vectors = mock(MemoryVectorService.class);
    private final MemoryRecallRanker ranker = new MemoryRecallRanker(vectors);

    @Test
    void anExplicitFieldHeadIdentifiesTheSubjectEvenInSmallCollections() {
        for (String separator : List.of(": ", " — ", " = ")) {
            var entry = fact("Preferred editor" + separator + "a lightweight local application", null);
            var other = fact("Preferred browser" + separator + "a different application", null);
            var facts = List.of(entry, other);
            assertThat(ranker.rank("t", facts, null, "Which editor should I install?", 5, 0))
                    .containsExactly(entry);
            assertThat(ranker.rank("t", facts, null, "Which preferred keyboard?", 5, 0)).isEmpty();
            assertThat(ranker.rank("t", facts, null, "Which local database?", 5, 0)).isEmpty();
        }
    }

    @Test
    void projectDuplicateWinsWithoutEmbeddingOrReorderingTheSource() {
        UserFact global = fact(" Coffee ", null);
        UserFact local = fact("coffee", "p");
        UserFact other = fact("tea", null);
        var visible = List.of(global, other, local);

        assertThat(ranker.rank("t", visible, "p", " ", 2, 0.5)).containsExactly(local, other);
        verifyNoInteractions(vectors);
    }

    @Test
    void fusionIncludesThresholdAndBreaksEqualRanksById() {
        UserFact a = fact("coffee tea", null);
        UserFact b = fact("tea", null);
        UserFact below = fact("water", null);
        var ids = List.of(a.getId(), b.getId(), below.getId());
        var versions = Map.of(a.getId(), 1, b.getId(), 1, below.getId(), 1);
        when(vectors.search("t", ids, versions, "TEA coffee", 32)).thenReturn(new MemoryVectorService.Search(List.of(
                new MemoryVectorService.ScoredFactId(b.getId(), 0.99),
                new MemoryVectorService.ScoredFactId(a.getId(), 0.5),
                new MemoryVectorService.ScoredFactId(below.getId(), 0.49)), List.of()));

        var result = ranker.rank("t", List.of(a, b, below), null, "TEA coffee", 3, 0.5);
        assertThat(result).extracting(UserFact::getId).containsExactlyInAnyOrder(a.getId(), b.getId())
                .isSorted();
        verify(vectors).search("t", ids, versions, "TEA coffee", 32);
        verify(vectors, never()).schedule(any());
    }

    @Test
    void recoverySchedulesOnlyMissingVectorsAndPreservesLexicalMatches() {
        var facts = IntStream.range(0, 6).mapToObj(i -> fact("item " + i, null)).toList();
        var ids = facts.stream().map(UserFact::getId).toList();
        when(vectors.search(eq("t"), eq(ids), anyMap(), eq("5"), eq(32)))
                .thenReturn(new MemoryVectorService.Search(List.of(), ids.subList(0, 5)));
        assertThat(ranker.rank("t", facts, null, "5", 1, 0.5)).containsExactly(facts.getLast());
        verify(vectors).schedule(facts.subList(0, 5));
    }

    private static UserFact fact(String content, String project) {
        return new UserFact("t", "u", content, "general", null, project, null);
    }

    @Test
    void respectsWordBoundariesAndTechnicalPunctuation() {
        var db = fact("Работаю с PostgreSQL", null);
        var facts = List.of(fact("Любимая еда — яблоки", null), fact("JavaScript", null), db);
        assertThat(ranker.rank("t", facts, null, "Как я могу настроить PostgreSQL?", 5, 0))
                .containsExactly(db);
        assertThat(ranker.rank("t", facts, null, "Java", 5, 0)).isEmpty();
        for (String term : List.of(".NET", "C#", "C++", "GPT", "Qwen2.5", "Spring Boot")) {
            var wanted = fact(term, null);
            assertThat(ranker.rank("t", List.of(wanted), null, "(" + term + ")?", 5, 0))
                    .containsExactly(wanted);
        }
    }

    @Test
    void isolatedGenericOverlapDoesNotDisplaceTheRequestedSubject() {
        var stack = fact("Мой основной язык Java 21", null);
        var browser = fact("Мой основной браузер Firefox", null);
        assertThat(ranker.rank("t", List.of(stack, browser), null, "Какой мой основной браузер?", 5, 0))
                .containsExactly(browser);
        assertThat(ranker.rank("t", List.of(stack), null, "основной браузер", 5, 0)).isEmpty();
        assertThat(ranker.rank("t", List.of(stack), null, "На какой версии Java я работаю?", 5, 0))
                .containsExactly(stack);
    }

    @Test
    void automaticSemanticEvidenceRequiresExplicitCalibration() {
        var values = new java.util.HashMap<String,Double>();
        values.put("invalid", Double.NaN);
        values.put("near", 0.97);
        values.put("low", 0.31);
        var configured = new java.util.HashMap<>(values);
        var search = new java.util.HashMap<>(values);
        new RecallPolicy(RecallPolicy.Purpose.AUTOMATIC, 0).filter(values);
        assertThat(values).isEmpty();
        new RecallPolicy(RecallPolicy.Purpose.AUTOMATIC, 0.31).filter(configured);
        assertThat(configured).containsOnlyKeys("near", "low");
        new RecallPolicy(RecallPolicy.Purpose.AUTOMATIC, 0.32).filter(configured);
        assertThat(configured).containsOnlyKeys("near");
        new RecallPolicy(RecallPolicy.Purpose.SEARCH, 0).filter(search);
        assertThat(search).containsOnlyKeys("near");
        search.put("equal", 0.97);
        new RecallPolicy(RecallPolicy.Purpose.SEARCH, 0).filter(search);
        assertThat(search).isEmpty();
    }

    @Test
    void boundedSearchDoesNotMultiplyRepeatedTerms() {
        assertThat(MemoryTerms.query("word ".repeat(10000))).containsExactly("word");
        assertThat(MemoryTerms.query(IntStream.range(0, 200).mapToObj(Integer::toString)
                .collect(java.util.stream.Collectors.joining(" ")))).hasSize(64);
    }

    @Test
    void aRareSubjectCanIdentifyAShortFactWithoutCapitalization() {
        var facts = new java.util.ArrayList<>(IntStream.range(0, 10).mapToObj(n -> fact("Device " + n, null)).toList());
        var rare = fact("I collect fossils", null);
        facts.add(rare);
        assertThat(ranker.rank("t", facts, null, "How should fossils be preserved?", 3, 0)).containsExactly(rare);
    }

    @Test
    void priorTopicCannotSupplyCandidatesForAnUnrelatedTurn() {
        var past = fact("compiler runtime", null);
        assertThat(ranker.rank("t", List.of(past), null, "coffee", 5, new RecallPolicy(RecallPolicy.Purpose.AUTOMATIC, 0), "compiler runtime")).isEmpty();
        assertThat(new MemoryTerms.Query("coffee", "compiler runtime").candidates()).containsExactly("coffee");
    }

    @Test
    void explicitSearchPreservesTiedLeadsButRejectsBackground() {
        var scores = new java.util.LinkedHashMap<>(java.util.Map.of(
                "first", 0.91, "second", 0.91, "a", 0.53, "b", 0.54, "c", 0.55,
                "d", 0.56, "e", 0.57, "broken", Double.NaN));
        var explicit = new java.util.LinkedHashMap<>(scores);
        new RecallPolicy(RecallPolicy.Purpose.SEARCH, 0).filter(scores);
        assertThat(scores).containsOnlyKeys("first", "second");
        new RecallPolicy(RecallPolicy.Purpose.AUTOMATIC, 0.56).filter(explicit);
        assertThat(explicit).containsOnlyKeys("first", "second", "d", "e");
    }

    @Test
    void aFactIsNotSubjectToTheSearchParameterLimit() {
        var longFact = fact(IntStream.range(0, 80).mapToObj(i -> "a" + i)
                .collect(java.util.stream.Collectors.joining(" ")) + " Zigbee", null);
        assertThat(ranker.rank("t", List.of(longFact), null, "Zigbee", 1, 0)).containsExactly(longFact);
    }

    @Test
    void unsupportedSimilarityDisclosesNeitherTextNorMutationTargets() {
        var a = fact("Orchid", null);
        var b = fact("Iris", null);
        var policy = new RecallPolicy(RecallPolicy.Purpose.SEARCH, 0);
        var lead = MemoryRecallRanker.fuse(List.of(a), java.util.Set.of("query"), "query",
                Map.of(a.getId(), 0.84), Map.of(), 5, "", policy);
        assertThat(lead.status()).isEqualTo(RecallResult.Status.POTENTIAL);
        assertThat(lead.facts()).isEmpty();
        var tied = MemoryRecallRanker.fuse(List.of(a, b), java.util.Set.of("query"), "query",
                Map.of(a.getId(), 0.84, b.getId(), 0.84), Map.of(), 5, "", policy);
        assertThat(tied.status()).isEqualTo(RecallResult.Status.AMBIGUOUS);
        assertThat(tied.facts()).isEmpty();
    }

    @Test
    void anIndependentClueCanCorroborateOnlyOneSemanticLeader() {
        var a = fact("Camera OM-5", null);
        var b = fact("Other OM-5", null);
        var query = "equipment";
        var terms = MemoryTerms.query(query);
        var scores = Map.of(a.getId(), .5, b.getId(), .5);
        var policy = new RecallPolicy(RecallPolicy.Purpose.SEARCH, 0, "OM-5");
        var read = MemoryRecallRanker.fuse(List.of(a), terms, query, scores, Map.of(), 5, "", policy);
        assertThat(read.status()).isEqualTo(RecallResult.Status.CORROBORATED);
        assertThat(read.facts()).containsExactly(a);
        assertThat(MemoryRecallRanker.fuse(List.of(a, b), terms, query, scores, Map.of(), 5, "", policy)
                .status()).isEqualTo(RecallResult.Status.AMBIGUOUS);
        for (String clue : List.of(query, "equipment OM-5", "different", "camera")) {
            var invalid = new RecallPolicy(RecallPolicy.Purpose.SEARCH, 0, clue);
            assertThat(MemoryRecallRanker.fuse(List.of(a), terms, query, scores, Map.of(), 5, "", invalid)
                    .facts()).isEmpty();
        }
    }
}
