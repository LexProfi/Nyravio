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

import ai.evacortex.nyravio.admin.AdminConfigEntry;
import ai.evacortex.nyravio.admin.AdminConfigRepository;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Resolves chunking configuration for a given tenant.
 *
 * <p>Per-tenant overrides are stored under the {@code ingestion.chunking}
 * admin config key as a JSON object:
 * <pre>
 * {
 *   "strategy": "sentences",
 *   "chunkSize": 1500,
 *   "chunkOverlap": 200
 * }
 * </pre>
 *
 * <p>If no per-tenant override exists, falls back to the system-wide
 * defaults from {@link IngestionProperties}.
 */
@Component
class ChunkingConfigResolver {

    private static final Logger log = LoggerFactory.getLogger(ChunkingConfigResolver.class);

    static final String CONFIG_KEY = "ingestion.chunking";

    private final AdminConfigRepository adminConfigRepository;
    private final ObjectMapper objectMapper;
    private final IngestionProperties defaults;

    ChunkingConfigResolver(AdminConfigRepository adminConfigRepository,
                           ObjectMapper objectMapper,
                           IngestionProperties defaults) {
        this.adminConfigRepository = adminConfigRepository;
        this.objectMapper = objectMapper;
        this.defaults = defaults;
    }

    /**
     * Resolves the effective chunking configuration for the given tenant.
     */
    ResolvedChunkingConfig resolve(String tenantId) {
        Optional<AdminConfigEntry> entry = adminConfigRepository
                .findByTenantIdAndConfigKey(tenantId, CONFIG_KEY);

        if (entry.isEmpty()) {
            return fromDefaults();
        }

        try {
            JsonNode node = objectMapper.readTree(entry.get().getConfigValue());
            return fromJson(node);
        } catch (Exception e) {
            log.warn("Failed to parse chunking config for tenant {}, using defaults: {}",
                    tenantId, e.getMessage());
            return fromDefaults();
        }
    }

    private ResolvedChunkingConfig fromDefaults() {
        return new ResolvedChunkingConfig(
                defaults.resolveDefaultStrategy(),
                defaults.chunkSize(),
                defaults.chunkOverlap());
    }

    private ResolvedChunkingConfig fromJson(JsonNode node) {
        ChunkingStrategy strategy = defaults.resolveDefaultStrategy();
        int chunkSize = defaults.chunkSize();
        int chunkOverlap = defaults.chunkOverlap();

        if (node.has("strategy") && node.get("strategy").isString()) {
            strategy = parseStrategy(node.get("strategy").asString());
        }
        if (node.has("chunkSize") && node.get("chunkSize").isNumber()) {
            int val = node.get("chunkSize").intValue();
            if (val > 0) {
                chunkSize = val;
            }
        }
        if (node.has("chunkOverlap") && node.get("chunkOverlap").isNumber()) {
            int val = node.get("chunkOverlap").intValue();
            if (val >= 0) {
                chunkOverlap = val;
            }
        }
        if (chunkOverlap >= chunkSize) {
            log.warn("chunkOverlap ({}) >= chunkSize ({}), clamping to {}", chunkOverlap,
                    chunkSize, chunkSize - 1);
            chunkOverlap = chunkSize - 1;
        }
        return new ResolvedChunkingConfig(strategy, chunkSize, chunkOverlap);
    }

    static ChunkingStrategy parseStrategy(String value) {
        if (value == null || value.isBlank()) {
            return ChunkingStrategy.SENTENCES;
        }
        String normalized = value.strip().toUpperCase(Locale.ROOT)
                .replace('-', '_').replace(' ', '_');
        try {
            return ChunkingStrategy.valueOf(normalized);
        } catch (IllegalArgumentException e) {
            return ChunkingStrategy.SENTENCES;
        }
    }

    static Chunker chunkerFor(ChunkingStrategy strategy) {
        return switch (strategy) {
            case SENTENCES -> SentenceChunker.INSTANCE;
            case PARAGRAPHS -> ParagraphChunker.INSTANCE;
            case FIXED_WINDOW -> FixedWindowChunker.INSTANCE;
        };
    }

    record ResolvedChunkingConfig(
            ChunkingStrategy strategy,
            int chunkSize,
            int chunkOverlap
    ) {}
}
