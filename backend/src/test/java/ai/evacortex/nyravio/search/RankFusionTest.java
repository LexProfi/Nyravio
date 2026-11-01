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
package ai.evacortex.nyravio.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import ai.evacortex.nyravio.search.KeywordSearchStrategy.KeywordHit;
import ai.evacortex.nyravio.search.RankFusion.FusedResult;
import ai.evacortex.nyravio.search.RankFusion.SemanticHit;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class RankFusionTest {

    private static final int K = 60;
    private static final Instant NOW = Instant.now();

    @Test
    void emptyBothListsReturnsEmpty() {
        List<FusedResult> fused = RankFusion.fuse(List.of(), List.of(), K);
        assertThat(fused).isEmpty();
    }

    @Test
    void keywordOnlyResultsPassThrough() {
        List<KeywordHit> keyword = List.of(
                new KeywordHit("t1", "Title 1", null, NOW, 0.9),
                new KeywordHit("t2", "Title 2", null, NOW, 0.5));

        List<FusedResult> fused = RankFusion.fuse(keyword, List.of(), K);

        assertThat(fused).hasSize(2);
        assertThat(fused.getFirst().threadId()).isEqualTo("t1");
        assertThat(fused.getFirst().score()).isCloseTo(1.0 / 61, within(1e-10));
        assertThat(fused.get(1).score()).isCloseTo(1.0 / 62, within(1e-10));
    }

    @Test
    void semanticOnlyResultsPassThrough() {
        List<SemanticHit> semantic = List.of(
                new SemanticHit("t1", "Title 1", null, NOW, 0.8));

        List<FusedResult> fused = RankFusion.fuse(List.of(), semantic, K);

        assertThat(fused).hasSize(1);
        assertThat(fused.getFirst().score()).isCloseTo(1.0 / 61, within(1e-10));
    }

    @Test
    void overlappingThreadScoresSum() {
        List<KeywordHit> keyword = List.of(
                new KeywordHit("t1", "Title 1", null, NOW, 0.9));
        List<SemanticHit> semantic = List.of(
                new SemanticHit("t1", "Title 1", null, NOW, 0.8));

        List<FusedResult> fused = RankFusion.fuse(keyword, semantic, K);

        assertThat(fused).hasSize(1);
        double expected = (1.0 / 61) + (1.0 / 61);
        assertThat(fused.getFirst().score()).isCloseTo(expected, within(1e-10));
    }

    @Test
    void noOverlapAllResultsPresent() {
        List<KeywordHit> keyword = List.of(
                new KeywordHit("t1", "Keyword", null, NOW, 0.9));
        List<SemanticHit> semantic = List.of(
                new SemanticHit("t2", "Semantic", null, NOW, 0.8));

        List<FusedResult> fused = RankFusion.fuse(keyword, semantic, K);

        assertThat(fused).hasSize(2);
        assertThat(fused).extracting(FusedResult::threadId)
                .containsExactlyInAnyOrder("t1", "t2");
    }

    @Test
    void orderingByDescendingScore() {
        List<KeywordHit> keyword = List.of(
                new KeywordHit("t1", "First", null, NOW, 0.9),
                new KeywordHit("t2", "Second", null, NOW, 0.5));
        List<SemanticHit> semantic = List.of(
                new SemanticHit("t2", "Second", null, NOW, 0.8));

        List<FusedResult> fused = RankFusion.fuse(keyword, semantic, K);

        assertThat(fused.getFirst().threadId()).isEqualTo("t2");
        assertThat(fused.get(1).threadId()).isEqualTo("t1");
    }

    @Test
    void k60ProducesExpectedValues() {
        List<KeywordHit> keyword = List.of(
                new KeywordHit("t1", "T1", null, NOW, 1.0),
                new KeywordHit("t30", "T30", null, NOW, 0.1));

        List<FusedResult> fused = RankFusion.fuse(keyword, List.of(), K);

        assertThat(fused.getFirst().score())
                .isCloseTo(1.0 / 61, within(1e-10));
        assertThat(fused.get(1).score())
                .isCloseTo(1.0 / 62, within(1e-10));
    }

    @Test
    void largeInputFusesCorrectly() {
        List<KeywordHit> keyword = new ArrayList<>();
        for (int i = 0; i < 120; i++) {
            keyword.add(new KeywordHit(
                    "kw-" + i, "Title " + i, null, NOW, 1.0 - i * 0.001));
        }
        List<SemanticHit> semantic = new ArrayList<>();
        for (int i = 0; i < 80; i++) {
            semantic.add(new SemanticHit(
                    "sem-" + i, "Sem " + i, null, NOW, 0.9 - i * 0.001));
        }

        List<FusedResult> fused = RankFusion.fuse(keyword, semantic, K);

        assertThat(fused).hasSize(200);
    }

    @Test
    void metadataPreservedFromKeywordHit() {
        Instant ts = Instant.parse("2026-01-15T10:00:00Z");
        List<KeywordHit> keyword = List.of(
                new KeywordHit("t1", "My Title", "proj-1", ts, 0.9));

        List<FusedResult> fused = RankFusion.fuse(keyword, List.of(), K);

        assertThat(fused.getFirst().title()).isEqualTo("My Title");
        assertThat(fused.getFirst().projectId()).isEqualTo("proj-1");
        assertThat(fused.getFirst().updatedAt()).isEqualTo(ts);
    }
}
