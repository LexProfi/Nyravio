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
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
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
        when(vectors.isAvailable("t")).thenReturn(true);
        when(vectors.findSimilar("t", ids, versions, "TEA coffee", 6)).thenReturn(List.of(
                new MemoryVectorService.ScoredFactId(b.getId(), 0.99),
                new MemoryVectorService.ScoredFactId(a.getId(), 0.5),
                new MemoryVectorService.ScoredFactId(below.getId(), 0.49)));

        var result = ranker.rank("t", List.of(a, b, below), null, "TEA coffee", 3, 0.5);
        assertThat(result).extracting(UserFact::getId).containsExactlyInAnyOrder(a.getId(), b.getId())
                .isSorted();
        verify(vectors).findSimilar("t", ids, versions, "TEA coffee", 6);
        verify(vectors).findFactIdsNeedingReindex("t", ids, versions);
    }

    @Test
    void recoveryAttemptsAtMostFiveIncludingFailuresAndPreservesLexicalMatches() {
        var facts = IntStream.range(0, 6).mapToObj(i -> fact("item " + i, null)).toList();
        var ids = facts.stream().map(UserFact::getId).toList();
        when(vectors.isAvailable("t")).thenReturn(true);
        when(vectors.findFactIdsNeedingReindex(eq("t"), eq(ids), anyMap())).thenReturn(ids);
        doThrow(new IllegalStateException()).when(vectors).recoverFact(facts.getFirst());

        assertThat(ranker.rank("t", facts, null, "5", 1, 0.5)).containsExactly(facts.getLast());
        verify(vectors, times(5)).recoverFact(any());
        verify(vectors, never()).recoverFact(facts.getLast());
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
}
