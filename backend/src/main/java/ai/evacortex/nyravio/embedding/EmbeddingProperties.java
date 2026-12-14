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
package ai.evacortex.nyravio.embedding;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * Configuration properties for the embedding adapter.
 *
 * <p>Controls the vector dimensions, model identifier, timeouts and
 * batch sizes for embedding API calls. All values have sensible defaults
 * aligned with OpenAI's text-embedding-3-small model.
 */
@ConfigurationProperties(prefix = "nyravio.embedding")
public record EmbeddingProperties(
        int dimensions,
        String model,
        int timeoutSeconds,
        int maxRetries,
        int batchSize,
        int cacheTtlSeconds,
        String spaceRevision
) {

    static final int DEFAULT_DIMENSIONS = 1536;
    static final String DEFAULT_MODEL = "text-embedding-3-small";
    static final int DEFAULT_TIMEOUT_SECONDS = 60;
    static final int DEFAULT_MAX_RETRIES = 2;
    static final int DEFAULT_BATCH_SIZE = 100;
    static final int DEFAULT_CACHE_TTL_SECONDS = 300;

    public EmbeddingProperties(int dimensions, String model, int timeoutSeconds, int maxRetries,
                               int batchSize, int cacheTtlSeconds) {
        this(dimensions, model, timeoutSeconds, maxRetries, batchSize, cacheTtlSeconds, null);
    }

    @ConstructorBinding
    public EmbeddingProperties {
        if (dimensions <= 0) {
            dimensions = DEFAULT_DIMENSIONS;
        }
        if (model == null || model.isBlank()) {
            model = DEFAULT_MODEL;
        }
        if (timeoutSeconds <= 0) {
            timeoutSeconds = DEFAULT_TIMEOUT_SECONDS;
        }
        if (maxRetries < 0) {
            maxRetries = DEFAULT_MAX_RETRIES;
        }
        maxRetries = Math.min(maxRetries, 8);
        if (batchSize <= 0) {
            batchSize = DEFAULT_BATCH_SIZE;
        }
        if (cacheTtlSeconds <= 0) {
            cacheTtlSeconds = DEFAULT_CACHE_TTL_SECONDS;
        }
    }
}
