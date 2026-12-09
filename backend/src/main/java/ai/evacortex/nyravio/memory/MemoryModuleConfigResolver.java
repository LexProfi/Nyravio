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

import ai.evacortex.nyravio.admin.AdminConfigEntry;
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
     * Restrictive config returned when the config store is unreachable or
     * stored JSON is unparseable. Safety-critical fields are closed:
     * module disabled, tool exposure off, zero fact capacity.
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

    private final AdminConfigRepository adminConfigRepository;
    private final ObjectMapper objectMapper;

    public MemoryModuleConfigResolver(AdminConfigRepository adminConfigRepository,
                                       ObjectMapper objectMapper) {
        this.adminConfigRepository = adminConfigRepository;
        this.objectMapper = objectMapper;
    }

    public MemoryModuleConfig resolve(String tenantId) {
        if (tenantId == null) {
            return DEFAULTS;
        }
        try {
            return adminConfigRepository
                    .findByTenantIdAndConfigKey(tenantId, ADMIN_CONFIG_KEY)
                    .map(AdminConfigEntry::getConfigValue)
                    .map(this::parseConfig)
                    .orElse(DEFAULTS);
        } catch (Exception e) {
            log.warn("Config store unavailable for personal-memory, "
                    + "tenant={}: {} — applying fail-closed defaults",
                    tenantId, e.getMessage());
            return FAIL_CLOSED;
        }
    }

    private MemoryModuleConfig parseConfig(String configValue) {
        if (configValue == null || configValue.isBlank()) {
            return DEFAULTS;
        }
        try {
            JsonNode node = objectMapper.readTree(configValue);
            return new MemoryModuleConfig(
                    safeBooleanField(node, "memoryModuleEnabled", DEFAULT_ENABLED),
                    booleanField(node, "autoInjectionEnabled", DEFAULT_AUTO_INJECTION_ENABLED),
                    safeBooleanField(node, "toolExposureEnabled", DEFAULT_TOOL_EXPOSURE_ENABLED),
                    safePositiveIntField(node, "maxFactsPerUser", DEFAULT_MAX_FACTS_PER_USER),
                    intField(node, "topKRetrieval", DEFAULT_TOP_K),
                    doubleField(node, "minRelevanceScore", DEFAULT_MIN_RELEVANCE_SCORE),
                    booleanField(node, "perConversationMemoryExtractionDefault",
                            DEFAULT_PER_CONVERSATION_DEFAULT),
                    stringField(node, "memoryToolInstruction", DEFAULT_MEMORY_TOOL_INSTRUCTION),
                    stringField(node, "userProfileOpeningLine",
                            DEFAULT_USER_PROFILE_OPENING_LINE),
                    stringField(node, "userProfileTrailingLine",
                            DEFAULT_USER_PROFILE_TRAILING_LINE));
        } catch (Exception e) {
            log.warn("Failed to parse personal-memory config JSON: {} "
                    + "— applying fail-closed defaults", e.getMessage());
            return FAIL_CLOSED;
        }
    }

    private static boolean booleanField(JsonNode node, String field, boolean defaultValue) {
        JsonNode child = node.get(field);
        return child != null && child.isBoolean() ? child.booleanValue() : defaultValue;
    }

    /**
     * Safety-critical boolean: returns {@code false} when the field is
     * present but not a boolean (fail-closed on type mismatch).
     */
    private static boolean safeBooleanField(JsonNode node, String field, boolean defaultValue) {
        JsonNode child = node.get(field);
        if (child == null) {
            return defaultValue;
        }
        if (!child.isBoolean()) {
            return false;
        }
        return child.booleanValue();
    }

    private static int intField(JsonNode node, String field, int defaultValue) {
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
    private static int safePositiveIntField(JsonNode node, String field, int defaultValue) {
        JsonNode child = node.get(field);
        if (child == null) {
            return defaultValue;
        }
        if (!child.isNumber()) {
            return 0;
        }
        int value = child.intValue();
        return value > 0 ? value : defaultValue;
    }

    private static double doubleField(JsonNode node, String field, double defaultValue) {
        JsonNode child = node.get(field);
        return child != null && child.isNumber() ? child.doubleValue() : defaultValue;
    }

    private static String stringField(JsonNode node, String field, String defaultValue) {
        JsonNode child = node.get(field);
        if (child != null && child.isString()) {
            String value = child.asString();
            return value.isBlank() ? defaultValue : value;
        }
        return defaultValue;
    }
}
