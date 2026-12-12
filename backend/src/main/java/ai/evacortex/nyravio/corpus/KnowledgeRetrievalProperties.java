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
import org.springframework.boot.context.properties.bind.ConstructorBinding;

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
        Double minRelevance,
        int timeoutSeconds,
        int invocationCap,
        String attributionTemplate,
        int maxAccessibleCorpora,
        int denseDepth,
        int lexicalDepth,
        int fusedDepth,
        int rrfConstant,
        int embeddedScanLimit,
        String denseScoreProfile
) {

    static final KnowledgeRetrievalMode DEFAULT_MODE = KnowledgeRetrievalMode.AUTOMATIC;
    static final int DEFAULT_TOP_COUNT = 5;
    static final double DEFAULT_MIN_RELEVANCE = 0.65;
    static final int DEFAULT_TIMEOUT_SECONDS = 5;
    static final int DEFAULT_INVOCATION_CAP = 3;
    static final String DEFAULT_ATTRIBUTION_TEMPLATE = "From \"%s\" [%s]: %s";
    static final int DEFAULT_MAX_ACCESSIBLE_CORPORA = 500;

    public KnowledgeRetrievalProperties(KnowledgeRetrievalMode mode, int topCount, double minRelevance,
                                        int timeoutSeconds, int invocationCap, String attributionTemplate,
                                        int maxAccessibleCorpora) {
        this(mode, topCount, minRelevance, timeoutSeconds, invocationCap, attributionTemplate,
                maxAccessibleCorpora, 0, 0, 0, 0, 0, "normalized-v1");
    }

    @ConstructorBinding
    public KnowledgeRetrievalProperties {
        if (mode == null) {
            mode = DEFAULT_MODE;
        }
        if (topCount <= 0) {
            topCount = DEFAULT_TOP_COUNT;
        }
        if (minRelevance != null
                && (!Double.isFinite(minRelevance) || minRelevance < 0 || minRelevance > 1)) {
            minRelevance = null;
        }
        if (denseScoreProfile != null && !denseScoreProfile.equals("legacy")
                && !denseScoreProfile.equals("normalized-v1")) {
            throw new IllegalArgumentException("Unknown dense score profile");
        }
        denseDepth = Math.min(100, denseDepth > 0 ? denseDepth : 30);
        lexicalDepth = Math.min(100, lexicalDepth > 0 ? lexicalDepth : 30);
        fusedDepth = Math.min(100, fusedDepth > 0 ? fusedDepth : 40);
        rrfConstant = rrfConstant > 0 ? rrfConstant : 60;
        embeddedScanLimit = Math.min(5000, embeddedScanLimit > 0 ? embeddedScanLimit : 1000);
        if (timeoutSeconds <= 0) {
            timeoutSeconds = DEFAULT_TIMEOUT_SECONDS;
        }
        timeoutSeconds = Math.min(timeoutSeconds, 60);
        if (invocationCap <= 0) {
            invocationCap = DEFAULT_INVOCATION_CAP;
        }
        if (attributionTemplate == null || attributionTemplate.isBlank()) {
            attributionTemplate = DEFAULT_ATTRIBUTION_TEMPLATE;
        }
        if (maxAccessibleCorpora <= 0) {
            maxAccessibleCorpora = DEFAULT_MAX_ACCESSIBLE_CORPORA;
        }
    }

    double effectiveDenseThreshold(boolean pgvector) {
        if (minRelevance == null) {
            return DEFAULT_MIN_RELEVANCE;
        }
        boolean legacy = denseScoreProfile == null || denseScoreProfile.equals("legacy");
        return legacy && pgvector && minRelevance != 0 ? (1 + minRelevance) / 2 : minRelevance;
    }

    @Override
    public Double minRelevance() {
        return minRelevance == null ? DEFAULT_MIN_RELEVANCE : minRelevance;
    }
}
