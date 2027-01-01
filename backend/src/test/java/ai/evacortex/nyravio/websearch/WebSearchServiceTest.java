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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.admin.AdminConfigEncryption;
import ai.evacortex.nyravio.admin.AdminConfigService;
import ai.evacortex.nyravio.secret.SecretResolutionException;
import ai.evacortex.nyravio.secret.SecretResolutionService;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class WebSearchServiceTest {

    @Mock
    private AdminConfigService adminConfigService;

    @Mock
    private SecretResolutionService secretResolutionService;

    @Mock
    private AdminConfigEncryption encryption;

    @Mock
    private TavilySearchAdapter tavilyAdapter;

    @Mock
    private BraveSearchAdapter braveAdapter;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private WebSearchService service;

    @BeforeEach
    void setUp() {
        when(tavilyAdapter.providerName()).thenReturn("tavily");
        when(braveAdapter.providerName()).thenReturn("brave");
        org.mockito.Mockito.lenient()
                .when(encryption.decrypt(anyString()))
                .thenAnswer(inv -> inv.getArgument(0));
        service = new WebSearchService(
                List.of(tavilyAdapter, braveAdapter),
                adminConfigService,
                secretResolutionService,
                objectMapper,
                encryption, null);
    }

    @Test
    void disabledConfigReportsFailure() {
        when(adminConfigService.read("web_search"))
                .thenReturn(Optional.empty());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.search(service.resolveConfig(), "test", null, null))
                .isInstanceOf(SearchFailure.class);
        verify(tavilyAdapter, never()).search(any());
    }

    @Test
    void enabledConfigRoutesToCorrectAdapter() {
        setupConfig("""
                {"enabled":true,"provider":"tavily",\
                "credential":"env:TAVILY_KEY"}""");
        when(secretResolutionService.resolve("env:TAVILY_KEY"))
                .thenReturn("resolved-key");
        when(tavilyAdapter.search(any()))
                .thenReturn(new SearchResults(1, List.of(new WebSearchResult(
                        "Title", "https://url.com", "Content"))));

        List<WebSearchResult> results = service.search(service.resolveConfig(), "test query", null, null).hits();

        assertThat(results).hasSize(1);
        assertThat(results.getFirst().title()).isEqualTo("Title");

        ArgumentCaptor<WebSearchRequest> captor =
                ArgumentCaptor.forClass(WebSearchRequest.class);
        verify(tavilyAdapter).search(captor.capture());
        assertThat(captor.getValue().credential())
                .isEqualTo("resolved-key");
    }

    @Test
    void routesToBraveAdapter() {
        setupConfig("""
                {"enabled":true,"provider":"brave",\
                "credential":"env:BRAVE_KEY"}""");
        when(secretResolutionService.resolve("env:BRAVE_KEY"))
                .thenReturn("brave-key");
        when(braveAdapter.search(any())).thenReturn(SearchResults.empty());

        service.search(service.resolveConfig(), "test", null, null);

        verify(braveAdapter).search(any());
        verify(tavilyAdapter, never()).search(any());
    }

    @Test
    void credentialResolutionFailureStopsBeforeTransport() {
        setupConfig("""
                {"enabled":true,"provider":"tavily",\
                "credential":"env:MISSING"}""");
        when(secretResolutionService.resolve("env:MISSING"))
                .thenThrow(new SecretResolutionException("not found"));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.search(service.resolveConfig(), "test", null, null))
                .isInstanceOf(SearchFailure.class);
        verify(tavilyAdapter, never()).search(any());
    }

    @Test
    void adapterFailureReportsFailure() {
        setupConfig("""
                {"enabled":true,"provider":"tavily"}""");
        when(tavilyAdapter.search(any()))
                .thenThrow(new RuntimeException("boom"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.search(service.resolveConfig(), "test", null, null))
                .isInstanceOf(SearchFailure.class);
    }

    @Test
    void queryTruncatedToMaxLength() {
        setupConfig("""
                {"enabled":true,"provider":"tavily",\
                "maxQueryLength":10}""");
        when(tavilyAdapter.search(any())).thenReturn(SearchResults.empty());

        String longQuery = "A".repeat(50);
        service.search(service.resolveConfig(), longQuery, null, null);

        ArgumentCaptor<WebSearchRequest> captor =
                ArgumentCaptor.forClass(WebSearchRequest.class);
        verify(tavilyAdapter).search(captor.capture());
        assertThat(captor.getValue().query()).hasSize(10);
    }

    @Test
    void blankQueryReturnsEmptyList() {
        setupConfig("""
                {"enabled":true,"provider":"tavily"}""");

        List<WebSearchResult> results = service.search(service.resolveConfig(), "   ", null, null).hits();

        assertThat(results).isEmpty();
        verify(tavilyAdapter, never()).search(any());
    }

    @Test
    void nullQueryReturnsEmptyList() {
        setupConfig("""
                {"enabled":true,"provider":"tavily"}""");

        List<WebSearchResult> results = service.search(service.resolveConfig(), null, null, null).hits();

        assertThat(results).isEmpty();
    }

    @Test
    void unknownProviderReportsFailure() {
        setupConfig("""
                {"enabled":true,"provider":"bing"}""");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.search(service.resolveConfig(), "test", null, null))
                .isInstanceOf(SearchFailure.class);
    }

    @Test
    void maxResultsOverridePassedToRequest() {
        setupConfig("""
                {"enabled":true,"provider":"tavily",\
                "resultCount":5}""");
        when(tavilyAdapter.search(any())).thenReturn(SearchResults.empty());

        service.search(service.resolveConfig(), "test", 3, null);

        ArgumentCaptor<WebSearchRequest> captor =
                ArgumentCaptor.forClass(WebSearchRequest.class);
        verify(tavilyAdapter).search(captor.capture());
        assertThat(captor.getValue().maxResults()).isEqualTo(3);
    }

    @Test
    void nullMaxResultsUsesConfigDefault() {
        setupConfig("""
                {"enabled":true,"provider":"tavily",\
                "resultCount":7}""");
        when(tavilyAdapter.search(any())).thenReturn(SearchResults.empty());

        service.search(service.resolveConfig(), "test", null, null);

        ArgumentCaptor<WebSearchRequest> captor =
                ArgumentCaptor.forClass(WebSearchRequest.class);
        verify(tavilyAdapter).search(captor.capture());
        assertThat(captor.getValue().maxResults()).isEqualTo(7);
    }

    @Test
    void isEnabledReturnsFalseByDefault() {
        when(adminConfigService.read("web_search"))
                .thenReturn(Optional.empty());

        assertThat(service.available(service.resolveConfig())).isFalse();
    }

    @Test
    void adminProbeUsesOnlyItsFixedQueryWhileModelsAreBlocked() {
        setupConfig("""
                {"enabled":true,"provider":"tavily","toolModeEnabled":false}""");
        var config = service.resolveConfig();
        when(secretResolutionService.resolve("env:SYNTHETIC")).thenReturn("synthetic");
        when(tavilyAdapter.search(any())).thenReturn(SearchResults.empty());
        assertThat(service.available(config)).isFalse();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.search(config, "model", null, null))
                .isInstanceOf(SearchFailure.class);
        service.check(config);
        var sent = ArgumentCaptor.forClass(WebSearchRequest.class);
        verify(tavilyAdapter).search(sent.capture());
        assertThat(sent.getValue().query()).isEqualTo("weather");
        assertThat(sent.getValue().maxResults()).isOne();
    }

    private void setupConfig(String json) {
        var node = (tools.jackson.databind.node.ObjectNode) objectMapper.readTree(json);
        if (!node.has("toolModeEnabled")) node.put("toolModeEnabled", true);
        if (!node.has("credential")) node.put("credential", "env:SYNTHETIC");
        when(adminConfigService.read("web_search"))
                .thenReturn(Optional.of(node));
    }
}
