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

/**
 * Wraps vector search results with metadata about result completeness.
 *
 * <p>Distinguishes two independent completeness dimensions:
 * <ul>
 *   <li>{@code truncated} — the vector search itself had more candidates
 *       than the requested cap (retrieval candidate budget).</li>
 *   <li>{@code scopeComplete} — the full authorization universe was
 *       searched. When false, some authorized corpora were excluded
 *       (e.g., due to an operational budget or safety cap).</li>
 * </ul>
 *
 * @param results       the search results (ranked by similarity)
 * @param truncated     true if more results were available but excluded by the cap
 * @param scopeComplete true if all authorized corpora were included in the search
 * @param requestedMax  the effective result cap that was applied
 * @param status        the operational status of the search
 */
public record VectorSearchResponse(
        List<VectorSearchResult> results,
        boolean truncated,
        boolean scopeComplete,
        int requestedMax,
        SearchStatus status) {

    public enum SearchStatus {
        SUCCESS,
        TIMEOUT,
        ERROR,
        CAPACITY_EXHAUSTED
    }

    /**
     * Backwards-compatible constructor for callers that don't specify status.
     */
    public VectorSearchResponse(List<VectorSearchResult> results,
                                boolean truncated, boolean scopeComplete, int requestedMax) {
        this(results, truncated, scopeComplete, requestedMax, SearchStatus.SUCCESS);
    }
}
