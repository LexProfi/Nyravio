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
package ai.evacortex.nyravio.corpus;

import ai.evacortex.nyravio.admin.AdminConfigEntry;
import ai.evacortex.nyravio.admin.AdminConfigRepository;
import ai.evacortex.nyravio.model.ModelRepository;
import ai.evacortex.nyravio.model.RegisteredModel;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class KnowledgeRetrievalModeResolver {

    private static final Logger log =
            LoggerFactory.getLogger(KnowledgeRetrievalModeResolver.class);

    static final String ADMIN_CONFIG_KEY = "knowledge-retrieval.mode";

    private final KnowledgeRetrievalProperties properties;
    private final AdminConfigRepository adminConfigRepository;
    private final ModelRepository modelRepository;
    private final ObjectMapper objectMapper;

    public KnowledgeRetrievalModeResolver(
            KnowledgeRetrievalProperties properties,
            AdminConfigRepository adminConfigRepository,
            ModelRepository modelRepository,
            ObjectMapper objectMapper) {
        this.properties = properties;
        this.adminConfigRepository = adminConfigRepository;
        this.modelRepository = modelRepository;
        this.objectMapper = objectMapper;
    }

    public KnowledgeRetrievalMode resolve(String tenantId,
                                           String modelIdentifier) {
        return resolve(tenantId, modelIdentifier, null);
    }

    public KnowledgeRetrievalMode resolve(String tenantId,
                                           String modelIdentifier,
                                           String resolvedModelId) {
        KnowledgeRetrievalMode modelMode =
                resolveModelMode(tenantId, modelIdentifier,
                        resolvedModelId);
        if (modelMode != null) {
            return modelMode;
        }

        KnowledgeRetrievalMode tenantMode = resolveTenantMode(tenantId);
        if (tenantMode != null) {
            return tenantMode;
        }

        return properties.mode();
    }

    private KnowledgeRetrievalMode resolveModelMode(
            String tenantId, String modelIdentifier,
            String resolvedModelId) {
        if (tenantId == null) {
            return null;
        }
        // Prefer authoritative resolved model ID
        if (resolvedModelId != null) {
            try {
                return modelRepository
                        .findByIdAndTenantId(resolvedModelId, tenantId)
                        .map(this::extractModeFromCapabilities)
                        .orElse(null);
            } catch (Exception e) {
                log.debug("Failed to read resolved model capabilities"
                        + " for {}: {}", resolvedModelId, e.getMessage());
                return null;
            }
        }
        if (modelIdentifier == null) {
            return null;
        }
        try {
            return modelRepository
                    .findFirstByTenantIdAndBaseModelIdAndDeletedFalseOrderByCreatedAtAsc(
                            tenantId, modelIdentifier)
                    .map(this::extractModeFromCapabilities)
                    .orElse(null);
        } catch (Exception e) {
            log.debug("Failed to read model capabilities for {}: {}",
                    modelIdentifier, e.getMessage());
            return null;
        }
    }

    private KnowledgeRetrievalMode extractModeFromCapabilities(
            RegisteredModel model) {
        String caps = model.getCapabilities();
        if (caps == null || caps.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(caps);

            JsonNode disabledNode = node.get("retrievalDisabled");
            if (disabledNode != null && disabledNode.isBoolean()
                    && disabledNode.booleanValue()) {
                return KnowledgeRetrievalMode.OFF;
            }

            JsonNode modeNode = node.get("knowledgeRetrievalMode");
            if (modeNode != null && modeNode.isString()) {
                return parseMode(modeNode.asString());
            }

            return null;
        } catch (Exception e) {
            log.debug("Failed to parse model capabilities JSON: {}",
                    e.getMessage());
            return null;
        }
    }

    private KnowledgeRetrievalMode resolveTenantMode(String tenantId) {
        if (tenantId == null) {
            return null;
        }
        try {
            return adminConfigRepository
                    .findByTenantIdAndConfigKey(tenantId, ADMIN_CONFIG_KEY)
                    .map(AdminConfigEntry::getConfigValue)
                    .map(this::parseTenantModeConfig)
                    .orElse(null);
        } catch (Exception e) {
            log.debug("Failed to read tenant knowledge-retrieval config: {}",
                    e.getMessage());
            return null;
        }
    }

    private KnowledgeRetrievalMode parseTenantModeConfig(String configValue) {
        if (configValue == null || configValue.isBlank()) {
            return null;
        }
        String trimmed = configValue.strip();

        KnowledgeRetrievalMode mode = parseMode(trimmed);
        if (mode != null) {
            return mode;
        }

        if (trimmed.startsWith("{")) {
            try {
                JsonNode node = objectMapper.readTree(trimmed);
                JsonNode modeNode = node.get("mode");
                if (modeNode != null && modeNode.isString()) {
                    return parseMode(modeNode.asString());
                }
            } catch (Exception e) {
                log.debug("Failed to parse tenant mode config JSON: {}",
                        e.getMessage());
            }
        }

        return null;
    }

    private KnowledgeRetrievalMode parseMode(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return KnowledgeRetrievalMode.valueOf(
                    value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            log.debug("Unknown knowledge retrieval mode: {}", value);
            return null;
        }
    }
}
