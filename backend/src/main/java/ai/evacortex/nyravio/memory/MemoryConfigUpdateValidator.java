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
 * Validates personal-memory config updates before persistence. Rejects
 * configurations that would violate safety invariants:
 * <ul>
 *   <li>Safety-critical boolean fields with wrong types</li>
 *   <li>Negative numeric bounds</li>
 *   <li>Replay-protection invariant: replayWindow + tombstoneRetention &ge; identityValidity</li>
 * </ul>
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

        // Boolean fields must be boolean or absent (write-time strictness)
        Optional<String> boolError = checkBooleanField(value, "memoryModuleEnabled");
        if (boolError.isPresent()) return boolError;
        boolError = checkBooleanField(value, "autoInjectionEnabled");
        if (boolError.isPresent()) return boolError;
        boolError = checkBooleanField(value, "toolExposureEnabled");
        if (boolError.isPresent()) return boolError;
        boolError = checkBooleanField(value, "perConversationMemoryExtractionDefault");
        if (boolError.isPresent()) return boolError;

        // Integer fields must be integral or absent
        Optional<String> intError = checkIntField(value, "maxFactsPerUser");
        if (intError.isPresent()) return intError;
        intError = checkIntField(value, "topKRetrieval");
        if (intError.isPresent()) return intError;

        // Range checks per spec §5
        Optional<String> rangeError = checkIntRange(value, "maxFactsPerUser", 1, 10000);
        if (rangeError.isPresent()) return rangeError;
        rangeError = checkIntRange(value, "topKRetrieval", 1, 100);
        if (rangeError.isPresent()) return rangeError;
        rangeError = checkDoubleRange(value, "minRelevanceScore", 0.0, 1.0);
        if (rangeError.isPresent()) return rangeError;
        rangeError = checkDoubleRange(value, "fringeRelevanceMultiplier", 1.0, 5.0);
        if (rangeError.isPresent()) return rangeError;
        rangeError = checkDoubleRange(value, "dedupSimilarityThreshold", 0.5, 1.0);
        if (rangeError.isPresent()) return rangeError;
        rangeError = checkIntRange(value, "syncExportThreshold", 1, 10000);
        if (rangeError.isPresent()) return rangeError;

        // Replay-protection invariant
        long replayWindow = longOrDefault(value, "replayRetentionWindowSeconds",
                MemoryModuleConfigResolver.DEFAULT_REPLAY_RETENTION_WINDOW_SECONDS);
        long tombstoneRetention = longOrDefault(value, "tombstoneRetentionPeriodSeconds",
                MemoryModuleConfigResolver.DEFAULT_TOMBSTONE_RETENTION_PERIOD_SECONDS);
        long identityValidity = longOrDefault(value, "identityValidityPeriodSeconds",
                MemoryModuleConfigResolver.DEFAULT_IDENTITY_VALIDITY_PERIOD_SECONDS);

        if (replayWindow >= 0 && tombstoneRetention >= 0 && identityValidity >= 0
                && replayWindow + tombstoneRetention < identityValidity) {
            return Optional.of(
                    "Replay-protection invariant violated: replayRetentionWindowSeconds ("
                    + replayWindow + ") + tombstoneRetentionPeriodSeconds ("
                    + tombstoneRetention + ") must be >= identityValidityPeriodSeconds ("
                    + identityValidity + ")");
        }

        return Optional.empty();
    }

    private static Optional<String> checkBooleanField(JsonNode node, String field) {
        JsonNode child = node.get(field);
        if (child != null && !child.isBoolean()) {
            return Optional.of("Field '" + field + "' must be a boolean, got: "
                    + child.getNodeType());
        }
        return Optional.empty();
    }

    private static Optional<String> checkIntField(JsonNode node, String field) {
        JsonNode child = node.get(field);
        if (child != null && !child.isIntegralNumber()) {
            return Optional.of("Field '" + field + "' must be an integer, got: "
                    + child.getNodeType());
        }
        if (child != null && child.isIntegralNumber() && child.longValue() < 0) {
            return Optional.of("Field '" + field + "' must not be negative");
        }
        return Optional.empty();
    }

    private static Optional<String> checkIntRange(JsonNode node, String field,
                                                    int min, int max) {
        JsonNode child = node.get(field);
        if (child != null && child.isIntegralNumber()) {
            long val = child.longValue();
            if (val < min || val > max) {
                return Optional.of("Field '" + field + "' must be between "
                        + min + " and " + max + ", got: " + val);
            }
        }
        return Optional.empty();
    }

    private static Optional<String> checkDoubleRange(JsonNode node, String field,
                                                      double min, double max) {
        JsonNode child = node.get(field);
        if (child != null && child.isNumber()) {
            double val = child.doubleValue();
            if (!Double.isFinite(val) || val < min || val > max) {
                return Optional.of("Field '" + field + "' must be between "
                        + min + " and " + max + ", got: " + val);
            }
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
