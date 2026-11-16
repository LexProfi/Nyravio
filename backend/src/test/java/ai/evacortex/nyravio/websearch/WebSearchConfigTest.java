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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.admin.AdminConfigEncryption;
import ai.evacortex.nyravio.admin.AdminConfigService;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class WebSearchConfigTest {

    @Mock
    private AdminConfigService adminConfigService;

    @Mock
    private AdminConfigEncryption encryption;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.lenient()
                .when(encryption.decrypt(anyString()))
                .thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void defaultsReturnsExpectedValues() {
        WebSearchConfig config = WebSearchConfig.defaults();

        assertThat(config.enabled()).isFalse();
        assertThat(config.provider()).isEqualTo("tavily");
        assertThat(config.resultCount()).isEqualTo(5);
        assertThat(config.credential()).isNull();
        assertThat(config.selfHostedUrl()).isNull();
        assertThat(config.timeoutSeconds()).isEqualTo(10);
        assertThat(config.maxQueryLength()).isEqualTo(300);
        assertThat(config.maxContentLength()).isEqualTo(300);
        assertThat(config.toolModeEnabled()).isFalse();
        assertThat(config.pipelineModeEnabled()).isFalse();
    }

    @Test
    void resolveWithNoConfigReturnsDefaults() {
        when(adminConfigService.read("web_search"))
                .thenReturn(Optional.empty());

        WebSearchConfig config = WebSearchConfig.resolve(
                adminConfigService, objectMapper, encryption);

        assertThat(config).isEqualTo(WebSearchConfig.defaults());
    }

    @Test
    void resolveWithCustomValues() {
        String json = """
                {"enabled":true,"provider":"brave","resultCount":10,\
                "credential":"env:BRAVE_KEY","selfHostedUrl":"http://my.searxng",\
                "timeoutSeconds":20,\
                "maxQueryLength":500,"maxContentLength":1000,\
                "toolModeEnabled":true,"pipelineModeEnabled":true}""";
        JsonNode node = objectMapper.readTree(json);
        when(adminConfigService.read("web_search"))
                .thenReturn(Optional.of(node));

        WebSearchConfig config = WebSearchConfig.resolve(
                adminConfigService, objectMapper, encryption);

        assertThat(config.enabled()).isTrue();
        assertThat(config.provider()).isEqualTo("brave");
        assertThat(config.resultCount()).isEqualTo(10);
        assertThat(config.credential()).isEqualTo("env:BRAVE_KEY");
        assertThat(config.selfHostedUrl()).isEqualTo("http://my.searxng");
        assertThat(config.timeoutSeconds()).isEqualTo(20);
        assertThat(config.maxQueryLength()).isEqualTo(500);
        assertThat(config.maxContentLength()).isEqualTo(1000);
        assertThat(config.toolModeEnabled()).isTrue();
        assertThat(config.pipelineModeEnabled()).isTrue();
    }

    @Test
    void resolveWithInvalidValuesFallsBackToDefaults() {
        String json = """
                {"enabled":"not-a-boolean","provider":"",\
                "resultCount":-5,"timeoutSeconds":0}""";
        JsonNode node = objectMapper.readTree(json);
        when(adminConfigService.read("web_search"))
                .thenReturn(Optional.of(node));

        WebSearchConfig config = WebSearchConfig.resolve(
                adminConfigService, objectMapper, encryption);

        assertThat(config.enabled()).isFalse();
        assertThat(config.provider()).isEqualTo("tavily");
        assertThat(config.resultCount()).isEqualTo(5);
        assertThat(config.timeoutSeconds()).isEqualTo(10);
    }

    @Test
    void resolveWithExceptionReturnsDefaults() {
        when(adminConfigService.read("web_search"))
                .thenThrow(new RuntimeException("db error"));

        WebSearchConfig config = WebSearchConfig.resolve(
                adminConfigService, objectMapper, encryption);

        assertThat(config).isEqualTo(WebSearchConfig.defaults());
    }

    @Test
    void nullableFieldsReturnNullWhenAbsent() {
        String json = """
                {"enabled":true,"provider":"tavily"}""";
        JsonNode node = objectMapper.readTree(json);
        when(adminConfigService.read("web_search"))
                .thenReturn(Optional.of(node));

        WebSearchConfig config = WebSearchConfig.resolve(
                adminConfigService, objectMapper, encryption);

        assertThat(config.credential()).isNull();
        assertThat(config.selfHostedUrl()).isNull();
    }

    @Test
    void blankNullableFieldsReturnNull() {
        String json = """
                {"credential":"  ","selfHostedUrl":""}""";
        JsonNode node = objectMapper.readTree(json);
        when(adminConfigService.read("web_search"))
                .thenReturn(Optional.of(node));

        WebSearchConfig config = WebSearchConfig.resolve(
                adminConfigService, objectMapper, encryption);

        assertThat(config.credential()).isNull();
        assertThat(config.selfHostedUrl()).isNull();
    }
}
