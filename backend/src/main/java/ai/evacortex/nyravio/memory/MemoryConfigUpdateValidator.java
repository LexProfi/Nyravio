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

import ai.evacortex.nyravio.admin.AdminConfigValidationRegistry;
import ai.evacortex.nyravio.admin.AdminConfigValidator;
import jakarta.annotation.PostConstruct;
import java.util.Optional;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Validates personal-memory config updates before persistence. Uses the
 * same validity rules as {@link MemoryModuleConfigResolver} via shared
 * {@link MemoryConfigRules}. Write-time strategy: reject any invalid value.
 */
@Component
public class MemoryConfigUpdateValidator implements AdminConfigValidator {

    private final AdminConfigValidationRegistry registry;

    public MemoryConfigUpdateValidator(AdminConfigValidationRegistry registry) {
        this.registry = registry;
    }

    @PostConstruct
    void register() {
        registry.register(MemoryModuleConfigResolver.ADMIN_CONFIG_KEY, this);
    }

    @Override
    public Optional<String> validate(String key, JsonNode value) {
        if (value == null || !value.isObject()) {
            return Optional.of("personal-memory config must be a JSON object");
        }

        // Boolean fields — type only (all boolean params use the same rule)
        Optional<String> err;
        err = MemoryConfigRules.checkBoolean(value, "memoryModuleEnabled");
        if (err.isPresent()) return err;
        err = MemoryConfigRules.checkBoolean(value, "autoInjectionEnabled");
        if (err.isPresent()) return err;
        err = MemoryConfigRules.checkBoolean(value, "toolExposureEnabled");
        if (err.isPresent()) return err;
        err = MemoryConfigRules.checkBoolean(value, "perConversationMemoryExtractionDefault");
        if (err.isPresent()) return err;

        // Integer fields — type + range (same ranges as resolver)
        err = MemoryConfigRules.checkInt(value, "maxFactsPerUser",
                MemoryConfigRules.MAX_FACTS_MIN, MemoryConfigRules.MAX_FACTS_MAX);
        if (err.isPresent()) return err;
        err = MemoryConfigRules.checkInt(value, "topKRetrieval",
                MemoryConfigRules.TOP_K_MIN, MemoryConfigRules.TOP_K_MAX);
        if (err.isPresent()) return err;
        err = MemoryConfigRules.checkInt(value, "syncExportThreshold",
                MemoryConfigRules.SYNC_EXPORT_MIN, MemoryConfigRules.SYNC_EXPORT_MAX);
        if (err.isPresent()) return err;

        // Double fields — type + finiteness + range
        err = MemoryConfigRules.checkDouble(value, "minRelevanceScore",
                MemoryConfigRules.MIN_RELEVANCE_MIN, MemoryConfigRules.MIN_RELEVANCE_MAX);
        if (err.isPresent()) return err;
        err = MemoryConfigRules.checkDouble(value, "fringeRelevanceMultiplier",
                MemoryConfigRules.FRINGE_MULTIPLIER_MIN, MemoryConfigRules.FRINGE_MULTIPLIER_MAX);
        if (err.isPresent()) return err;
        err = MemoryConfigRules.checkDouble(value, "dedupSimilarityThreshold",
                MemoryConfigRules.DEDUP_THRESHOLD_MIN, MemoryConfigRules.DEDUP_THRESHOLD_MAX);
        if (err.isPresent()) return err;

        // Long fields — type + minimum
        err = MemoryConfigRules.checkLong(value, "replayRetentionWindowSeconds",
                MemoryConfigRules.REPLAY_WINDOW_MIN);
        if (err.isPresent()) return err;
        err = MemoryConfigRules.checkLong(value, "tombstoneRetentionPeriodSeconds",
                MemoryConfigRules.TOMBSTONE_RETENTION_MIN);
        if (err.isPresent()) return err;
        err = MemoryConfigRules.checkLong(value, "identityValidityPeriodSeconds",
                MemoryConfigRules.IDENTITY_VALIDITY_MIN);
        if (err.isPresent()) return err;

        // String fields — type + non-blank for required, type-only for optional
        err = MemoryConfigRules.checkNonBlankString(value, "memoryToolInstruction");
        if (err.isPresent()) return err;
        err = MemoryConfigRules.checkNonBlankString(value, "userProfileOpeningLine");
        if (err.isPresent()) return err;
        err = MemoryConfigRules.checkString(value, "userProfileTrailingLine");
        if (err.isPresent()) return err;

        // Replay-protection invariant (cross-field)
        long replayWindow = longOrDefault(value, "replayRetentionWindowSeconds",
                MemoryModuleConfigResolver.DEFAULT_REPLAY_RETENTION_WINDOW_SECONDS);
        long tombstoneRetention = longOrDefault(value, "tombstoneRetentionPeriodSeconds",
                MemoryModuleConfigResolver.DEFAULT_TOMBSTONE_RETENTION_PERIOD_SECONDS);
        long identityValidity = longOrDefault(value, "identityValidityPeriodSeconds",
                MemoryModuleConfigResolver.DEFAULT_IDENTITY_VALIDITY_PERIOD_SECONDS);

        // Overflow-safe: rearranged to avoid addition overflow.
        // identityValidity - tombstoneRetention is safe because both are positive
        // longs within representable range (guaranteed by checkLong above).
        if (replayWindow >= 0 && tombstoneRetention >= 0 && identityValidity >= 0
                && identityValidity - tombstoneRetention > replayWindow) {
            return Optional.of(
                    "Replay-protection invariant violated: replayRetentionWindowSeconds ("
                    + replayWindow + ") + tombstoneRetentionPeriodSeconds ("
                    + tombstoneRetention + ") must be >= identityValidityPeriodSeconds ("
                    + identityValidity + ")");
        }

        return Optional.empty();
    }

    private static long longOrDefault(JsonNode node, String field, long defaultValue) {
        JsonNode child = node.get(field);
        if (child == null || !child.isIntegralNumber()) {
            return defaultValue;
        }
        return child.longValue();
    }
}
