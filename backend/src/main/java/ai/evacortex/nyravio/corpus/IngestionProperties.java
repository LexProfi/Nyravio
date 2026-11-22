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

@ConfigurationProperties(prefix = "nyravio.ingestion")
public record IngestionProperties(
        long tickIntervalMs,
        long extractInitialDelayMs,
        long bridgeInitialDelayMs,
        long ingestInitialDelayMs,
        int batchSize,
        int stuckJobTimeoutMinutes,
        int stuckJobMaxResets,
        int maxRetries,
        int maxErrorMessageLength,
        int chunkSize,
        int chunkOverlap,
        String chunkingStrategy,
        int extractorTimeoutSeconds,
        String extractorProfile,
        boolean ocrEnabled,
        int maxDocumentProcessingTimeMinutes
) {

    static final long DEFAULT_TICK_INTERVAL_MS = 5_000L;
    static final long DEFAULT_EXTRACT_INITIAL_DELAY_MS = 10_000L;
    static final long DEFAULT_BRIDGE_INITIAL_DELAY_MS = 12_000L;
    static final long DEFAULT_INGEST_INITIAL_DELAY_MS = 15_000L;
    static final int DEFAULT_BATCH_SIZE = 10;
    static final int DEFAULT_STUCK_JOB_TIMEOUT_MINUTES = 30;
    static final int DEFAULT_STUCK_JOB_MAX_RESETS = 3;
    static final int DEFAULT_MAX_RETRIES = 3;
    static final int DEFAULT_MAX_ERROR_MESSAGE_LENGTH = 2000;
    static final int DEFAULT_CHUNK_SIZE = 1500;
    static final int DEFAULT_CHUNK_OVERLAP = 200;
    static final String DEFAULT_CHUNKING_STRATEGY = "sentences";
    static final int DEFAULT_EXTRACTOR_TIMEOUT_SECONDS = 60;
    static final String DEFAULT_EXTRACTOR_PROFILE = "auto";
    static final int DEFAULT_MAX_DOCUMENT_PROCESSING_TIME_MINUTES = 10;

    public IngestionProperties {
        if (tickIntervalMs <= 0) {
            tickIntervalMs = DEFAULT_TICK_INTERVAL_MS;
        }
        if (extractInitialDelayMs <= 0) {
            extractInitialDelayMs = DEFAULT_EXTRACT_INITIAL_DELAY_MS;
        }
        if (bridgeInitialDelayMs <= 0) {
            bridgeInitialDelayMs = DEFAULT_BRIDGE_INITIAL_DELAY_MS;
        }
        if (ingestInitialDelayMs <= 0) {
            ingestInitialDelayMs = DEFAULT_INGEST_INITIAL_DELAY_MS;
        }
        if (batchSize <= 0) {
            batchSize = DEFAULT_BATCH_SIZE;
        }
        if (stuckJobTimeoutMinutes <= 0) {
            stuckJobTimeoutMinutes = DEFAULT_STUCK_JOB_TIMEOUT_MINUTES;
        }
        if (stuckJobMaxResets <= 0) {
            stuckJobMaxResets = DEFAULT_STUCK_JOB_MAX_RESETS;
        }
        if (maxRetries <= 0) {
            maxRetries = DEFAULT_MAX_RETRIES;
        }
        if (maxErrorMessageLength <= 0) {
            maxErrorMessageLength = DEFAULT_MAX_ERROR_MESSAGE_LENGTH;
        }
        if (chunkSize <= 0) {
            chunkSize = DEFAULT_CHUNK_SIZE;
        }
        if (chunkOverlap < 0) {
            chunkOverlap = DEFAULT_CHUNK_OVERLAP;
        }
        if (chunkingStrategy == null || chunkingStrategy.isBlank()) {
            chunkingStrategy = DEFAULT_CHUNKING_STRATEGY;
        }
        if (extractorTimeoutSeconds <= 0) {
            extractorTimeoutSeconds = DEFAULT_EXTRACTOR_TIMEOUT_SECONDS;
        }
        if (extractorProfile == null || extractorProfile.isBlank()) {
            extractorProfile = DEFAULT_EXTRACTOR_PROFILE;
        }
        if (chunkOverlap >= chunkSize) {
            throw new IllegalArgumentException(
                    "nyravio.ingestion.chunk-overlap (" + chunkOverlap
                            + ") must be less than chunk-size (" + chunkSize + ")");
        }
        // ocrEnabled: boolean, no validation needed (false is valid default)
        if (maxDocumentProcessingTimeMinutes <= 0) {
            maxDocumentProcessingTimeMinutes = DEFAULT_MAX_DOCUMENT_PROCESSING_TIME_MINUTES;
        }
    }

    ChunkingStrategy resolveDefaultStrategy() {
        return ChunkingConfigResolver.parseStrategy(chunkingStrategy);
    }
}
