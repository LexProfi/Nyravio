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
package ai.evacortex.nyravio.corpus;

import java.util.List;
import java.util.Map;

public record VectorSearchResponse(
        List<VectorSearchResult> results,
        boolean truncated,
        boolean scopeComplete,
        int requestedMax,
        SearchStatus status,
        String diagnostic,
        Map<String, String> sourceNames
) {
    public enum SearchStatus { DISABLED, OK, PARTIAL, UNAVAILABLE }

    public VectorSearchResponse(List<VectorSearchResult> results, boolean truncated,
                                boolean scopeComplete, int requestedMax) {
        this(results, truncated, scopeComplete, requestedMax, SearchStatus.OK, null, Map.of());
    }

    public VectorSearchResponse(List<VectorSearchResult> results, boolean truncated,
                                boolean scopeComplete, int requestedMax, SearchStatus status) {
        this(results, truncated, scopeComplete, requestedMax, status, null, Map.of());
    }
    public VectorSearchResponse(List<VectorSearchResult> results, boolean truncated,
                                boolean scopeComplete, int requestedMax, SearchStatus status, String diagnostic) {
        this(results, truncated, scopeComplete, requestedMax, status, diagnostic, Map.of());
    }
}
