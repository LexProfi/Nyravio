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

import ai.evacortex.nyravio.search.KeywordSearchStrategy.KeywordHit;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class RankFusion {

    private RankFusion() {}

    record FusedResult(String threadId, String title, String projectId,
                       Instant updatedAt, double score, String messageId, String content) {}

    static List<FusedResult> fuse(List<KeywordHit> keywordHits,
                                  List<SemanticHit> semanticHits,
                                  int k) {
        Map<String, FusedEntry> entries = new LinkedHashMap<>();

        for (int i = 0; i < keywordHits.size(); i++) {
            KeywordHit hit = keywordHits.get(i);
            int rank = i + 1;
            entries.computeIfAbsent(hit.threadId(),
                    id -> new FusedEntry(hit.title(), hit.projectId(), hit.updatedAt(),
                            hit.messageId(), hit.content()))
                    .addScore(1.0 / (k + rank));
        }

        for (int i = 0; i < semanticHits.size(); i++) {
            SemanticHit hit = semanticHits.get(i);
            int rank = i + 1;
            entries.computeIfAbsent(hit.threadId(),
                    id -> new FusedEntry(hit.title(), hit.projectId(), hit.updatedAt(),
                            hit.messageId(), hit.content()))
                    .addScore(1.0 / (k + rank));
        }

        return entries.entrySet().stream()
                .map(e -> new FusedResult(
                        e.getKey(),
                        e.getValue().title,
                        e.getValue().projectId,
                        e.getValue().updatedAt,
                        e.getValue().score, e.getValue().messageId, e.getValue().content))
                .sorted(Comparator.comparingDouble(FusedResult::score).reversed())
                .toList();
    }

    record SemanticHit(String threadId, String title, String projectId,
                       Instant updatedAt, double relevance, String messageId, String content) {
        SemanticHit(String threadId, String title, String projectId, Instant updatedAt, double relevance) {
            this(threadId, title, projectId, updatedAt, relevance, null, null);
        }
    }

    private static final class FusedEntry {
        final String title;
        final String projectId;
        final Instant updatedAt;
        final String messageId;
        final String content;
        double score;

        FusedEntry(String title, String projectId, Instant updatedAt,
                   String messageId, String content) {
            this.messageId = messageId;
            this.content = content;
            this.title = title;
            this.projectId = projectId;
            this.updatedAt = updatedAt;
        }

        void addScore(double value) {
            this.score += value;
        }
    }
}
