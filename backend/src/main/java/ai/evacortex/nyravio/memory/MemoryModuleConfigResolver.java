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

import ai.evacortex.nyravio.admin.AdminConfigService;
import ai.evacortex.nyravio.admin.ConfigResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * Resolves personal-memory module configuration from the admin config
 * store via the common tri-state read mechanism.
 *
 * <p>Distinguishes three configuration states:
 * <ul>
 *   <li>{@code ACTIVE} — module on, all operations follow per-field flags</li>
 *   <li>{@code EXPLICITLY_DISABLED} — operator set memoryModuleEnabled=false</li>
 *   <li>{@code SUSPENDED} — config store unreachable, JSON malformed, or
 *       safety-critical field has wrong type</li>
 * </ul>
 *
 * <p>Safety-critical fields ({@code memoryModuleEnabled}, {@code autoInjectionEnabled},
 * {@code toolExposureEnabled}, {@code maxFactsPerUser}) use fail-closed
 * extraction: a present but mistyped value yields SUSPENDED.
 * Non-safety fields fall back to code defaults on invalid values.
 */
@Service
public class MemoryModuleConfigResolver {

    private static final Logger log =
            LoggerFactory.getLogger(MemoryModuleConfigResolver.class);

    static final String ADMIN_CONFIG_KEY = "personal-memory";

    static final boolean DEFAULT_AUTO_INJECTION_ENABLED = true;
    static final boolean DEFAULT_TOOL_EXPOSURE_ENABLED = true;
    static final int DEFAULT_MAX_FACTS_PER_USER = 500;
    static final int DEFAULT_TOP_K = 10;
    static final double DEFAULT_MIN_RELEVANCE_SCORE = 0.0;
    static final boolean DEFAULT_PER_CONVERSATION_DEFAULT = true;

    static final String DEFAULT_MEMORY_TOOL_INSTRUCTION =
            "Respect consent, sensitive-data restrictions and requests not to store information."
            + " Save only stable or explicitly requested facts in complete sentences linking the user to the value."
            + " Categorize the relationship, not just the topic. Keep project facts local."
            + " Never infer personal facts from plans, hypotheticals, quotes, documents or other people."
            + " Skip temporary details and guesses. Correct clear conflicts. Keep routine updates silent."
            + " Confirm requested changes only after the tool reports success.";

    static final String DEFAULT_USER_PROFILE_OPENING_LINE =
            "Known facts about the current user:";
    static final String DEFAULT_USER_PROFILE_TRAILING_LINE = "";

    private static final MemoryModuleConfig DEFAULTS = new MemoryModuleConfig(
            MemoryModuleConfig.ConfigState.ACTIVE,
            DEFAULT_AUTO_INJECTION_ENABLED,
            DEFAULT_TOOL_EXPOSURE_ENABLED,
            DEFAULT_MAX_FACTS_PER_USER,
            DEFAULT_TOP_K,
            DEFAULT_MIN_RELEVANCE_SCORE,
            DEFAULT_PER_CONVERSATION_DEFAULT,
            DEFAULT_MEMORY_TOOL_INSTRUCTION,
            DEFAULT_USER_PROFILE_OPENING_LINE,
            DEFAULT_USER_PROFILE_TRAILING_LINE);

    /**
     * Restrictive config returned when the config store is unreachable,
     * stored JSON is unparseable, or safety-critical fields are mistyped.
     * State is SUSPENDED — not EXPLICITLY_DISABLED — so users can still
     * manage existing data (edit, forget, list, view, export).
     */
    static final MemoryModuleConfig SUSPENDED = new MemoryModuleConfig(
            MemoryModuleConfig.ConfigState.SUSPENDED,
            false,
            false,
            0,
            DEFAULT_TOP_K,
            DEFAULT_MIN_RELEVANCE_SCORE,
            false,
            DEFAULT_MEMORY_TOOL_INSTRUCTION,
            DEFAULT_USER_PROFILE_OPENING_LINE,
            DEFAULT_USER_PROFILE_TRAILING_LINE);

    private final AdminConfigService adminConfigService;

    public MemoryModuleConfigResolver(AdminConfigService adminConfigService) {
        this.adminConfigService = adminConfigService;
    }

    public MemoryModuleConfig resolve() {
        ConfigResult<JsonNode> result;
        try {
            result = adminConfigService.readSafe(ADMIN_CONFIG_KEY);
        } catch (Exception e) {
            log.warn("Config read failed for personal-memory: [{}]",
                    e.getClass().getSimpleName());
            return SUSPENDED;
        }
        return switch (result) {
            case ConfigResult.Loaded<JsonNode> loaded ->
                    parseConfig(loaded.value());
            case ConfigResult.Absent<JsonNode> a -> DEFAULTS;
            case ConfigResult.Unavailable<JsonNode> u -> {
                log.warn("Personal memory config unavailable — "
                        + "suspending memory module (fail-closed)");
                yield SUSPENDED;
            }
        };
    }

    private static boolean extractionDefault(JsonNode node) {
        return safeBooleanField(node, "perConversationMemoryExtractionDefault", DEFAULT_PER_CONVERSATION_DEFAULT);
    }

