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
 * @param results    the search results (ranked by similarity)
 * @param truncated  true if more results were available but excluded by the cap
 * @param requestedMax the effective result cap that was applied
 */
public record VectorSearchResponse(
        List<VectorSearchResult> results,
        boolean truncated,
        int requestedMax) {}
