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
        when(vectors.search("t", ids, versions, "TEA coffee", 6)).thenReturn(new MemoryVectorService.Search(List.of(
                new MemoryVectorService.ScoredFactId(b.getId(), 0.99),
                new MemoryVectorService.ScoredFactId(a.getId(), 0.5),
                new MemoryVectorService.ScoredFactId(below.getId(), 0.49)), List.of()));

        var result = ranker.rank("t", List.of(a, b, below), null, "TEA coffee", 3, 0.5);
        assertThat(result).extracting(UserFact::getId).containsExactlyInAnyOrder(a.getId(), b.getId())
                .isSorted();
        verify(vectors).search("t", ids, versions, "TEA coffee", 6);
        verify(vectors, never()).schedule(any());
    }

    @Test
    void recoverySchedulesOnlyMissingVectorsAndPreservesLexicalMatches() {
        var facts = IntStream.range(0, 6).mapToObj(i -> fact("item " + i, null)).toList();
        var ids = facts.stream().map(UserFact::getId).toList();
        when(vectors.search(eq("t"), eq(ids), anyMap(), eq("5"), eq(2)))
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
    void automaticAdmissionNeedsSeparationAndRespectsExplicitFloors() {
        for (double background : List.of(0.0, 0.39, 0.7)) {
            assertThat(MemoryRecallRanker.admit(0.31, 0, 1, 0.31, 0, background)).isFalse();
            assertThat(MemoryRecallRanker.admit(0.31, 0, 10000, 0.30, 0.04, background)).isFalse();
            assertThat(MemoryRecallRanker.admit(0.97, 0, 10000, 0.30, 0.04, background)).isTrue();
            assertThat(MemoryRecallRanker.admit(0.31, 0.31, 10000, 0.30, 0.04, background)).isTrue();
            assertThat(MemoryRecallRanker.admit(0.31, 0.32, 10000, 0.30, 0.04, background)).isFalse();
        }
    }

    @Test
    void calibratedParaphrasesSurviveSmallCollectionsAndWeakMatchesDoNot() {
        for (int size : List.of(1, 2, 5)) {
            assertThat(MemoryRecallRanker.admit(0.58, 0, size, 0.58, 0, 0.43)).isTrue();
            assertThat(MemoryRecallRanker.admit(0.40, 0, size, 0.40, 0, 0.43)).isFalse();
        }
        assertThat(MemoryRecallRanker.admit(0.63, 0, 2, 0.63, 0, 0.71)).isFalse();
        assertThat(MemoryRecallRanker.admit(0.63, 0.6, 2, 0.63, 0, 0.71)).isTrue();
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
    void calibrationUsesOnlyReferencePairsAndKeepsTheUserVectorSeparate() {
        var adapter = mock(ai.evacortex.nyravio.embedding.EmbeddingAdapter.class);
        when(adapter.dimensions()).thenReturn(8);
        var calibration = new MemoryCalibration();
        when(adapter.encodeBatch(any())).thenAnswer(call -> {
            List<String> inputs = call.getArgument(0);
            assertThat(inputs.getLast()).isEqualTo("current");
            return IntStream.range(0, inputs.size()).mapToObj(i -> {
                float[] v = new float[8];
                v[i % 8] = 1;
                v[(i + 1) % 8] = 0.1f;
                return v;
            }).toList();
        });
        var first = calibration.encode(adapter, "current", 32);
        assertThat(first.background()).isBetween(0.09, 0.1);
        assertThat(calibration.encode(adapter, "next", 32).background()).isEqualTo(first.background());
        verify(adapter).encodeBatch(any());
        verify(adapter).encode("next");
    }
}
