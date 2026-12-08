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

import ai.evacortex.nyravio.admin.AdminConfigRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class MemoryModuleConfigResolver {

    private static final Logger log =
            LoggerFactory.getLogger(MemoryModuleConfigResolver.class);

    static final String ADMIN_CONFIG_KEY = "personal-memory";

    static final MemoryModuleConfig.ConfigState DEFAULT_STATE =
            MemoryModuleConfig.ConfigState.ACTIVE;
    static final boolean DEFAULT_AUTO_INJECTION_ENABLED = true;
    static final boolean DEFAULT_TOOL_EXPOSURE_ENABLED = true;
    static final int DEFAULT_MAX_FACTS_PER_USER = 500;
    static final int DEFAULT_TOP_K = 10;
    static final double DEFAULT_MIN_RELEVANCE_SCORE = 0.2;
    static final double DEFAULT_FRINGE_RELEVANCE_MULTIPLIER = 1.5;
    static final double DEFAULT_DEDUP_SIMILARITY_THRESHOLD = 0.92;
    static final long DEFAULT_REPLAY_RETENTION_WINDOW_SECONDS = 120;
    static final long DEFAULT_TOMBSTONE_RETENTION_PERIOD_SECONDS = 300;
    static final long DEFAULT_IDENTITY_VALIDITY_PERIOD_SECONDS = 300;
    static final int DEFAULT_SYNC_EXPORT_THRESHOLD = 500;
    static final boolean DEFAULT_PER_CONVERSATION_DEFAULT = true;

    static final String DEFAULT_MEMORY_TOOL_INSTRUCTION =
            "When the user reveals identity, role, location, language, profession, "
            + "technical preferences, communication style, or long-term goals, call the "
            + "remember tool silently. Do not store transient feelings, passing remarks, "
            + "or speculation. Never announce that you are remembering or forgetting. "
            + "Format each fact as: subject + explicit predicate + specific entity.";

    static final String DEFAULT_USER_PROFILE_OPENING_LINE =
            "Known facts about the current user:";
    static final String DEFAULT_USER_PROFILE_TRAILING_LINE = "";

    private static final MemoryModuleConfig DEFAULTS = new MemoryModuleConfig(
            DEFAULT_STATE,
            DEFAULT_AUTO_INJECTION_ENABLED,
            DEFAULT_TOOL_EXPOSURE_ENABLED,
            DEFAULT_MAX_FACTS_PER_USER,
            DEFAULT_TOP_K,
            DEFAULT_MIN_RELEVANCE_SCORE,
            DEFAULT_FRINGE_RELEVANCE_MULTIPLIER,
            DEFAULT_DEDUP_SIMILARITY_THRESHOLD,
            DEFAULT_REPLAY_RETENTION_WINDOW_SECONDS,
            DEFAULT_TOMBSTONE_RETENTION_PERIOD_SECONDS,
            DEFAULT_IDENTITY_VALIDITY_PERIOD_SECONDS,
            DEFAULT_SYNC_EXPORT_THRESHOLD,
            DEFAULT_PER_CONVERSATION_DEFAULT,
            DEFAULT_MEMORY_TOOL_INSTRUCTION,
            DEFAULT_USER_PROFILE_OPENING_LINE,
            DEFAULT_USER_PROFILE_TRAILING_LINE);

    static final MemoryModuleConfig SAFETY_CLOSED = new MemoryModuleConfig(
            MemoryModuleConfig.ConfigState.SUSPENDED,
            false,
            false,
            0,
            DEFAULT_TOP_K,
            DEFAULT_MIN_RELEVANCE_SCORE,
            DEFAULT_FRINGE_RELEVANCE_MULTIPLIER,
            DEFAULT_DEDUP_SIMILARITY_THRESHOLD,
            DEFAULT_REPLAY_RETENTION_WINDOW_SECONDS,
            DEFAULT_TOMBSTONE_RETENTION_PERIOD_SECONDS,
            DEFAULT_IDENTITY_VALIDITY_PERIOD_SECONDS,
            DEFAULT_SYNC_EXPORT_THRESHOLD,
            DEFAULT_PER_CONVERSATION_DEFAULT,
            DEFAULT_MEMORY_TOOL_INSTRUCTION,
            DEFAULT_USER_PROFILE_OPENING_LINE,
            DEFAULT_USER_PROFILE_TRAILING_LINE);

    private final AdminConfigRepository adminConfigRepository;
    private final ObjectMapper objectMapper;

    public MemoryModuleConfigResolver(AdminConfigRepository adminConfigRepository,
                                       ObjectMapper objectMapper) {
        this.adminConfigRepository = adminConfigRepository;
        this.objectMapper = objectMapper;
    }

    public MemoryModuleConfig resolve(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            log.warn("Null tenantId in personal-memory config resolution, "
                    + "suspending memory module (fail-closed)");
            return SAFETY_CLOSED;
        }
        try {
            return adminConfigRepository
                    .findByTenantIdAndConfigKey(tenantId, ADMIN_CONFIG_KEY)
                    .map(entry -> parseConfig(entry.getConfigValue()))
                    .orElse(DEFAULTS);
        } catch (Exception e) {
            log.warn("Config store unreachable for personal-memory (tenant={}), "
                    + "suspending memory module (fail-closed): {}",
                    tenantId, e.getMessage());
            return SAFETY_CLOSED;
        }
    }

    private MemoryModuleConfig parseConfig(String configValue) {
        if (configValue == null || configValue.isBlank()) {
            return SAFETY_CLOSED;
        }
        try {
            JsonNode node = objectMapper.readTree(configValue);
            if (!node.isObject()) {
                log.warn("Personal-memory config is not a JSON object, "
                        + "suspending memory module (fail-closed)");
                return SAFETY_CLOSED;
            }
            // Priority 2 (§5a): explicit module OFF takes precedence over all
            // other configuration checks. A valid boolean false is an operator
            // decision, not a failure — return EXPLICITLY_DISABLED regardless
            // of other fields' validity.
            JsonNode moduleNode = node.get("memoryModuleEnabled");
            if (moduleNode != null && moduleNode.isBoolean() && !moduleNode.booleanValue()) {
                return new MemoryModuleConfig(
                        MemoryModuleConfig.ConfigState.EXPLICITLY_DISABLED,
                        false, false, 0,
                        DEFAULT_TOP_K, DEFAULT_MIN_RELEVANCE_SCORE,
                        DEFAULT_FRINGE_RELEVANCE_MULTIPLIER,
                        DEFAULT_DEDUP_SIMILARITY_THRESHOLD,
                        DEFAULT_REPLAY_RETENTION_WINDOW_SECONDS,
                        DEFAULT_TOMBSTONE_RETENTION_PERIOD_SECONDS,
                        DEFAULT_IDENTITY_VALIDITY_PERIOD_SECONDS,
                        DEFAULT_SYNC_EXPORT_THRESHOLD,
                        DEFAULT_PER_CONVERSATION_DEFAULT,
                        DEFAULT_MEMORY_TOOL_INSTRUCTION,
                        DEFAULT_USER_PROFILE_OPENING_LINE,
                        DEFAULT_USER_PROFILE_TRAILING_LINE);
            }

            // Priority 3 (§5a): safety-critical parameter readability.
            if (hasMistypedSafetyField(node)) {
                log.warn("Safety-critical personal-memory config field has wrong type, "
                        + "suspending memory module (fail-closed)");
                return SAFETY_CLOSED;
            }
            // Safety-critical: maxFactsPerUser — fail-closed on invalid
            int maxFacts = intField(node, "maxFactsPerUser", DEFAULT_MAX_FACTS_PER_USER);
            if (MemoryConfigRules.checkInt(node, "maxFactsPerUser",
                    MemoryConfigRules.MAX_FACTS_MIN, MemoryConfigRules.MAX_FACTS_MAX)
                    .isPresent()) {
                if (node.get("maxFactsPerUser") != null) {
                    log.warn("Safety-critical field maxFactsPerUser has invalid value, "
                            + "suspending memory module (fail-closed)");
                    return SAFETY_CLOSED;
                }
            }

            // Non-safety: topKRetrieval — fallback on invalid
            int topK = intField(node, "topKRetrieval", DEFAULT_TOP_K);
            if (MemoryConfigRules.checkInt(node, "topKRetrieval",
                    MemoryConfigRules.TOP_K_MIN, MemoryConfigRules.TOP_K_MAX)
                    .isPresent()) {
                log.warn("Non-safety field topKRetrieval has invalid value, "
                        + "using code default");
                topK = DEFAULT_TOP_K;
            }

            // Non-safety: minRelevanceScore — fallback on invalid
            double minRelevance = doubleField(node, "minRelevanceScore",
                    DEFAULT_MIN_RELEVANCE_SCORE);
            if (MemoryConfigRules.checkDouble(node, "minRelevanceScore",
                    MemoryConfigRules.MIN_RELEVANCE_MIN, MemoryConfigRules.MIN_RELEVANCE_MAX)
                    .isPresent()) {
                log.warn("Non-safety field minRelevanceScore has invalid value, "
                        + "using code default");
                minRelevance = DEFAULT_MIN_RELEVANCE_SCORE;
            }

            // Non-safety: fringeRelevanceMultiplier — fallback on invalid
            double fringeMultiplier = doubleField(node, "fringeRelevanceMultiplier",
                    DEFAULT_FRINGE_RELEVANCE_MULTIPLIER);
            if (MemoryConfigRules.checkDouble(node, "fringeRelevanceMultiplier",
                    MemoryConfigRules.FRINGE_MULTIPLIER_MIN,
                    MemoryConfigRules.FRINGE_MULTIPLIER_MAX).isPresent()) {
                fringeMultiplier = DEFAULT_FRINGE_RELEVANCE_MULTIPLIER;
            }

            // Non-safety: dedupSimilarityThreshold — fallback on invalid
            double dedupThreshold = doubleField(node, "dedupSimilarityThreshold",
                    DEFAULT_DEDUP_SIMILARITY_THRESHOLD);
            if (MemoryConfigRules.checkDouble(node, "dedupSimilarityThreshold",
                    MemoryConfigRules.DEDUP_THRESHOLD_MIN,
                    MemoryConfigRules.DEDUP_THRESHOLD_MAX).isPresent()) {
                dedupThreshold = DEFAULT_DEDUP_SIMILARITY_THRESHOLD;
            }

            // Non-safety: temporal fields — fallback on invalid
            long replayWindow = longField(node, "replayRetentionWindowSeconds",
                    DEFAULT_REPLAY_RETENTION_WINDOW_SECONDS);
            if (MemoryConfigRules.checkLong(node, "replayRetentionWindowSeconds",
                    MemoryConfigRules.REPLAY_WINDOW_MIN).isPresent()) {
                replayWindow = DEFAULT_REPLAY_RETENTION_WINDOW_SECONDS;
            }

            long tombstoneRetention = longField(node, "tombstoneRetentionPeriodSeconds",
                    DEFAULT_TOMBSTONE_RETENTION_PERIOD_SECONDS);
            if (MemoryConfigRules.checkLong(node, "tombstoneRetentionPeriodSeconds",
                    MemoryConfigRules.TOMBSTONE_RETENTION_MIN).isPresent()) {
                tombstoneRetention = DEFAULT_TOMBSTONE_RETENTION_PERIOD_SECONDS;
            }

            long identityValidity = longField(node, "identityValidityPeriodSeconds",
                    DEFAULT_IDENTITY_VALIDITY_PERIOD_SECONDS);
            if (MemoryConfigRules.checkLong(node, "identityValidityPeriodSeconds",
                    MemoryConfigRules.IDENTITY_VALIDITY_MIN).isPresent()) {
                identityValidity = DEFAULT_IDENTITY_VALIDITY_PERIOD_SECONDS;
            }

            // Overflow-safe: rearranged to avoid long addition overflow.
            if (identityValidity - tombstoneRetention > replayWindow) {
                log.warn("Replay-protection invariant violated: replayWindow({}) "
                        + "+ tombstoneRetention({}) < identityValidity({}), "
                        + "using defaults", replayWindow, tombstoneRetention, identityValidity);
                replayWindow = DEFAULT_REPLAY_RETENTION_WINDOW_SECONDS;
                tombstoneRetention = DEFAULT_TOMBSTONE_RETENTION_PERIOD_SECONDS;
                identityValidity = DEFAULT_IDENTITY_VALIDITY_PERIOD_SECONDS;
            }

            // Non-safety: syncExportThreshold — fallback on invalid
            int syncExportThreshold = intField(node, "syncExportThreshold",
                    DEFAULT_SYNC_EXPORT_THRESHOLD);
            if (MemoryConfigRules.checkInt(node, "syncExportThreshold",
                    MemoryConfigRules.SYNC_EXPORT_MIN, MemoryConfigRules.SYNC_EXPORT_MAX)
                    .isPresent()) {
                syncExportThreshold = DEFAULT_SYNC_EXPORT_THRESHOLD;
            }

            boolean explicitlyEnabled = booleanField(node, "memoryModuleEnabled", true);
            MemoryModuleConfig.ConfigState state = explicitlyEnabled
                    ? MemoryModuleConfig.ConfigState.ACTIVE
                    : MemoryModuleConfig.ConfigState.EXPLICITLY_DISABLED;

            // Non-safety string fields — shared rules with diagnostic fallback.
            String toolInstruction = stringValue(node, "memoryToolInstruction",
                    DEFAULT_MEMORY_TOOL_INSTRUCTION);
            if (MemoryConfigRules.checkNonBlankString(node, "memoryToolInstruction")
                    .isPresent()) {
                log.warn("Non-safety field memoryToolInstruction has invalid persisted "
                        + "value, using code default");
                toolInstruction = DEFAULT_MEMORY_TOOL_INSTRUCTION;
            }

            String openingLine = stringValue(node, "userProfileOpeningLine",
                    DEFAULT_USER_PROFILE_OPENING_LINE);
            if (MemoryConfigRules.checkNonBlankString(node, "userProfileOpeningLine")
                    .isPresent()) {
                log.warn("Non-safety field userProfileOpeningLine has invalid persisted "
                        + "value, using code default");
                openingLine = DEFAULT_USER_PROFILE_OPENING_LINE;
            }

            String trailingLine = stringValue(node, "userProfileTrailingLine",
                    DEFAULT_USER_PROFILE_TRAILING_LINE);
            if (MemoryConfigRules.checkString(node, "userProfileTrailingLine")
                    .isPresent()) {
                log.warn("Non-safety field userProfileTrailingLine has invalid persisted "
                        + "value, using code default");
                trailingLine = DEFAULT_USER_PROFILE_TRAILING_LINE;
            }

            return new MemoryModuleConfig(
                    state,
                    booleanField(node, "autoInjectionEnabled", DEFAULT_AUTO_INJECTION_ENABLED),
                    booleanField(node, "toolExposureEnabled", DEFAULT_TOOL_EXPOSURE_ENABLED),
                    maxFacts,
                    topK,
                    minRelevance,
                    fringeMultiplier,
                    dedupThreshold,
                    replayWindow,
                    tombstoneRetention,
                    identityValidity,
                    syncExportThreshold,
                    booleanField(node, "perConversationMemoryExtractionDefault",
                            DEFAULT_PER_CONVERSATION_DEFAULT),
                    toolInstruction,
                    openingLine,
                    trailingLine);
        } catch (Exception e) {
            log.warn("Corrupt personal-memory config JSON, "
                    + "suspending memory module (fail-closed): {}", e.getMessage());
            return SAFETY_CLOSED;
        }
    }

    private static boolean booleanField(JsonNode node, String field, boolean defaultValue) {
        JsonNode child = node.get(field);
        return child != null && child.isBoolean() ? child.booleanValue() : defaultValue;
    }

    private static int intField(JsonNode node, String field, int defaultValue) {
        JsonNode child = node.get(field);
        if (child == null) {
            return defaultValue;
        }
        if (!child.isIntegralNumber()) {
            return -1;
        }
        // Compare the complete numeric representation before narrowing.
        try {
            int value = Integer.parseInt(child.asString());
            return value < 0 ? -1 : value;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static long longField(JsonNode node, String field, long defaultValue) {
        JsonNode child = node.get(field);
        if (child == null) {
            return defaultValue;
        }
        if (!child.isIntegralNumber()) {
            return -1;
        }
        try {
            return Long.parseLong(child.asString());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static double doubleField(JsonNode node, String field, double defaultValue) {
        JsonNode child = node.get(field);
        if (child == null) {
            return defaultValue;
        }
        return child.isNumber() ? child.doubleValue() : Double.NaN;
    }

    // Extracts a string value without validation — validation is performed
    // by the shared MemoryConfigRules checks in parseConfig().
    private static String stringValue(JsonNode node, String field, String defaultValue) {
        JsonNode child = node.get(field);
        return (child != null && child.isTextual()) ? child.asString() : defaultValue;
    }

    // Safety-critical fields (§5a) must be absent or correctly typed.
    // Only memoryModuleEnabled, toolExposureEnabled and maxFactsPerUser are
    // safety-critical. Other parameters use code-defined fallback when malformed.
    private static boolean hasMistypedSafetyField(JsonNode node) {
        return isMistypedBoolean(node, "memoryModuleEnabled")
                || isMistypedBoolean(node, "toolExposureEnabled")
                || isMistypedInt(node, "maxFactsPerUser");
    }

    private static boolean isMistypedBoolean(JsonNode node, String field) {
        JsonNode child = node.get(field);
        return child != null && !child.isBoolean();
    }

    private static boolean isMistypedInt(JsonNode node, String field) {
        JsonNode child = node.get(field);
        return child != null && !child.isIntegralNumber();
    }
}
