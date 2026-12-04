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

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration properties for the knowledge retrieval layer.
 *
 * <p>Controls operating mode, result limits, relevance thresholds,
 * attribution formatting and the knowledge-sources instruction.
 */
@ConfigurationProperties(prefix = "nyravio.knowledge-retrieval")
public record KnowledgeRetrievalProperties(
        KnowledgeRetrievalMode mode,
        int topCount,
        double minRelevance,
        int timeoutSeconds,
        int invocationCap,
        String attributionTemplate,
        int maxAccessibleCorpora,
        int chunkHardMaxCodepoints
) {

    static final KnowledgeRetrievalMode DEFAULT_MODE = KnowledgeRetrievalMode.AUTOMATIC;
    static final int DEFAULT_TOP_COUNT = 5;
    static final double DEFAULT_MIN_RELEVANCE = 0.65;
    static final int DEFAULT_TIMEOUT_SECONDS = 3;
    static final int DEFAULT_INVOCATION_CAP = 3;
    static final String DEFAULT_ATTRIBUTION_TEMPLATE = "From \"%s\" [%s]: %s";
    static final int DEFAULT_MAX_ACCESSIBLE_CORPORA = 500;
    static final int DEFAULT_CHUNK_HARD_MAX_CODEPOINTS = 8192;

    public KnowledgeRetrievalProperties {
        if (mode == null) {
            mode = DEFAULT_MODE;
        }
        if (topCount <= 0) {
            topCount = DEFAULT_TOP_COUNT;
        }
        if (minRelevance < 0.0 || minRelevance > 1.0) {
            minRelevance = DEFAULT_MIN_RELEVANCE;
        }
        if (timeoutSeconds <= 0) {
            timeoutSeconds = DEFAULT_TIMEOUT_SECONDS;
        }
        if (invocationCap <= 0) {
            invocationCap = DEFAULT_INVOCATION_CAP;
        }
        if (attributionTemplate == null || attributionTemplate.isBlank()) {
            attributionTemplate = DEFAULT_ATTRIBUTION_TEMPLATE;
        }
        if (maxAccessibleCorpora <= 0) {
            maxAccessibleCorpora = DEFAULT_MAX_ACCESSIBLE_CORPORA;
        }
        if (chunkHardMaxCodepoints <= 0) {
            chunkHardMaxCodepoints = DEFAULT_CHUNK_HARD_MAX_CODEPOINTS;
        }
    }
}
