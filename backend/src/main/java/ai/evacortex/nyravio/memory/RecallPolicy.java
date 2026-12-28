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

import java.util.Collections;
import java.util.Map;
import java.util.Set;

/** Purpose governs admission, never authorization or scope. */
record RecallPolicy(Purpose purpose, double floor, String clarification) {
    RecallPolicy(Purpose purpose, double floor) {
        this(purpose, floor, "");
    }

    /** An independent identifier or a complete multi-term clue must match the semantic lead. */
    boolean corroborates(UserFact fact, Set<String> original) {
        if (purpose != Purpose.SEARCH || clarification.isBlank()) return false;
        var clue = MemoryTerms.query(clarification);
        if (clue.isEmpty() || !Collections.disjoint(original, clue)) return false;
        var content = fact.getContent();
        if (!MemoryTerms.words(content).containsAll(clue)) return false;
        if (clue.size() == 1) return !Collections.disjoint(MemoryTerms.anchors(content), clue);
        return MemoryConflictResolver.normalize(content).contains(MemoryConflictResolver.normalize(clarification));
    }

    enum Purpose { AUTOMATIC, SEARCH }

    boolean encode() {
        return floor > 0 || purpose == Purpose.SEARCH;
    }

    /**
     * Without a configured floor semantic similarity is only a lead for
     * deliberate search. Preserve equally ranked alternatives for clarification.
     * An undifferentiated population supplies no relative evidence.
     */
    void filter(Map<?, Double> scores) {
        scores.values().removeIf(v -> !Double.isFinite(v) || v <= 0 || v < floor);
        if (floor > 0 || scores.isEmpty()) return;
        var stats = scores.values().stream().mapToDouble(Double::doubleValue).summaryStatistics();
        if (purpose == Purpose.AUTOMATIC || (stats.getCount() > 1 && stats.getMin() == stats.getMax())) {
            scores.clear();
            return;
        }
        scores.values().removeIf(score -> score < stats.getMax());
    }
}
