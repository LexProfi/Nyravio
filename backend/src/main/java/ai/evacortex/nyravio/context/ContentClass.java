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

    BASE_INSTRUCTIONS    (1,  1,  500,  800,   false),
    RUNTIME_NOTES        (2,  2,  200,  300,   false),
    TOOL_DESCRIPTIONS    (0,  3,  2000, 4000,  false),
    DURABLE_USER_FACTS   (6,  4,  500,  800,   true),
    CONDENSED_HISTORY    (11, 5,  1000, 2000,  true),
    PRIOR_EXCERPTS       (10, 6,  800,  1500,  true),
    RETRIEVED_KNOWLEDGE  (7,  7,  1000, 2000,  true),
    REFERENCED_TURNS     (4,  8,  1000, 2000,  true),
    MULTIMODAL_CONTENT   (9,  9,  6000, 12000, true),
    RECENT_RAW_HISTORY   (5,  10, 3000, 6000,  true),
    TOOL_RESOURCES       (8,  11, 2000, 8000,  true),
    CURRENT_INTERACTION  (3,  12, 0,    0,     false);

    private final int stabilityRank;
    private final int renderRank;
    private final int defaultBudgetTokens;
    private final int hardCapTokens;
    private final boolean droppable;

    ContentClass(int stabilityRank, int renderRank,
                 int defaultBudgetTokens, int hardCapTokens,
                 boolean droppable) {
        this.stabilityRank = stabilityRank;
        this.renderRank = renderRank;
        this.defaultBudgetTokens = defaultBudgetTokens;
        this.hardCapTokens = hardCapTokens;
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

    /** Per-class absolute maximum allocation (0 = unlimited). */
    public int hardCapTokens() {
        return hardCapTokens;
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

    /** Droppable classes ordered by stability ascending (least stable first). */
    private static final List<ContentClass> DROPPABLE_STABILITY_ASC =
            Arrays.stream(values())
                    .filter(ContentClass::droppable)
                    .sorted(Comparator.comparingInt(
                            ContentClass::stabilityRank)
                            .reversed())
                    .toList();

    /** Droppable classes ordered by stability descending (most stable first),
     *  used for phase-2 sequential allocation. */
    private static final List<ContentClass> DROPPABLE_STABILITY_DESC =
            Arrays.stream(values())
                    .filter(ContentClass::droppable)
                    .sorted(Comparator.comparingInt(
                            ContentClass::stabilityRank))
                    .toList();

    public static List<ContentClass> sortedByRenderOrder() {
        return RENDER_ORDER;
    }

    public static List<ContentClass> sortedByStabilityDesc() {
        return STABILITY_DESC;
    }

    /** Droppable classes ordered least-stable-first (for hard-compression cascade). */
    public static List<ContentClass> droppableSortedByStabilityAsc() {
        return DROPPABLE_STABILITY_ASC;
    }

    /** Droppable classes ordered most-stable-first (for phase-2 allocation). */
    public static List<ContentClass> droppableSortedByStabilityDesc() {
        return DROPPABLE_STABILITY_DESC;
    }
}
