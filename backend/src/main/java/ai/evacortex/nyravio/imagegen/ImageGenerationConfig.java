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
package ai.evacortex.nyravio.imagegen;

import ai.evacortex.nyravio.admin.AdminConfigService;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public record ImageGenerationConfig(
        boolean enabled,
        String defaultProvider,
        int dailyQuotaPerTenant,
        int hourlyLimitPerUser,
        boolean safetyEnabled,
        List<String> safetyBlocklist,
        int maxImagesPerRequest,
        List<String> allowedSizes,
        String defaultSize,
        String defaultQuality,
        String defaultStyle,
        int callTimeoutSeconds,
        int downloadTimeoutSeconds,
        String providerConnectionId, String endpoint, String modelId, String outputFormat
) {

    private static final Logger log =
            LoggerFactory.getLogger(ImageGenerationConfig.class);

    static final String CONFIG_KEY = "image_generation";

    static final boolean DEFAULT_ENABLED = false;
    static final String DEFAULT_PROVIDER = "openai";
    static final int DEFAULT_DAILY_QUOTA = 100;
    static final int DEFAULT_HOURLY_LIMIT = 20;
    static final boolean DEFAULT_SAFETY_ENABLED = true;
    static final int DEFAULT_MAX_IMAGES_PER_REQUEST = 4;
    static final String DEFAULT_SIZE = "1024x1024";
    static final String DEFAULT_QUALITY = "auto";
    static final String DEFAULT_STYLE = "";
    static final int DEFAULT_CALL_TIMEOUT_SECONDS = 60;
    static final int DEFAULT_DOWNLOAD_TIMEOUT_SECONDS = 30;

    static final List<String> DEFAULT_ALLOWED_SIZES = List.of(
            "1024x1024", "1024x1536", "1536x1024");

    static final List<String> DEFAULT_SAFETY_BLOCKLIST = List.of();

    static final String FIELD_ENABLED = "enabled";
    static final String FIELD_DEFAULT_PROVIDER = "defaultProvider";
    static final String FIELD_DAILY_QUOTA = "dailyQuotaPerTenant";
    static final String FIELD_HOURLY_LIMIT = "hourlyLimitPerUser";
    static final String FIELD_SAFETY_ENABLED = "safetyEnabled";
    static final String FIELD_SAFETY_BLOCKLIST = "safetyBlocklist";
    static final String FIELD_MAX_IMAGES_PER_REQUEST = "maxImagesPerRequest";
    static final String FIELD_ALLOWED_SIZES = "allowedSizes";
    static final String FIELD_DEFAULT_SIZE = "defaultSize";
    static final String FIELD_DEFAULT_QUALITY = "defaultQuality";
    static final String FIELD_DEFAULT_STYLE = "defaultStyle";
    static final String FIELD_CALL_TIMEOUT_SECONDS = "callTimeoutSeconds";
    static final String FIELD_DOWNLOAD_TIMEOUT_SECONDS = "downloadTimeoutSeconds";

    List<String> qualities() { return OpenAiImageAdapter.qualities(modelId); }

    boolean valid() {
        return !modelId.isBlank() && !providerConnectionId.isBlank() && !endpoint.isBlank()
                && DEFAULT_ALLOWED_SIZES.containsAll(allowedSizes) && allowedSizes.contains(defaultSize)
                && qualities().contains(defaultQuality) && List.of("png", "jpeg").contains(outputFormat)
                && maxImagesPerRequest >= 1 && maxImagesPerRequest <= 10 && callTimeoutSeconds <= 300;
    }

    static ImageGenerationConfig resolve(AdminConfigService adminConfigService,
                                         ObjectMapper objectMapper) {
        try {
            Optional<JsonNode> configOpt = adminConfigService.read(CONFIG_KEY);
            if (configOpt.isEmpty()) {
                return defaults();
            }
            JsonNode config = configOpt.get();
            return parse(config);
        } catch (Exception e) {
            log.warn("Failed to resolve image generation config, "
                    + "using defaults: {}", e.getMessage());
            return defaults();
        }
    }

    private static ImageGenerationConfig parse(JsonNode config) {
        return new ImageGenerationConfig(
                booleanOr(config, FIELD_ENABLED, DEFAULT_ENABLED),
                textOr(config, FIELD_DEFAULT_PROVIDER, DEFAULT_PROVIDER),
                intOrNonNeg(config, FIELD_DAILY_QUOTA, DEFAULT_DAILY_QUOTA),
                intOrNonNeg(config, FIELD_HOURLY_LIMIT, DEFAULT_HOURLY_LIMIT),
                booleanOr(config, FIELD_SAFETY_ENABLED,
                        DEFAULT_SAFETY_ENABLED),
                stringListOr(config, FIELD_SAFETY_BLOCKLIST,
                        DEFAULT_SAFETY_BLOCKLIST),
                intOr(config, FIELD_MAX_IMAGES_PER_REQUEST,
                        DEFAULT_MAX_IMAGES_PER_REQUEST),
                stringListOr(config, FIELD_ALLOWED_SIZES,
                        DEFAULT_ALLOWED_SIZES),
                textOr(config, FIELD_DEFAULT_SIZE, DEFAULT_SIZE),
                textOr(config, FIELD_DEFAULT_QUALITY, DEFAULT_QUALITY),
                textOr(config, FIELD_DEFAULT_STYLE, DEFAULT_STYLE),
                intOr(config, FIELD_CALL_TIMEOUT_SECONDS,
                        DEFAULT_CALL_TIMEOUT_SECONDS),
                intOr(config, FIELD_DOWNLOAD_TIMEOUT_SECONDS,
                        DEFAULT_DOWNLOAD_TIMEOUT_SECONDS),
                textOr(config, "providerConnectionId", ""), textOr(config, "endpoint", ""),
                textOr(config, "modelId", ""), textOr(config, "outputFormat", "png"));
    }

    public static boolean validSettings(JsonNode node) {
        var policy = parse(node);
        if (!policy.endpoint().isEmpty()) {
            try {
                var uri = java.net.URI.create(policy.endpoint());
                if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                        || uri.getFragment() != null || !List.of("https", "http").contains(uri.getScheme())) return false;
            } catch (IllegalArgumentException malformed) {
                return false;
            }
        }
        if (!policy.enabled()) return true;
        if (!policy.valid() || !"openai".equals(policy.defaultProvider())
                || !policy.providerConnectionId().matches("[0-9]+")
                || !OpenAiImageAdapter.validModel(policy.endpoint(), policy.modelId())) return false;
        if (node.has("allowedSizes")) {
            if (!node.get("allowedSizes").isArray()) return false;
            for (var size : node.get("allowedSizes")) {
                if (!size.isString() || !DEFAULT_ALLOWED_SIZES.contains(size.asString())) return false;
            }
        }
        return true;
    }

    public static ImageGenerationConfig defaults() {
        return new ImageGenerationConfig(
                DEFAULT_ENABLED,
                DEFAULT_PROVIDER,
                DEFAULT_DAILY_QUOTA,
                DEFAULT_HOURLY_LIMIT,
                DEFAULT_SAFETY_ENABLED,
                DEFAULT_SAFETY_BLOCKLIST,
                DEFAULT_MAX_IMAGES_PER_REQUEST,
                DEFAULT_ALLOWED_SIZES,
                DEFAULT_SIZE,
                DEFAULT_QUALITY,
                DEFAULT_STYLE,
                DEFAULT_CALL_TIMEOUT_SECONDS,
                DEFAULT_DOWNLOAD_TIMEOUT_SECONDS, "", "", "", "png");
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

    private static int intOrNonNeg(JsonNode node, String field,
                                    int defaultValue) {
        JsonNode child = node.get(field);
        if (child != null && child.isNumber()) {
            int value = child.intValue();
            return value >= 0 ? value : defaultValue;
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
            return Collections.unmodifiableList(result);
        }
        return defaultValue;
    }
}
