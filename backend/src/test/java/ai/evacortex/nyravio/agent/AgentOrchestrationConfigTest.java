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
package ai.evacortex.nyravio.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.admin.AdminConfigService;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@ExtendWith(MockitoExtension.class)
class AgentOrchestrationConfigTest {

    @Mock private AdminConfigService adminConfigService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private AgentOrchestrationConfig config;

    @BeforeEach
    void setUp() {
        config = new AgentOrchestrationConfig(adminConfigService);
    }

    // ---- Defaults when config key is absent ----

    @Test
    void defaultEnabledWhenConfigMissing() {
        when(adminConfigService.read("agent-orchestration")).thenReturn(Optional.empty());
        assertThat(config.isEnabled()).isTrue();
    }

    @Test
    void defaultMaxIterationsWhenConfigMissing() {
        when(adminConfigService.read("agent-orchestration")).thenReturn(Optional.empty());
        assertThat(config.getMaxIterations()).isEqualTo(25);
    }

    @Test
    void defaultWallClockSecondsWhenConfigMissing() {
        when(adminConfigService.read("agent-orchestration")).thenReturn(Optional.empty());
        assertThat(config.getWallClockSeconds()).isEqualTo(300L);
    }

    @Test
    void defaultMaxToolCallsWhenConfigMissing() {
        when(adminConfigService.read("agent-orchestration")).thenReturn(Optional.empty());
        assertThat(config.getMaxToolCalls()).isEqualTo(50);
    }

    @Test
    void defaultApprovalTimeoutWhenConfigMissing() {
        when(adminConfigService.read("agent-orchestration")).thenReturn(Optional.empty());
        assertThat(config.getApprovalTimeoutSeconds()).isEqualTo(300L);
    }

    @Test
    void defaultAutoDenyWhenConfigMissing() {
        when(adminConfigService.read("agent-orchestration")).thenReturn(Optional.empty());
        assertThat(config.isAutoDeny()).isTrue();
    }

    // ---- Custom values from config ----

    @Test
    void readsEnabledFromConfig() {
        when(adminConfigService.read("agent-orchestration"))
                .thenReturn(Optional.of(configJson("enabled", false)));
        assertThat(config.isEnabled()).isFalse();
    }

    @Test
    void readsMaxIterationsFromConfig() {
        when(adminConfigService.read("agent-orchestration"))
                .thenReturn(Optional.of(configJson("maxIterations", 10)));
        assertThat(config.getMaxIterations()).isEqualTo(10);
    }

    @Test
    void readsWallClockSecondsFromConfig() {
        when(adminConfigService.read("agent-orchestration"))
                .thenReturn(Optional.of(configJson("wallClockSeconds", 600)));
        assertThat(config.getWallClockSeconds()).isEqualTo(600L);
    }

    @Test
    void readsMaxToolCallsFromConfig() {
        when(adminConfigService.read("agent-orchestration"))
                .thenReturn(Optional.of(configJson("maxToolCalls", 100)));
        assertThat(config.getMaxToolCalls()).isEqualTo(100);
    }

    @Test
    void readsApprovalTimeoutFromConfig() {
        when(adminConfigService.read("agent-orchestration"))
                .thenReturn(Optional.of(configJson("approvalTimeoutSeconds", 120)));
        assertThat(config.getApprovalTimeoutSeconds()).isEqualTo(120L);
    }

    @Test
    void readsAutoDenyFromConfig() {
        when(adminConfigService.read("agent-orchestration"))
                .thenReturn(Optional.of(configJson("autoDeny", false)));
        assertThat(config.isAutoDeny()).isFalse();
    }

    // ---- Partial config — missing fields use defaults ----

    @Test
    void partialConfigFallsBackToDefaults() {
        ObjectNode partial = objectMapper.createObjectNode();
        partial.put("maxIterations", 15);

        when(adminConfigService.read("agent-orchestration"))
                .thenReturn(Optional.of(partial));

        assertThat(config.getMaxIterations()).isEqualTo(15);
        assertThat(config.isEnabled()).isTrue();
        assertThat(config.getWallClockSeconds()).isEqualTo(300L);
        assertThat(config.getMaxToolCalls()).isEqualTo(50);
    }

    // ---- Wrong type in config field falls back to default ----

    @Test
    void wrongTypeFallsBackToDefault() {
        ObjectNode wrong = objectMapper.createObjectNode();
        wrong.put("enabled", "yes");
        wrong.put("maxIterations", "ten");

        when(adminConfigService.read("agent-orchestration"))
                .thenReturn(Optional.of(wrong));

        assertThat(config.isEnabled()).isTrue();
        assertThat(config.getMaxIterations()).isEqualTo(25);
    }

    // ---- Helpers ----

    private ObjectNode configJson(String key, boolean value) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(key, value);
        return node;
    }

    private ObjectNode configJson(String key, int value) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(key, value);
        return node;
    }
}