    public static java.util.Map<String, Object> defaults() {
        return java.util.Map.of("memoryModuleEnabled", DEFAULTS.enabled(),
                "autoInjectionEnabled", DEFAULT_AUTO_INJECTION_ENABLED,
                "toolExposureEnabled", DEFAULT_TOOL_EXPOSURE_ENABLED,
                "maxFactsPerUser", DEFAULT_MAX_FACTS_PER_USER, "topKRetrieval", DEFAULT_TOP_K,
                "minRelevanceScore", DEFAULT_MIN_RELEVANCE_SCORE,
                "perConversationMemoryExtractionDefault", DEFAULT_PER_CONVERSATION_DEFAULT,
                "memoryToolInstruction", DEFAULT_MEMORY_TOOL_INSTRUCTION,
                "userProfileOpeningLine", DEFAULT_USER_PROFILE_OPENING_LINE,
                "userProfileTrailingLine", DEFAULT_USER_PROFILE_TRAILING_LINE);
    }

    public static MemoryModuleConfig parseConfig(JsonNode node) {
        if (!node.isObject()) {
            log.warn("Personal memory config is not a JSON object — "
                    + "suspending memory module (fail-closed)");
            return SUSPENDED;
        }

        // Priority 1: explicit module OFF is an operator decision,
        // not a failure — EXPLICITLY_DISABLED regardless of other fields.
        JsonNode moduleNode = node.get("memoryModuleEnabled");
        if (moduleNode != null && moduleNode.isBoolean()
                && !moduleNode.booleanValue()) {
            return new MemoryModuleConfig(
                    MemoryModuleConfig.ConfigState.EXPLICITLY_DISABLED,
                    false, false, 0,
                    DEFAULT_TOP_K, DEFAULT_MIN_RELEVANCE_SCORE,
                    extractionDefault(node),
                    DEFAULT_MEMORY_TOOL_INSTRUCTION,
                    DEFAULT_USER_PROFILE_OPENING_LINE,
                    DEFAULT_USER_PROFILE_TRAILING_LINE);
        }

        // Priority 2: safety-critical field readability — mistyped
        // fields suspend the module rather than silently misbehaving.
        if (hasMistypedSafetyField(node)) {
            log.warn("Safety-critical personal-memory config field has "
                    + "wrong type — suspending memory module (fail-closed)");
            return SUSPENDED;
        }

        // Safety-critical: maxFactsPerUser — fail-closed on invalid
        int maxFacts = safePositiveIntField(node, "maxFactsPerUser",
                DEFAULT_MAX_FACTS_PER_USER);
        if (maxFacts == 0 && node.get("maxFactsPerUser") != null) {
            log.warn("Safety-critical field maxFactsPerUser has invalid "
                    + "value — suspending memory module (fail-closed)");
            return SUSPENDED;
        }

        return new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.ACTIVE,
                safeBooleanField(node, "autoInjectionEnabled",
                        DEFAULT_AUTO_INJECTION_ENABLED),
                safeBooleanField(node, "toolExposureEnabled",
                        DEFAULT_TOOL_EXPOSURE_ENABLED),
                maxFacts,
                Math.min(MemoryModuleConfig.MAX_RETRIEVAL_DEPTH, intField(node, "topKRetrieval", DEFAULT_TOP_K)),
                doubleField(node, "minRelevanceScore",
                        DEFAULT_MIN_RELEVANCE_SCORE),
                extractionDefault(node),
                stringField(node, "memoryToolInstruction",
                        DEFAULT_MEMORY_TOOL_INSTRUCTION),
                stringField(node, "userProfileOpeningLine",
                        DEFAULT_USER_PROFILE_OPENING_LINE),
                stringField(node, "userProfileTrailingLine",
                        DEFAULT_USER_PROFILE_TRAILING_LINE));
    }

    /**
     * Safety-critical boolean: returns {@code false} when the field is
     * present but not a boolean (fail-closed on type mismatch).
     */
    private static boolean safeBooleanField(JsonNode node, String field,
                                            boolean defaultValue) {
        JsonNode child = node.get(field);
        if (child == null) {
            return defaultValue;
        }
        return child.isBoolean() ? child.booleanValue() : false;
    }

    private static int intField(JsonNode node, String field,
                                int defaultValue) {
        JsonNode child = node.get(field);
        if (child != null && child.isNumber()) {
            int value = child.intValue();
            return value > 0 ? value : defaultValue;
        }
        return defaultValue;
    }

    /**
     * Safety-critical positive int: returns {@code 0} when the field is
     * present but not a number (fail-closed on type mismatch), and
     * {@code 0} when the value is non-positive.
     */
    private static int safePositiveIntField(JsonNode node, String field,
                                            int defaultValue) {
        JsonNode child = node.get(field);
        if (child == null) {
            return defaultValue;
        }
        if (!child.isNumber()) {
            return 0;
        }
        int value = child.intValue();
        return value > 0 ? value : 0;
    }

    private static double doubleField(JsonNode node, String field,
                                      double defaultValue) {
        JsonNode child = node.get(field);
        return child != null && child.isNumber()
                ? child.doubleValue() : defaultValue;
    }

    private static String stringField(JsonNode node, String field,
                                      String defaultValue) {
        JsonNode child = node.get(field);
        if (child != null && child.isString()) {
            String value = child.asString();
            return value.isBlank() ? defaultValue : value;
        }
        return defaultValue;
    }

    /**
     * Safety-critical fields must be absent or correctly typed.
     * A present but mistyped safety field triggers SUSPENDED.
     */
    private static boolean hasMistypedSafetyField(JsonNode node) {
        return isMistypedBoolean(node, "memoryModuleEnabled")
                || isMistypedBoolean(node, "autoInjectionEnabled")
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
