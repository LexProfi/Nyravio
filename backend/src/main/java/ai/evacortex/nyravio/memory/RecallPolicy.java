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

import java.util.Map;

/** Purpose governs admission, never authorization or scope. */
record RecallPolicy(Purpose purpose, double floor) {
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
