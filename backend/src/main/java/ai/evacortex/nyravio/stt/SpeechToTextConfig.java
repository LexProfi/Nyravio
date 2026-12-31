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
package ai.evacortex.nyravio.stt;

import ai.evacortex.nyravio.admin.AdminConfigService;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

public record SpeechToTextConfig(
        boolean enabled,
        String defaultProvider,
        String defaultLanguage,
        int maxDurationSeconds,
        int maxFileSizeMb,
        List<String> allowedFormats,
        String whisperModel,
        String whisperEndpoint,
        int callTimeoutSeconds,
        String providerConnectionId
) {

    private static final Logger log =
            LoggerFactory.getLogger(SpeechToTextConfig.class);

    static final String CONFIG_KEY = "speech_to_text";

    static final boolean DEFAULT_ENABLED = false;
    static final String DEFAULT_PROVIDER = "openai";
    static final String DEFAULT_LANGUAGE = "auto";
    static final int DEFAULT_MAX_DURATION_SECONDS = 300;
    static final int DEFAULT_MAX_FILE_SIZE_MB = 25;
    static final String DEFAULT_WHISPER_MODEL = "whisper-1";
    static final String DEFAULT_WHISPER_ENDPOINT = "";
    static final int DEFAULT_CALL_TIMEOUT_SECONDS = 60;

    static final List<String> DEFAULT_ALLOWED_FORMATS = List.of(
            "webm", "mp3", "wav", "m4a", "ogg", "mp4", "mpeg", "mpga",
            "flac");

    static final String FIELD_ENABLED = "enabled";
    static final String FIELD_DEFAULT_PROVIDER = "defaultProvider";
    static final String FIELD_DEFAULT_LANGUAGE = "defaultLanguage";
    static final String FIELD_MAX_DURATION_SECONDS = "maxDurationSeconds";
    static final String FIELD_MAX_FILE_SIZE_MB = "maxFileSizeMb";
    static final String FIELD_ALLOWED_FORMATS = "allowedFormats";
    static final String FIELD_WHISPER_MODEL = "whisperModel";
    static final String FIELD_WHISPER_ENDPOINT = "whisperEndpoint";
    static final String FIELD_CALL_TIMEOUT_SECONDS = "callTimeoutSeconds";

    static SpeechToTextConfig resolve(AdminConfigService adminConfigService) {
        try {
            Optional<JsonNode> configOpt = adminConfigService.read(CONFIG_KEY);
            if (configOpt.isEmpty()) {
                return defaults();
            }
            JsonNode config = configOpt.get();
            return new SpeechToTextConfig(
                    booleanOr(config, FIELD_ENABLED, DEFAULT_ENABLED),
                    textOr(config, FIELD_DEFAULT_PROVIDER, DEFAULT_PROVIDER),
                    textOr(config, FIELD_DEFAULT_LANGUAGE, DEFAULT_LANGUAGE),
                    intOr(config, FIELD_MAX_DURATION_SECONDS,
                            DEFAULT_MAX_DURATION_SECONDS),
                    intOr(config, FIELD_MAX_FILE_SIZE_MB,
                            DEFAULT_MAX_FILE_SIZE_MB),
                    stringListOr(config, FIELD_ALLOWED_FORMATS,
                            DEFAULT_ALLOWED_FORMATS),
                    textOr(config, FIELD_WHISPER_MODEL, defaultModel(config)),
                    textOr(config, FIELD_WHISPER_ENDPOINT,
                            DEFAULT_WHISPER_ENDPOINT),
                    intOr(config, FIELD_CALL_TIMEOUT_SECONDS,
                            DEFAULT_CALL_TIMEOUT_SECONDS),
                    textOr(config, "providerConnectionId", ""));
        } catch (Exception e) {
            log.warn("Failed to resolve speech-to-text config, "
                    + "using defaults: {}", e.getMessage());
            return defaults();
        }
    }

    private static String defaultModel(JsonNode config) {
        if (textOr(config, "providerConnectionId", "").isEmpty()) return DEFAULT_WHISPER_MODEL;
        var endpoint = java.net.URI.create(textOr(config, FIELD_WHISPER_ENDPOINT, ""));
        return "api.openai.com".equalsIgnoreCase(endpoint.getHost()) ? "gpt-transcribe" : "";
    }

    public static SpeechToTextConfig defaults() {
        return new SpeechToTextConfig(
                DEFAULT_ENABLED,
                DEFAULT_PROVIDER,
                DEFAULT_LANGUAGE,
                DEFAULT_MAX_DURATION_SECONDS,
                DEFAULT_MAX_FILE_SIZE_MB,
                DEFAULT_ALLOWED_FORMATS,
                DEFAULT_WHISPER_MODEL,
                DEFAULT_WHISPER_ENDPOINT,
                DEFAULT_CALL_TIMEOUT_SECONDS, "");
    }

    // This is an equality check for a previously displayed configuration,
    // never a substitute for current tenant and model authorization.
    String destination(String tenant) {
        String identity = String.join("\n", tenant, providerConnectionId, whisperEndpoint, whisperModel);
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            return java.util.HexFormat.of().formatHex(digest.digest(identity.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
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

    private static int intOr(JsonNode node, String field, int defaultValue) {
        JsonNode child = node.get(field);
        if (child != null && child.isNumber()) {
            int value = child.intValue();
            return value > 0 ? value : defaultValue;
        }
        return defaultValue;
    }

    private static List<String> stringListOr(JsonNode node, String field,
                                              List<String> defaultValue) {
        JsonNode child = node.get(field);
        if (child != null && child.isArray()) {
            List<String> result = new ArrayList<>();
            for (JsonNode element : child) {
                if (element.isString()) {
                    String val = element.asString();
                    if (val != null && !val.isBlank()) {
                        result.add(val);
                    }
                }
            }
            return result.isEmpty()
                    ? defaultValue
                    : Collections.unmodifiableList(result);
        }
        return defaultValue;
    }
}
