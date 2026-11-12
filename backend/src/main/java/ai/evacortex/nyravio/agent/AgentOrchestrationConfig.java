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

import ai.evacortex.nyravio.admin.AdminConfigService;
import java.util.Optional;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Typed accessor for the {@code "agent-orchestration"} admin config key.
 *
 * <p>All values fall back to spec-defined defaults when the key is absent
 * or a specific field is not set. This component is stateless — every call
 * reads through {@link AdminConfigService} which handles tenant scoping.
 */
@Component
public class AgentOrchestrationConfig {

    static final String CONFIG_KEY = "agent-orchestration";

    static final boolean DEFAULT_ENABLED = true;
    static final int DEFAULT_MAX_ITERATIONS = 25;
    static final long DEFAULT_WALL_CLOCK_SECONDS = 300;
    static final int DEFAULT_MAX_TOOL_CALLS = 50;
    static final long DEFAULT_APPROVAL_TIMEOUT_SECONDS = 300;
    static final boolean DEFAULT_AUTO_DENY = true;

    private final AdminConfigService adminConfigService;

    public AgentOrchestrationConfig(AdminConfigService adminConfigService) {
        this.adminConfigService = adminConfigService;
    }

    public boolean isEnabled() {
        return readBool("enabled", DEFAULT_ENABLED);
    }

    public int getMaxIterations() {
        return Math.max(readInt("maxIterations", DEFAULT_MAX_ITERATIONS), 1);
    }

    public long getWallClockSeconds() {
        return Math.max(readLong("wallClockSeconds", DEFAULT_WALL_CLOCK_SECONDS), 1);
    }

    public int getMaxToolCalls() {
        return Math.max(readInt("maxToolCalls", DEFAULT_MAX_TOOL_CALLS), 1);
    }

    public long getApprovalTimeoutSeconds() {
        return readLong("approvalTimeoutSeconds", DEFAULT_APPROVAL_TIMEOUT_SECONDS);
    }

    public boolean isAutoDeny() {
        return readBool("autoDeny", DEFAULT_AUTO_DENY);
    }

    private Optional<JsonNode> readConfig() {
        return adminConfigService.read(CONFIG_KEY);
    }

    private boolean readBool(String field, boolean defaultValue) {
        return readConfig()
                .filter(json -> json.has(field) && json.get(field).isBoolean())
                .map(json -> json.get(field).asBoolean())
                .orElse(defaultValue);
    }

    private int readInt(String field, int defaultValue) {
        return readConfig()
                .filter(json -> json.has(field) && json.get(field).isNumber())
                .map(json -> json.get(field).asInt())
                .orElse(defaultValue);
    }

    private long readLong(String field, long defaultValue) {
        return readConfig()
                .filter(json -> json.has(field) && json.get(field).isNumber())
                .map(json -> json.get(field).asLong())
                .orElse(defaultValue);
    }
}
