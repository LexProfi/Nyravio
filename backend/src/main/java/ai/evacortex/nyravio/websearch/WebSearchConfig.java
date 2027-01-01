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
package ai.evacortex.nyravio.websearch;

import ai.evacortex.nyravio.admin.AdminConfigEncryption;
import ai.evacortex.nyravio.admin.AdminConfigService;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public record WebSearchConfig(
        boolean enabled,
        String provider,
        int resultCount,
        String credential,
        String selfHostedUrl,
        int timeoutSeconds,
        int maxQueryLength,
        int maxContentLength,
        boolean toolModeEnabled
) {

    private static final Logger log =
            LoggerFactory.getLogger(WebSearchConfig.class);

    static final String CONFIG_KEY = "web_search";

    static final boolean DEFAULT_ENABLED = false;
    static final String DEFAULT_PROVIDER = "tavily";
    static final int DEFAULT_RESULT_COUNT = 5;
    static final int DEFAULT_TIMEOUT_SECONDS = 10;
    static final int DEFAULT_MAX_QUERY_LENGTH = 300;
    static final int DEFAULT_MAX_CONTENT_LENGTH = 300;
    static final boolean DEFAULT_TOOL_MODE_ENABLED = false;

    static final String FIELD_ENABLED = "enabled";
    static final String FIELD_PROVIDER = "provider";
    static final String FIELD_RESULT_COUNT = "resultCount";
    static final String FIELD_CREDENTIAL = "credential";
    static final String FIELD_SELF_HOSTED_URL = "selfHostedUrl";
    static final String FIELD_TIMEOUT_SECONDS = "timeoutSeconds";
    static final String FIELD_MAX_QUERY_LENGTH = "maxQueryLength";
    static final String FIELD_MAX_CONTENT_LENGTH = "maxContentLength";
    static final String FIELD_TOOL_MODE_ENABLED = "toolModeEnabled";

    public boolean usable() {
        return toolModeEnabled && configured();
    }

    boolean configured() {
        if (!enabled) return false;
        return switch (provider.toLowerCase(java.util.Locale.ROOT)) {
            case "searxng" -> selfHostedUrl != null && !selfHostedUrl.isBlank();
            case "brave", "google_cse", "tavily" -> credential != null && !credential.isBlank();
            default -> false;
        };
    }

    @Override public String toString() { return "WebSearchConfig[enabled=" + enabled + "]"; }

    static WebSearchConfig resolve(AdminConfigService adminConfigService,
                                   ObjectMapper objectMapper,
                                   AdminConfigEncryption encryption) {
        try {
            Optional<JsonNode> configOpt = adminConfigService.read(CONFIG_KEY);
            if (configOpt.isEmpty()) {
                return defaults();
            }
            JsonNode config = configOpt.get();
            String rawCredential = textOrNull(config, FIELD_CREDENTIAL);
            String credential = rawCredential != null
                    ? encryption.decrypt(rawCredential) : null;
            return new WebSearchConfig(
                    booleanOr(config, FIELD_ENABLED, DEFAULT_ENABLED),
                    textOr(config, FIELD_PROVIDER, DEFAULT_PROVIDER),
                    intOr(config, FIELD_RESULT_COUNT, DEFAULT_RESULT_COUNT),
                    credential,
                    textOrNull(config, FIELD_SELF_HOSTED_URL),
                    intOr(config, FIELD_TIMEOUT_SECONDS,
                            DEFAULT_TIMEOUT_SECONDS),
                    intOr(config, FIELD_MAX_QUERY_LENGTH,
                            DEFAULT_MAX_QUERY_LENGTH),
                    intOr(config, FIELD_MAX_CONTENT_LENGTH,
                            DEFAULT_MAX_CONTENT_LENGTH),
                    booleanOr(config, FIELD_TOOL_MODE_ENABLED,
                            DEFAULT_TOOL_MODE_ENABLED));
        } catch (Exception e) {
            log.warn("Failed to resolve web search config, "
                    + "using defaults: {}", e.getClass().getSimpleName());
            return defaults();
        }
    }

    public static WebSearchConfig defaults() {
        return new WebSearchConfig(
                DEFAULT_ENABLED,
                DEFAULT_PROVIDER,
                DEFAULT_RESULT_COUNT,
                null,
                null,
                DEFAULT_TIMEOUT_SECONDS,
                DEFAULT_MAX_QUERY_LENGTH,
                DEFAULT_MAX_CONTENT_LENGTH,
                DEFAULT_TOOL_MODE_ENABLED);
    }

    private static boolean booleanOr(JsonNode node, String field,
                                     boolean defaultValue) {
        JsonNode child = node.get(field);
        if (child != null && child.isBoolean()) {
            return child.booleanValue();
        }
        return defaultValue;
    }

    private static String textOr(JsonNode node, String field,
                                 String defaultValue) {
        JsonNode child = node.get(field);
        if (child != null && child.isString()) {
            String value = child.asString();
            return (value != null && !value.isBlank()) ? value : defaultValue;
        }
        return defaultValue;
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode child = node.get(field);
        if (child != null && child.isString()) {
            String value = child.asString();
            return (value != null && !value.isBlank()) ? value : null;
        }
        return null;
    }

    private static int intOr(JsonNode node, String field, int defaultValue) {
        JsonNode child = node.get(field);
        if (child != null && child.isNumber()) {
            int value = child.intValue();
            return value > 0 ? value : defaultValue;
        }
        return defaultValue;
    }
}
