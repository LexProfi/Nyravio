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

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "nyravio.hybrid-search")
public record HybridSearchProperties(
        int defaultServiceLimit,
        int defaultApiPageSize,
        int maxResultCount,
        int perPathTimeoutSeconds,
        boolean hybridModeEnabled,
        int maxQueryLength,
        int minQueryLength,
        int snippetMessageFetch,
        int snippetMaxLength,
        int fusionOffsetConstant,
        double semanticMinRelevance,
        int keywordFetchMultiplier
) {

    static final int DEFAULT_SERVICE_LIMIT = 30;
    static final int DEFAULT_API_PAGE_SIZE = 50;
    static final int DEFAULT_MAX_RESULT_COUNT = 200;
    static final int DEFAULT_PER_PATH_TIMEOUT_SECONDS = 5;
    static final boolean DEFAULT_HYBRID_MODE_ENABLED = true;
    static final int DEFAULT_MAX_QUERY_LENGTH = 500;
    static final int DEFAULT_MIN_QUERY_LENGTH = 2;
    static final int DEFAULT_SNIPPET_MESSAGE_FETCH = 20;
    static final int DEFAULT_SNIPPET_MAX_LENGTH = 200;
    static final int DEFAULT_FUSION_OFFSET_CONSTANT = 60;
    static final double DEFAULT_SEMANTIC_MIN_RELEVANCE = 0.25;
    static final int DEFAULT_KEYWORD_FETCH_MULTIPLIER = 2;

    public HybridSearchProperties {
        if (defaultServiceLimit <= 0) {
            defaultServiceLimit = DEFAULT_SERVICE_LIMIT;
        }
        if (defaultApiPageSize <= 0) {
            defaultApiPageSize = DEFAULT_API_PAGE_SIZE;
        }
        if (maxResultCount <= 0) {
            maxResultCount = DEFAULT_MAX_RESULT_COUNT;
        }
        if (perPathTimeoutSeconds <= 0) {
            perPathTimeoutSeconds = DEFAULT_PER_PATH_TIMEOUT_SECONDS;
        }
        if (maxQueryLength <= 0) {
            maxQueryLength = DEFAULT_MAX_QUERY_LENGTH;
        }
        if (minQueryLength <= 0) {
            minQueryLength = DEFAULT_MIN_QUERY_LENGTH;
        }
        if (snippetMessageFetch <= 0) {
            snippetMessageFetch = DEFAULT_SNIPPET_MESSAGE_FETCH;
        }
        if (snippetMaxLength <= 0) {
            snippetMaxLength = DEFAULT_SNIPPET_MAX_LENGTH;
        }
        if (fusionOffsetConstant <= 0) {
            fusionOffsetConstant = DEFAULT_FUSION_OFFSET_CONSTANT;
        }
        if (semanticMinRelevance < 0.0 || semanticMinRelevance > 1.0) {
            semanticMinRelevance = DEFAULT_SEMANTIC_MIN_RELEVANCE;
        }
        if (keywordFetchMultiplier <= 0) {
            keywordFetchMultiplier = DEFAULT_KEYWORD_FETCH_MULTIPLIER;
        }
    }
}
