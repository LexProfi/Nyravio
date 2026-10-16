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
package ai.evacortex.nyravio.context;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

public enum ContentClass {

    BASE_INSTRUCTIONS    (1,  1,  500,  false),
    RUNTIME_NOTES        (2,  2,  200,  false),
    TOOL_DESCRIPTIONS    (0,  3,  2000, false),
    DURABLE_USER_FACTS   (6,  4,  500,  true),
    CONDENSED_HISTORY    (11, 5,  1000, true),
    PRIOR_EXCERPTS       (10, 6,  800,  true),
    RETRIEVED_KNOWLEDGE  (7,  7,  1000, true),
    REFERENCED_TURNS     (4,  8,  1000, true),
    MULTIMODAL_CONTENT   (9,  9,  6000, true),
    RECENT_RAW_HISTORY   (5,  10, 3000, true),
    TOOL_RESOURCES       (8,  11, 2000, true),
    CURRENT_INTERACTION  (3,  12, 0,    false);

    private final int stabilityRank;
    private final int renderRank;
    private final int defaultBudgetTokens;
    private final boolean droppable;

    ContentClass(int stabilityRank, int renderRank,
                 int defaultBudgetTokens, boolean droppable) {
        this.stabilityRank = stabilityRank;
        this.renderRank = renderRank;
        this.defaultBudgetTokens = defaultBudgetTokens;
        this.droppable = droppable;
    }

    public int stabilityRank() {
        return stabilityRank;
    }

    public int renderRank() {
        return renderRank;
    }

    public int defaultBudgetTokens() {
        return defaultBudgetTokens;
    }

    public boolean droppable() {
        return droppable;
    }

    private static final List<ContentClass> RENDER_ORDER =
            Arrays.stream(values())
                    .sorted(Comparator.comparingInt(
                            ContentClass::renderRank))
                    .toList();

    private static final List<ContentClass> STABILITY_DESC =
            Arrays.stream(values())
                    .filter(cc -> cc.stabilityRank > 0)
                    .sorted(Comparator.comparingInt(
                            ContentClass::stabilityRank)
                            .reversed())
                    .toList();

    public static List<ContentClass> sortedByRenderOrder() {
        return RENDER_ORDER;
    }

    public static List<ContentClass> sortedByStabilityDesc() {
        return STABILITY_DESC;
    }
}
