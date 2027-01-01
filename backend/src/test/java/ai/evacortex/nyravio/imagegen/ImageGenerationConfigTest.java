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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.admin.AdminConfigService;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@ExtendWith(MockitoExtension.class)
class ImageGenerationConfigTest {

    @Mock
    private AdminConfigService adminConfigService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void defaultsWhenNoAdminConfig() {
        when(adminConfigService.read(ImageGenerationConfig.CONFIG_KEY))
                .thenReturn(Optional.empty());

        ImageGenerationConfig config = ImageGenerationConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config.enabled())
                .isEqualTo(ImageGenerationConfig.DEFAULT_ENABLED);
        assertThat(config.defaultProvider())
                .isEqualTo(ImageGenerationConfig.DEFAULT_PROVIDER);
        assertThat(config.dailyQuotaPerTenant())
                .isEqualTo(ImageGenerationConfig.DEFAULT_DAILY_QUOTA);
        assertThat(config.hourlyLimitPerUser())
                .isEqualTo(ImageGenerationConfig.DEFAULT_HOURLY_LIMIT);
        assertThat(config.safetyEnabled())
                .isEqualTo(ImageGenerationConfig.DEFAULT_SAFETY_ENABLED);
        assertThat(config.safetyBlocklist()).isEmpty();
        assertThat(config.maxImagesPerRequest())
                .isEqualTo(ImageGenerationConfig.DEFAULT_MAX_IMAGES_PER_REQUEST);
        assertThat(config.allowedSizes())
                .isEqualTo(ImageGenerationConfig.DEFAULT_ALLOWED_SIZES);
        assertThat(config.defaultSize())
                .isEqualTo(ImageGenerationConfig.DEFAULT_SIZE);
        assertThat(config.defaultQuality())
                .isEqualTo(ImageGenerationConfig.DEFAULT_QUALITY);
        assertThat(config.defaultStyle())
                .isEqualTo(ImageGenerationConfig.DEFAULT_STYLE);
        assertThat(config.callTimeoutSeconds())
                .isEqualTo(ImageGenerationConfig.DEFAULT_CALL_TIMEOUT_SECONDS);
        assertThat(config.downloadTimeoutSeconds())
                .isEqualTo(ImageGenerationConfig.DEFAULT_DOWNLOAD_TIMEOUT_SECONDS);
    }

    @Test
    void disabledByDefault() {
        ImageGenerationConfig config = ImageGenerationConfig.defaults();
        assertThat(config.enabled()).isFalse();
    }

    @Test
    void partialOverrideMergesWithDefaults() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("enabled", true);
        node.put("dailyQuotaPerTenant", 50);
        node.put("defaultProvider", "custom-provider");

        when(adminConfigService.read(ImageGenerationConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        ImageGenerationConfig config = ImageGenerationConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config.enabled()).isTrue();
        assertThat(config.dailyQuotaPerTenant()).isEqualTo(50);
        assertThat(config.defaultProvider()).isEqualTo("custom-provider");
        assertThat(config.hourlyLimitPerUser())
                .isEqualTo(ImageGenerationConfig.DEFAULT_HOURLY_LIMIT);
        assertThat(config.safetyEnabled())
                .isEqualTo(ImageGenerationConfig.DEFAULT_SAFETY_ENABLED);
    }

    @Test
    void negativeIntFallsBackToDefault() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("dailyQuotaPerTenant", -5);
        node.put("callTimeoutSeconds", -1);

        when(adminConfigService.read(ImageGenerationConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        ImageGenerationConfig config = ImageGenerationConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config.dailyQuotaPerTenant())
                .isEqualTo(ImageGenerationConfig.DEFAULT_DAILY_QUOTA);
        assertThat(config.callTimeoutSeconds())
                .isEqualTo(ImageGenerationConfig.DEFAULT_CALL_TIMEOUT_SECONDS);
    }

    @Test
    void zeroQuotaMeansUnlimited() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("dailyQuotaPerTenant", 0);
        node.put("hourlyLimitPerUser", 0);

        when(adminConfigService.read(ImageGenerationConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        ImageGenerationConfig config = ImageGenerationConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config.dailyQuotaPerTenant()).isZero();
        assertThat(config.hourlyLimitPerUser()).isZero();
    }

    @Test
    void zeroNonQuotaIntFallsBackToDefault() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("maxImagesPerRequest", 0);
        node.put("callTimeoutSeconds", 0);

        when(adminConfigService.read(ImageGenerationConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        ImageGenerationConfig config = ImageGenerationConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config.maxImagesPerRequest())
                .isEqualTo(ImageGenerationConfig.DEFAULT_MAX_IMAGES_PER_REQUEST);
        assertThat(config.callTimeoutSeconds())
                .isEqualTo(ImageGenerationConfig.DEFAULT_CALL_TIMEOUT_SECONDS);
    }

    @Test
    void safetyBlocklistParsedFromArray() {
        ObjectNode node = objectMapper.createObjectNode();
        ArrayNode blocklist = node.putArray("safetyBlocklist");
        blocklist.add("violence");
        blocklist.add("gore");

        when(adminConfigService.read(ImageGenerationConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        ImageGenerationConfig config = ImageGenerationConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config.safetyBlocklist())
                .containsExactly("violence", "gore");
    }

    @Test
    void allowedSizesParsedFromArray() {
        ObjectNode node = objectMapper.createObjectNode();
        ArrayNode sizes = node.putArray("allowedSizes");
        sizes.add("512x512");
        sizes.add("1024x1024");

        when(adminConfigService.read(ImageGenerationConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        ImageGenerationConfig config = ImageGenerationConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config.allowedSizes())
                .containsExactly("512x512", "1024x1024");
    }

    @Test
    void exceptionFallsBackToDefaults() {
        when(adminConfigService.read(ImageGenerationConfig.CONFIG_KEY))
                .thenThrow(new RuntimeException("db error"));

        ImageGenerationConfig config = ImageGenerationConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config).isEqualTo(ImageGenerationConfig.defaults());
    }

    @Test
    void blankStringFieldsFallBackToDefaults() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("defaultProvider", "   ");
        node.put("defaultSize", "");

        when(adminConfigService.read(ImageGenerationConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));

        ImageGenerationConfig config = ImageGenerationConfig.resolve(
                adminConfigService, objectMapper);

        assertThat(config.defaultProvider())
                .isEqualTo(ImageGenerationConfig.DEFAULT_PROVIDER);
        assertThat(config.defaultSize())
                .isEqualTo(ImageGenerationConfig.DEFAULT_SIZE);
    }

    @Test void enabledSettingsRequireReviewedDestinationAndModernOptions() {
        var config = new tools.jackson.databind.ObjectMapper().createObjectNode().put("enabled",true);
        assertThat(ImageGenerationConfig.validSettings(config)).isFalse();
        config.put("providerConnectionId","1").put("endpoint","https://api.openai.com/v1")
                .put("modelId","gpt-image-2.6-flare");
        assertThat(ImageGenerationConfig.validSettings(config)).isTrue();
        assertThat(ImageGenerationConfig.validSettings(config.put("modelId","dall-e-3"))).isFalse();
        config.put("modelId","gpt-image-2.6-flare").put("defaultQuality","standard");
        assertThat(ImageGenerationConfig.validSettings(config)).isFalse();
        config.put("enabled",false).put("endpoint","https://example.org/?token=secret");
        assertThat(ImageGenerationConfig.validSettings(config)).isFalse();
    }
}
