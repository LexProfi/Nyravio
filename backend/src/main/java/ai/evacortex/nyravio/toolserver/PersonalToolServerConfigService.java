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
package ai.evacortex.nyravio.toolserver;

import ai.evacortex.nyravio.admin.AdminConfigService;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * Reads operator-level configuration for personal tool servers.
 *
 * <p>Configuration is stored under the admin config key
 * {@code "personal-tool-servers"} and is tenant-scoped. When no
 * explicit config exists, defaults vary by deployment mode:
 * single-tenant installations are permissive (enabled, no blanket
 * approval), multi-tenant deployments are restrictive (disabled,
 * blanket approval required).
 */
@Service
public class PersonalToolServerConfigService {

    private static final Logger log =
            LoggerFactory.getLogger(
                    PersonalToolServerConfigService.class);

    static final String CONFIG_KEY = "personal-tool-servers";

    private static final int DEFAULT_MAX_SERVERS = 10;

    private final AdminConfigService adminConfigService;
    private final boolean singleTenant;

    public PersonalToolServerConfigService(
            AdminConfigService adminConfigService,
            @Value("${nyravio.deployment-mode:single-tenant}")
            String deploymentMode) {
        this.adminConfigService = adminConfigService;
        this.singleTenant = "single-tenant".equalsIgnoreCase(
                deploymentMode != null ? deploymentMode.strip()
                        : "single-tenant");
        log.info("PersonalToolServerConfigService initialized "
                + "(deploymentMode={}, singleTenant={})",
                deploymentMode, this.singleTenant);
    }

    /**
     * Whether personal tool servers are enabled for this tenant.
     * Default: true for single-tenant, false for multi-tenant.
     */
    public boolean isEnabled() {
        return readBoolean("enabled", singleTenant);
    }

    /**
     * Maximum number of personal tool servers a user may configure.
     */
    public int getMaxServersPerUser() {
        return readInt("maxServersPerUser", DEFAULT_MAX_SERVERS);
    }

    /**
     * Whether every personal tool call requires explicit user
     * approval regardless of trust level. When true, trust levels
     * are effectively ignored and every call prompts for approval.
     * Default: false for single-tenant, true for multi-tenant.
     */
    public boolean isBlanketApprovalRequired() {
        return readBoolean("blanketApprovalRequired", !singleTenant);
    }

    /**
     * Whether trust levels (ASK, SESSION, ALWAYS) are available.
     * When disabled, all calls default to ASK behavior.
     */
    public boolean isTrustLevelsEnabled() {
        return readBoolean("trustLevelsEnabled", true);
    }

    /**
     * Whether tenant admins can see aggregate personal tool server
     * statistics (user count, server count, execution counts).
     */
    public boolean isAdminAuditVisible() {
        return readBoolean("adminAuditVisible", false);
    }

    /**
     * Whether compliance officers can inspect individual users'
     * personal server configurations (without credentials).
     */
    public boolean isComplianceVisible() {
        return readBoolean("complianceVisible", false);
    }

    public boolean isPersistentTrustDisabled() {
        return !readBoolean("persistentTrustEnabled", true);
    }

    public java.util.Map<String, Object> defaults() {
        return java.util.Map.of("enabled", singleTenant, "maxServersPerUser", DEFAULT_MAX_SERVERS,
                "blanketApprovalRequired", !singleTenant, "trustLevelsEnabled", true, "persistentTrustEnabled", true,
                "adminAuditVisible", false, "complianceVisible", false);
    }

    private boolean readBoolean(String field, boolean defaultValue) {
        try {
            Optional<JsonNode> config = adminConfigService.read(
                    CONFIG_KEY);
            if (config.isEmpty()) {
                return defaultValue;
            }
            JsonNode node = config.get().get(field);
            if (node == null || node.isNull()) {
                return defaultValue;
            }
            if (!node.isBoolean()) return "blanketApprovalRequired".equals(field);
            return node.booleanValue();
        } catch (Exception e) {
            log.warn("Failed to read personal-tool-servers config "
                    + "field '{}': {}", field, e.getMessage());
            return "blanketApprovalRequired".equals(field);
        }
    }

    private int readInt(String field, int defaultValue) {
        try {
            Optional<JsonNode> config = adminConfigService.read(
                    CONFIG_KEY);
            if (config.isEmpty()) {
                return defaultValue;
            }
            JsonNode node = config.get().get(field);
            if (node == null || node.isNull()
                    || !node.isNumber()) {
                return defaultValue;
            }
            return node.asInt();
        } catch (Exception e) {
            log.warn("Failed to read personal-tool-servers config "
                    + "field '{}': {}", field, e.getMessage());
            return defaultValue;
        }
    }
}
