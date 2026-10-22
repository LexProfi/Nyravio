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

import java.util.List;
import java.util.Map;

public record MemoryStatsResponse(
        long totalFacts,
        long maxFacts,
        Map<String, Long> categoryCounts,
        List<TagCount> topTags,
        long recentlyAdded,
        long recentlyAccessed
) {
    public record TagCount(String tag, long count) {}
}
