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
 * <p>All controlling fields ({@code memoryModuleEnabled},
 * {@code autoInjectionEnabled}, {@code toolExposureEnabled},
 * {@code perConversationMemoryExtractionDefault},
 * {@code maxFactsPerUser}) use fail-closed
 * extraction: a present but non-boolean/non-numeric value yields the
 * restrictive default rather than the permissive one.
 *
 * <p>When the config store is unavailable, stored JSON is malformed,
 * or no tenant context is established, the resolver returns
 * {@link #FAIL_CLOSED} — module disabled, tool exposure off, zero
 * fact capacity.
 */
@Service
public class MemoryModuleConfigResolver {

    private static final Logger log =
            LoggerFactory.getLogger(MemoryModuleConfigResolver.class);

    static final String ADMIN_CONFIG_KEY = "personal-memory";

    static final boolean DEFAULT_ENABLED = true;
    static final boolean DEFAULT_AUTO_INJECTION_ENABLED = true;
    static final boolean DEFAULT_TOOL_EXPOSURE_ENABLED = true;
    static final int DEFAULT_MAX_FACTS_PER_USER = 500;
    static final int DEFAULT_TOP_K = 10;
    static final double DEFAULT_MIN_RELEVANCE_SCORE = 0.0;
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
            DEFAULT_ENABLED,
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
     * stored JSON is unparseable, or tenant context is missing.
     * Safety-critical fields are closed: module disabled, tool exposure
     * off, zero fact capacity.
     */
    static final MemoryModuleConfig FAIL_CLOSED = new MemoryModuleConfig(
            false,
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

    /**
     * Resolves the personal-memory configuration for the current tenant.
     * Requires an active {@code TenantContext}.
     */
    public MemoryModuleConfig resolve() {
        ConfigResult<JsonNode> result;
        try {
            result = adminConfigService.readSafe(ADMIN_CONFIG_KEY);
        } catch (Exception e) {
            // Covers transaction open/commit/close failures that escape
            // readSafe's own catch — e.g. Spring proxy TransactionException.
            log.warn("Config read failed for personal-memory: [{}]",
                    e.getClass().getSimpleName());
            return FAIL_CLOSED;
        }
        return switch (result) {
            case ConfigResult.Loaded<JsonNode> loaded ->
                    parseConfig(loaded.value());
            case ConfigResult.Absent<JsonNode> a -> DEFAULTS;
            case ConfigResult.Unavailable<JsonNode> u -> {
                log.warn("Personal memory config unavailable — "
                        + "applying fail-closed defaults");
                yield FAIL_CLOSED;
            }
        };
    }

    private MemoryModuleConfig parseConfig(JsonNode node) {
        if (!node.isObject()) {
            log.warn("Personal memory config is not a JSON object — "
                    + "applying fail-closed defaults");
            return FAIL_CLOSED;
        }
        return new MemoryModuleConfig(
                safeBooleanField(node, "memoryModuleEnabled",
                        DEFAULT_ENABLED),
                safeBooleanField(node, "autoInjectionEnabled",
                        DEFAULT_AUTO_INJECTION_ENABLED),
                safeBooleanField(node, "toolExposureEnabled",
                        DEFAULT_TOOL_EXPOSURE_ENABLED),
                safePositiveIntField(node, "maxFactsPerUser",
                        DEFAULT_MAX_FACTS_PER_USER),
                intField(node, "topKRetrieval", DEFAULT_TOP_K),
                doubleField(node, "minRelevanceScore",
                        DEFAULT_MIN_RELEVANCE_SCORE),
                safeBooleanField(node, "perConversationMemoryExtractionDefault",
                        DEFAULT_PER_CONVERSATION_DEFAULT),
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
     * present but not a number (fail-closed on type mismatch).
     */
    /**
     * Safety-critical positive int: returns {@code 0} when the field is
     * present but not a number (fail-closed on type mismatch), and
     * {@code 0} when the value is non-positive (fail-closed on invalid
     * capacity — never restores a permissive default).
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
}
